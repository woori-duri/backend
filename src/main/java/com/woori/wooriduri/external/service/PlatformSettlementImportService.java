/**
 * 담당자: 최종관
 * 날짜: 2026-11-30
 * 기능: 플랫폼 정산 요청 원문과 접수 결과를 저장하고 중복·충돌을 확인합니다.
 */
package com.woori.wooriduri.external.service;

import java.util.HashSet;
import java.util.Set;
import javax.sql.DataSource;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
public class PlatformSettlementImportService {
    private static final int PAGE_SIZE = 100;
    private final JdbcTemplate platform;
    private final JdbcTemplate bank;
    private final ObjectMapper json;
    private final TransactionTemplate transaction;

    public PlatformSettlementImportService(@Qualifier("platformJdbcTemplate") JdbcTemplate platform,
            @Qualifier("bankJdbcTemplate") JdbcTemplate bank,
            @Qualifier("bankDataSource") DataSource bankDataSource, ObjectMapper json) {
        this.platform = platform;
        this.bank = bank;
        this.json = json;
        this.transaction = new TransactionTemplate(new JdbcTransactionManager(bankDataSource));
    }

    /** 전송함을 읽기 전용으로 조회하고 은행 DB에는 요청 한 건씩 반영한다. */
    public ImportResult collect() {
        long after = 0;
        int accepted = 0;
        int skipped = 0;
        int rejected = 0;
        while (true) {
            var rows = platform.query("""
                SELECT o.outbox_id, o.message_id, c.platform_code, o.payload
                FROM platform_db.platform_outbox o
                JOIN platform_db.platform_company c ON c.platform_key = o.platform_key
                WHERE o.outbox_id > ? AND o.message_type = 'SETTLEMENT'
                  AND o.status IN ('PENDING', 'RETRY', 'ACKED')
                ORDER BY o.outbox_id LIMIT ?
                """, (rs, index) -> new Source(rs.getLong(1), rs.getString(2), rs.getString(3),
                    rs.getString(4)), after, PAGE_SIZE);
            for (Source source : rows) {
                after = source.id();
                switch (transaction.execute(status -> receive(source))) {
                    case ACCEPTED -> accepted++;
                    case SKIPPED -> skipped++;
                    case REJECTED -> rejected++;
                }
            }
            if (rows.size() < PAGE_SIZE) {
                return new ImportResult(accepted, skipped, rejected);
            }
        }
    }

    private Outcome receive(Source source) {
        String hash = ExternalTradeImportService.sha256(source.payload());
        // 전송 ID는 원문 중복을, 요청번호는 정산 업무 중복을 막는다.
        bank.update("""
            INSERT INTO bank_interface_db.interface_message
                (direction, peer_type, peer_id, message_type, external_id, payload, payload_hash, status, created_at)
            VALUES ('IN', 'PLATFORM', ?, 'SETTLEMENT', ?, ?, ?, 'RECEIVED', UTC_TIMESTAMP(3))
            ON DUPLICATE KEY UPDATE message_id = message_id
            """, source.platformCode(), source.messageId(), source.payload(), hash);
        var message = bank.queryForMap("""
            SELECT message_id, status, payload_hash FROM bank_interface_db.interface_message
            WHERE direction = 'IN' AND peer_type = 'PLATFORM' AND peer_id = ?
              AND message_type = 'SETTLEMENT' AND external_id = ? FOR UPDATE
            """, source.platformCode(), source.messageId());
        if (!hash.equals(message.get("payload_hash"))) {
            // 이미 접수한 최초 원문과 그 처리 결과를 보존한다.
            return Outcome.REJECTED;
        }
        if (!"RECEIVED".equals(message.get("status"))) {
            return Outcome.SKIPPED;
        }
        long messageId = ((Number) message.get("message_id")).longValue();

        try {
            JsonNode body = json.readTree(source.payload());
            require(body.isObject() && body.size() == 3, "정산 요청 필드가 명세와 다릅니다.");
            require(source.platformCode().equals(text(body.path("platform_code"), 64)),
                "전송함의 플랫폼 코드와 요청 본문이 다릅니다.");
            String reference = text(body.path("request_ref"), 100);
            Set<String> orderIds = orders(body);

            // 동일 플랫폼의 동시 접수를 직렬화해 서로 다른 메시지가 같은 요청을 만들지 못하게 한다.
            var platforms = bank.queryForList("""
                SELECT platform_id FROM bank_settlement_db.platform WHERE platform_code = ? FOR UPDATE
                """, Long.class, source.platformCode());
            require(platforms.size() == 1, "은행에 등록된 플랫폼을 찾을 수 없습니다.");
            long platformId = platforms.getFirst();
            var existing = bank.queryForList("""
                SELECT m.payload FROM bank_settlement_db.settlement_request r
                JOIN bank_interface_db.interface_message m ON m.message_id = r.message_id
                WHERE r.platform_id = ? AND r.external_request_id = ?
                """, String.class, platformId, reference);
            if (!existing.isEmpty()) {
                // 심사 대상은 주문의 집합이다. 같은 목록의 순서만 달라져도 기존 요청을 유지한다.
                require(orderIds.equals(orders(json.readTree(existing.getFirst()))),
                    "같은 플랫폼 요청번호로 정산 대상 주문이 바뀌었습니다.");
                finish(messageId, "APPLIED", null);
                return Outcome.SKIPPED;
            }

            // 주문 상세의 도착 여부와 관계없이 접수한다. 심사 대상은 원문의 order_ids에서 바로 읽을 수 있다.
            bank.update("""
                INSERT INTO bank_settlement_db.settlement_request
                    (message_id, platform_id, external_request_id, received_at, status)
                VALUES (?, ?, ?, UTC_TIMESTAMP(3), 'RECEIVED')
                """, messageId, platformId, reference);
            finish(messageId, "APPLIED", null);
            return Outcome.ACCEPTED;
        } catch (InvalidRequest exception) {
            // 업무 요청을 생성하지 않고, 받은 원문과 거절 사유는 확인할 수 있게 남긴다.
            finish(messageId, "REJECTED", exception.getMessage());
            return Outcome.REJECTED;
        }
    }

    private void finish(long messageId, String status, String reason) {
        bank.update("""
            UPDATE bank_interface_db.interface_message
            SET status = ?, last_error = ?, processed_at = UTC_TIMESTAMP(3) WHERE message_id = ?
            """, status, reason, messageId);
    }

    private static Set<String> orders(JsonNode body) {
        JsonNode items = body.path("order_ids");
        require(items.isArray() && !items.isEmpty(), "정산 대상 주문번호가 하나 이상 필요합니다.");
        var ids = new HashSet<String>();
        for (JsonNode item : items) {
            require(ids.add(text(item, 64)), "같은 주문번호가 요청에 여러 번 들어 있습니다.");
        }
        return ids;
    }

    private static String text(JsonNode value, int maxLength) {
        require(value.isTextual() && !value.asText().isBlank() && value.asText().length() <= maxLength,
            "플랫폼 코드, 요청번호 또는 주문번호 형식이 올바르지 않습니다.");
        return value.asText();
    }

    private static void require(boolean condition, String reason) {
        if (!condition) {
            throw new InvalidRequest(reason);
        }
    }

    private static final class InvalidRequest extends RuntimeException {
        private InvalidRequest(String reason) {
            super(reason);
        }
    }

    private enum Outcome { ACCEPTED, SKIPPED, REJECTED }

    private record Source(long id, String messageId, String platformCode, String payload) {}

    public record ImportResult(int accepted, int skipped, int rejected) {}
}
