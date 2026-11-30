/**
 * 담당자: 최종관
 * 날짜: 2026-11-30
 * 기능: 플랫폼 주문과 PG 결제의 버전을 확인해 은행 대외계에 저장합니다.
 */
package com.woori.wooriduri.external.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import javax.sql.DataSource;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** 플랫폼·PG의 원천 거래를 읽어 은행 대외계에 수집한다. */
@Service
public class ExternalTradeImportService {
    // 원천 스키마의 내부 번호는 조인에만 쓰고 은행에는 양쪽이 공유하는 업무 코드를 저장한다.
    private static final String ORDERS = """
        SELECT c.platform_code AS platform_id, t.order_id, s.merchant_code AS merchant_id,
               t.pg_id, t.pg_payment_id, t.amount_krw AS order_amount_krw,
               CASE WHEN t.cancel_status = 'CONFIRMED' THEN t.amount_krw ELSE 0 END AS canceled_amount_krw,
               'KRW' AS currency, t.status AS order_status, t.service_completed_at,
               t.contract_snapshot, s.account_snapshot, t.source_revision, t.completion_event,
               t.hold_status, t.created_at AS ordered_at, t.cancel_status
        FROM platform_db.platform_trade t
        JOIN platform_db.platform_company c ON c.platform_key = t.platform_key
        JOIN platform_db.platform_seller s ON s.seller_id = t.seller_id AND s.platform_key = t.platform_key
        WHERE t.trade_id > ? AND t.status IN ('PAID', 'COMPLETED', 'CANCELED')
        ORDER BY t.trade_id LIMIT ?
        """;
    private static final String PAYMENTS = """
        SELECT t.pg_id, t.payment_id, m.platform_code AS platform_id, t.merchant_ref AS merchant_id,
               t.order_ref AS order_id, m.pg_merchant_id, t.amount_krw,
               CASE WHEN t.status = 'CANCELED' THEN t.amount_krw ELSE 0 END AS cancel_amount_krw,
               0 AS pg_fee_krw, 'KRW' AS currency, t.status AS payment_status, t.approved_at,
               t.canceled_at, t.source_revision
        FROM pg_db.pg_transaction t
        JOIN pg_db.pg_merchant m ON m.merchant_key = t.merchant_key AND m.pg_id = t.pg_id
        WHERE t.transaction_id > ?
        ORDER BY t.transaction_id LIMIT ?
        """;
    private static final int PAGE_SIZE = 250;

    private final JdbcTemplate platform;
    private final JdbcTemplate pg;
    private final JdbcTemplate bank;
    private final ObjectMapper json;
    private final TransactionTemplate transaction;

    public ExternalTradeImportService(@Qualifier("platformJdbcTemplate") JdbcTemplate platform,
            @Qualifier("pgJdbcTemplate") JdbcTemplate pg, @Qualifier("bankJdbcTemplate") JdbcTemplate bank,
            @Qualifier("bankDataSource") DataSource bankDataSource, ObjectMapper json) {
        this.platform = platform;
        this.pg = pg;
        this.bank = bank;
        this.json = json;
        this.transaction = new TransactionTemplate(new JdbcTransactionManager(bankDataSource));
    }

    /** 결제 자료만 수집한다. 배치 명세나 입금 기록은 각자 별도의 입력을 받는다. */
    public ImportResult collect() {
        return new ImportResult(collect(platform, ORDERS, "t.trade_id", true),
            collect(pg, PAYMENTS, "t.transaction_id", false));
    }

    private long collect(JdbcTemplate source, String sql, String sourceId, boolean order) {
        long after = 0;
        long applied = 0;
        // 매 실행마다 처음부터 페이지를 읽는다. 기존 ID 행의 최신 취소·완료 변경도 다시 확인한다.
        while (true) {
            var rows = source.queryForList(sql.replace("SELECT ", "SELECT " + sourceId + " AS source_id, "),
                after, PAGE_SIZE);
            for (var row : rows) {
                after = ((Number) row.get("source_id")).longValue();
                if (Boolean.TRUE.equals(transaction.execute(status -> save(row, order)))) {
                    applied++;
                }
            }
            if (rows.size() < PAGE_SIZE) {
                return applied;
            }
        }
    }

    private boolean save(Map<String, Object> row, boolean order) {
        String peer = (String) row.get(order ? "platform_id" : "pg_id");
        // 원천 행 번호와 수정 차수를 합쳐 한 버전의 수집을 식별한다.
        String reference = row.get("source_id") + ":" + row.get("source_revision");
        String payload = json.writeValueAsString(row);
        String hash = sha256(payload);
        String peerType = order ? "PLATFORM" : "PG";
        String messageType = order ? "PLATFORM_ORDER" : "PG_PAYMENT";

        // 원문 기록과 은행 사본 저장은 같은 트랜잭션이다. 중간에 실패하면 함께 롤백된다.
        bank.update("""
            INSERT INTO bank_interface_db.interface_message
                (direction, peer_type, peer_id, message_type, external_id, payload, payload_hash, status, created_at)
            VALUES ('IN', ?, ?, ?, ?, ?, ?, 'RECEIVED', UTC_TIMESTAMP(3))
            ON DUPLICATE KEY UPDATE message_id = message_id
            """, peerType, peer, messageType, reference, payload, hash);
        var message = bank.queryForMap("""
            SELECT message_id, payload_hash, status FROM bank_interface_db.interface_message
            WHERE direction = 'IN' AND peer_type = ? AND peer_id = ? AND message_type = ? AND external_id = ?
            FOR UPDATE
            """, peerType, peer, messageType, reference);
        if (!hash.equals(message.get("payload_hash"))) {
            throw new IllegalStateException("같은 원천 거래 버전의 내용이 달라졌습니다. " + messageType + " " + reference);
        }
        if ("APPLIED".equals(message.get("status"))) {
            return false;
        }
        long messageId = ((Number) message.get("message_id")).longValue();
        upsert(row, order, messageId);
        bank.update("""
            UPDATE bank_interface_db.interface_message SET status = 'APPLIED', processed_at = UTC_TIMESTAMP(3)
            WHERE message_id = ?
            """, messageId);
        return true;
    }

    private void upsert(Map<String, Object> row, boolean order, long messageId) {
        String table = order ? "interface_platform_order" : "interface_pg_payment";
        var columns = new java.util.ArrayList<>(row.keySet());
        columns.remove("source_id");
        columns.remove("source_revision");
        columns.add(0, "source_message_id");
        // MySQL은 대입 순서대로 평가하므로 비교 기준인 원천 버전은 마지막에 갱신한다.
        columns.add("source_revision");
        var updates = columns.stream()
            .map(column -> column + " = IF(incoming.source_revision > " + table + ".source_revision, incoming."
                + column + ", " + table + "." + column + ")")
            .toList();
        var values = columns.stream()
            .map(column -> column.equals("source_message_id") ? messageId : row.get(column))
            .toArray();
        // 컬럼명은 위 고정 SELECT의 별칭이며 원천 값은 모두 바인딩한다.
        // 결제 재수집에는 deposit_id와 allocated_amount를 포함하지 않아 확정된 입금 귀속을 보존한다.
        bank.update("INSERT INTO bank_interface_db." + table + " (" + String.join(", ", columns) + ") VALUES ("
            + String.join(", ", java.util.Collections.nCopies(columns.size(), "?")) + ") AS incoming "
            + "ON DUPLICATE KEY UPDATE " + String.join(", ", updates), values);
    }

    static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256을 사용할 수 없습니다.", exception);
        }
    }

    /** 이번 실행에서 새로 반영 처리한 원천 버전별 건수. */
    public record ImportResult(long orders, long payments) {}
}
