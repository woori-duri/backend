/**
 * 담당자: 최종관
 * 날짜: 2026-12-07
 * 기능: 아직 처리하지 않은 PG 합산 정산명세만 읽어 서명·원문·합계를 검증하고, 계좌번호를 암호화한 원문과 결제별 상세를 묶음으로 저장합니다.
 */
package com.woori.wooriduri.external.service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import javax.sql.DataSource;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** PG 마감 명세 원문과 결제별 상세를 은행 대외계에 저장한다. */
@Service
public class PgBatchImportService {
    private static final Set<String> HEADER_FIELDS = Set.of("pg_id", "batch_id", "platform_code",
        "mid", "account_ref", "currency", "declared_count", "declared_amount", "items", PgMessageSigner.FIELD);
    private static final Set<String> ITEM_FIELDS = Set.of("payment_id", "statement_amount", "statement_fee");
    private static final int PAGE_SIZE = 100;
    /** 한 SQL로 저장할 명세 상세 수. 은행 DB와의 왕복 횟수를 줄인다. */
    private static final int WRITE_CHUNK = 250;

    private final JdbcTemplate pg;
    private final JdbcTemplate bank;
    private final PgMessageSigner signer;
    private final StoredPayloadCipher cipher;
    private final PgFundingAccountLookup accounts;
    private final ObjectMapper json;
    private final TransactionTemplate transaction;

    public PgBatchImportService(@Qualifier("pgJdbcTemplate") JdbcTemplate pg,
            @Qualifier("bankJdbcTemplate") JdbcTemplate bank,
            @Qualifier("bankDataSource") DataSource bankDataSource, ObjectMapper json, PgFundingAccountLookup accounts,
            PgMessageSigner signer, StoredPayloadCipher cipher) {
        this.pg = pg;
        this.bank = bank;
        this.signer = signer;
        this.cipher = cipher;
        this.accounts = accounts;
        this.json = json;
        this.transaction = new TransactionTemplate(new JdbcTransactionManager(bankDataSource));
    }

    /** PG_DEPOSIT은 이 수집 작업에서 마감 명세를 가리킨다. 원천 전송함은 읽기 전용으로 접근한다. */
    public ImportResult collect() {
        return collect(null);
    }

    /** 일일 실습에서 지정한 날짜의 PG 전문만 수집한다. null이면 기존 전체 수집이다. */
    public ImportResult collect(java.time.LocalDate day) {
        String pattern = day == null ? null : "LAB-DAILY-%-"
            + day.format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE) + ":%";
        long after = 0;
        int applied = 0;
        int rejected = 0;
        int skipped = 0;
        while (true) {
            // 명세 본문은 크므로 번호만 먼저 읽는다.
            var rows = pg.query("""
                SELECT o.outbox_id, o.message_id, m.pg_id
                FROM pg_db.pg_outbox o JOIN pg_db.pg_merchant m ON m.merchant_key = o.merchant_key
                WHERE o.outbox_id > ? AND o.message_type = 'PG_DEPOSIT'
                  AND (? IS NULL OR o.message_id LIKE ?)
                ORDER BY o.outbox_id LIMIT ?
                """, (row, index) -> new Header(row.getLong(1), row.getString(2), row.getString(3)),
                after, pattern, pattern, PAGE_SIZE);
            if (rows.isEmpty()) {
                return new ImportResult(applied, rejected, skipped);
            }
            after = rows.getLast().id();
            var unread = unprocessed(rows);
            skipped += rows.size() - unread.size();
            for (Source source : read(unread)) {
                switch (transaction.execute(status -> save(source))) {
                    case APPLIED -> applied++;
                    case REJECTED -> rejected++;
                    case SKIPPED -> skipped++;
                }
            }
            if (rows.size() < PAGE_SIZE) {
                return new ImportResult(applied, rejected, skipped);
            }
        }
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-04
     * 기능: 은행이 이미 반영하거나 거절한 명세 번호를 빼고 처리할 명세만 남깁니다.
     */
    private List<Header> unprocessed(List<Header> rows) {
        var pgIds = rows.stream().map(Header::pgId).distinct().toList();
        List<Object> values = new ArrayList<>(pgIds);
        rows.forEach(row -> values.add(row.messageId()));
        var processed = new HashSet<>(bank.query("""
            SELECT peer_id, external_id FROM bank_interface_db.interface_message
            WHERE direction = 'IN' AND peer_type = 'PG' AND peer_id IN (%s)
              AND message_type = 'PG_DEPOSIT' AND external_id IN (%s) AND status <> 'RECEIVED'
            """.formatted(placeholders(pgIds.size()), placeholders(rows.size())),
            (row, index) -> List.of(row.getString(1), row.getString(2)), values.toArray()));
        return rows.stream().filter(row -> !processed.contains(List.of(row.pgId(), row.messageId()))).toList();
    }

    private List<Source> read(List<Header> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        return pg.query("""
            SELECT o.message_id, o.payload, m.pg_id, m.pg_merchant_id, m.platform_code, m.bank_fund_account_ref
            FROM pg_db.pg_outbox o JOIN pg_db.pg_merchant m ON m.merchant_key = o.merchant_key
            WHERE o.outbox_id IN (%s) ORDER BY o.outbox_id
            """.formatted(placeholders(rows.size())), (row, index) -> new Source(row.getString(1), row.getString(2),
                row.getString(3), row.getString(4), row.getString(5), row.getString(6)),
            rows.stream().map(Header::id).toArray());
    }

    private static String placeholders(int count) {
        return String.join(", ", Collections.nCopies(count, "?"));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-07
     * 기능: 명세 원문을 한 번만 접수하고 서명·계약·등록 정보를 검증해 반영하거나 거절합니다. 보관 원문의 계좌번호는 암호화합니다.
     */
    private Outcome save(Source source) {
        // 해시는 받은 원문 그대로 계산한다. 계좌번호를 암호화해 보관해도 재수집 때 같은 전문으로 판단된다.
        String hash = ExternalTradeImportService.sha256(source.payload());
        // 같은 원천 메시지를 여러 실행이 동시에 읽어도 은행의 고유 키와 행 잠금으로 한 번만 처리한다.
        bank.update("""
            INSERT INTO bank_interface_db.interface_message
                (direction, peer_type, peer_id, message_type, external_id, payload, payload_hash, status, created_at)
            VALUES ('IN', 'PG', ?, 'PG_DEPOSIT', ?, ?, ?, 'RECEIVED', UTC_TIMESTAMP(3))
            ON DUPLICATE KEY UPDATE message_id = message_id
            """, source.pgId(), source.messageId(), cipher.protect(source.payload()), hash);
        var message = bank.queryForMap("""
            SELECT message_id, payload_hash, status FROM bank_interface_db.interface_message
            WHERE direction = 'IN' AND peer_type = 'PG' AND peer_id = ?
              AND message_type = 'PG_DEPOSIT' AND external_id = ? FOR UPDATE
            """, source.pgId(), source.messageId());
        if (!hash.equals(message.get("payload_hash"))) {
            throw new IllegalStateException("같은 PG 명세 메시지 번호로 내용이 변경되었습니다: " + source.messageId());
        }
        if (!"RECEIVED".equals(message.get("status"))) {
            return Outcome.SKIPPED;
        }

        long messageId = ((Number) message.get("message_id")).longValue();
        try {
            JsonNode batch = json.readTree(source.payload());
            require(signer.accepts(signer.verify(batch)), "PG 전문 서명이 없거나 올바르지 않습니다.");
            validate(source, batch);
            verifyRegistration(source);
            if (storeBatch(source, batch, messageId, hash)) {
                finish(messageId, "APPLIED", null);
                return Outcome.APPLIED;
            }
            finish(messageId, "APPLIED", null);
            return Outcome.SKIPPED;
        } catch (InvalidBatch exception) {
            // 잘못된 명세도 원문과 실패 사유를 남긴다. 명세 헤더와 상세는 저장하지 않는다.
            finish(messageId, "REJECTED", exception.getMessage());
            return Outcome.REJECTED;
        }
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 명세의 재원 계좌를 등록 정보와 대조하고 같은 배치의 동시 반영을 막습니다.
     */
    private void verifyRegistration(Source source) {
        // 등록 행을 잠가 같은 배치가 서로 다른 메시지로 들어와도 순차 처리한다.
        require(accounts.findFund(source.platform(), source.pgId(), source.mid(), source.account(), true).size() == 1,
            "은행 등록 플랫폼·PG·MID·재원계좌와 일치하지 않습니다.");
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-03
     * 기능: 처음 받은 배치의 헤더와 결제별 상세를 저장하고 이미 받은 배치면 내용이 같은지만 확인합니다.
     */
    private boolean storeBatch(Source source, JsonNode batch, long messageId, String hash) {
        String batchId = batch.path("batch_id").asText();
        var existing = bank.queryForList("""
            SELECT m.payload_hash FROM bank_interface_db.interface_pg_batch b
            JOIN bank_interface_db.interface_message m ON b.message_id = m.message_id
            WHERE b.pg_id = ? AND b.batch_id = ? FOR UPDATE
            """, String.class, source.pgId(), batchId);
        if (!existing.isEmpty()) {
            require(hash.equals(existing.getFirst()), "이미 접수한 PG 배치번호의 내용이 다릅니다.");
            return false;
        }

        bank.update("""
            INSERT INTO bank_interface_db.interface_pg_batch
                (message_id, pg_id, batch_id, platform_code, mid, account_ref, currency, declared_count, declared_amount)
            VALUES (?, ?, ?, ?, ?, ?, 'KRW', ?, ?)
            """, messageId, source.pgId(), batchId, source.platform(), source.mid(), source.account(),
            batch.path("declared_count").intValue(), new BigDecimal(batch.path("declared_amount").asText()));
        Long batchIdInBank = bank.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        // 명세 신고액과 수수료를 보존한다. 정산계가 독립 수신 결제 및 실제 입금과 비교한다.
        List<JsonNode> items = new ArrayList<>();
        batch.path("items").forEach(items::add);
        for (int start = 0; start < items.size(); start += WRITE_CHUNK) {
            var chunk = items.subList(start, Math.min(start + WRITE_CHUNK, items.size()));
            List<Object> values = new ArrayList<>();
            for (JsonNode item : chunk) {
                Collections.addAll(values, batchIdInBank, item.path("payment_id").asText(),
                    new BigDecimal(item.path("statement_amount").asText()),
                    new BigDecimal(item.path("statement_fee").asText()));
            }
            bank.update("""
                INSERT INTO bank_interface_db.interface_pg_batch_item
                    (batch_record_id, payment_id, statement_amount, statement_fee)
                VALUES %s
                """.formatted(String.join(", ", Collections.nCopies(chunk.size(), "(?, ?, ?, ?)"))),
                values.toArray());
        }
        return true;
    }

    private static void validate(Source source, JsonNode batch) {
        require(batch.isObject() && batch.properties().stream().map(java.util.Map.Entry::getKey)
            .allMatch(HEADER_FIELDS::contains), "명세 필드가 계약과 다릅니다.");
        require(source.pgId().equals(text(batch, "pg_id", 64)) && source.mid().equals(text(batch, "mid", 64))
            && source.platform().equals(text(batch, "platform_code", 64))
            && source.account().equals(text(batch, "account_ref", 64)), "원천 가맹점 정보와 명세가 다릅니다.");
        text(batch, "batch_id", 100);
        require("KRW".equals(text(batch, "currency", 3)), "통화는 KRW만 지원합니다.");
        JsonNode items = batch.path("items");
        JsonNode count = batch.path("declared_count");
        require(items.isArray() && items.size() > 0 && count.isIntegralNumber()
            && count.canConvertToInt() && count.intValue() == items.size(), "신고 건수와 명세 상세 건수가 다릅니다.");
        // 신고 총액과 상세의 원 단위 합계를 비교하고, 결제번호가 반복되는지 확인한다.
        BigDecimal sum = BigDecimal.ZERO;
        var seen = new HashSet<String>();
        for (JsonNode item : items) {
            require(item.isObject() && item.properties().stream().map(java.util.Map.Entry::getKey)
                .allMatch(ITEM_FIELDS::contains), "명세 상세 필드가 계약과 다릅니다.");
            require(seen.add(text(item, "payment_id", 100)), "명세에 같은 결제번호가 반복됩니다.");
            sum = sum.add(amount(item, "statement_amount", true));
            amount(item, "statement_fee", false);
        }
        require(sum.compareTo(amount(batch, "declared_amount", true)) == 0, "신고 합계와 상세 합계가 다릅니다.");
    }

    private void finish(long messageId, String status, String reason) {
        bank.update("""
            UPDATE bank_interface_db.interface_message
            SET status = ?, last_error = ?, processed_at = UTC_TIMESTAMP(3) WHERE message_id = ?
            """, status, reason, messageId);
    }

    private static String text(JsonNode object, String field, int maximum) {
        JsonNode value = object.path(field);
        require(value.isTextual() && !value.asText().isBlank() && value.asText().length() <= maximum,
            field + " 문자열을 확인해야 합니다.");
        return value.asText();
    }

    private static BigDecimal amount(JsonNode object, String field, boolean positive) {
        String value = text(object, field, 19);
        require(value.matches("[0-9]+"), field + " 값은 원 단위 정수 문자열이어야 합니다.");
        BigDecimal amount = new BigDecimal(value);
        require(!positive || amount.signum() > 0, field + " 값은 0보다 커야 합니다.");
        return amount;
    }

    private static void require(boolean condition, String reason) {
        if (!condition) {
            throw new InvalidBatch(reason);
        }
    }

    private static final class InvalidBatch extends RuntimeException {
        private InvalidBatch(String reason) {
            super(reason);
        }
    }

    private enum Outcome { APPLIED, REJECTED, SKIPPED }

    private record Header(long id, String messageId, String pgId) {}

    private record Source(String messageId, String payload, String pgId, String mid,
                          String platform, String account) {}

    public record ImportResult(int applied, int rejected, int skipped) {}
}
