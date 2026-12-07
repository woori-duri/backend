/**
 * 담당자: 최종관
 * 날짜: 2026-12-07
 * 기능: 모의 PG가 하루치 또는 밀린 승인 결제를 가맹점별로 묶어 은행에 송금하고 서명한 정산명세·송금 완료 전문과 취소 미송금 전문을 생성합니다.
 */
package com.woori.wooriduri.external.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** 시연용 PG 역할로 PG DB에만 쓴다. 은행 반영은 기존 명세·송금 수집기가 맡는다. */
@Service
public class MockPgSettlementService {
    private static final Logger log = LoggerFactory.getLogger(MockPgSettlementService.class);
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Seoul");
    /** DB 명세서의 pg_fund_transaction.transaction_type 값. */
    static final String PAYMENT_CAPTURED = "PAYMENT_CAPTURED";
    static final String BANK_REMITTANCE = "BANK_REMITTANCE";
    /** 한 SQL로 저장할 결제 수. 멀리 있는 PG DB와의 왕복 횟수를 줄인다. */
    private static final int WRITE_CHUNK = 250;
    /** 취소 요청으로 송금하지 않은 결제를 알리는 전문 번호의 앞부분. 뒤에 결제 번호가 붙는다. */
    static final String EXCLUDED_MESSAGE = "MOCK-REMIT-EXCLUDED:";

    private final JdbcTemplate pg;
    private final JdbcTemplate platform;
    private final ObjectMapper json;
    private final PgMessageSigner signer;
    private final TransactionTemplate transaction;
    private final java.util.concurrent.locks.ReentrantLock running = new java.util.concurrent.locks.ReentrantLock();

    public MockPgSettlementService(@Qualifier("pgJdbcTemplate") JdbcTemplate pg,
            @Qualifier("platformJdbcTemplate") JdbcTemplate platform,
            @Qualifier("pgDataSource") DataSource pgDataSource, ObjectMapper json, PgMessageSigner signer) {
        this.signer = signer;
        this.pg = pg;
        this.platform = platform;
        this.json = json;
        this.transaction = new TransactionTemplate(new JdbcTransactionManager(pgDataSource));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-02
     * 기능: 한국 시간 기준 기간 안에서 아직 배치로 마감되지 않은 승인 결제가 있는 정산일을 오래된 순서로 반환합니다.
     */
    public List<LocalDate> unsettledDays(LocalDate fromInclusive, LocalDate toExclusive) {
        if (!fromInclusive.isBefore(toExclusive)) {
            return List.of();
        }
        // 원천 승인 시각은 UTC다. 한국 날짜로 묶기 위해 +09:00으로 바꾼다. 시간대 테이블 없이 동작하는 고정 오프셋을 쓴다.
        return pg.query("""
            SELECT DISTINCT DATE(CONVERT_TZ(approved_at, '+00:00', '+09:00')) AS business_day
            FROM pg_db.pg_transaction
            WHERE approved_at >= ? AND approved_at < ? AND status = 'APPROVED' AND batch_id IS NULL
              AND cancel_requested_at IS NULL AND platform_cancel_request_id IS NULL
            ORDER BY business_day
            """, (rs, i) -> rs.getObject(1, LocalDate.class), toUtc(fromInclusive), toUtc(toExclusive));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-02
     * 기능: 한국 시간 기준 정산일에 승인된 미정산 결제를 가맹점별 배치로 정산하고 배치별 내역을 돌려주며, 이미 마감 중이면 새 실행을 거절합니다.
     */
    public SettlementResult settle(LocalDate day) {
        // 시연 버튼 연타나 스케줄과 버튼의 동시 실행을 한 서버 안에서 막는다. DB 고유 키가 중복 배치를 한 번 더 막는다.
        if (!running.tryLock()) {
            throw new ExternalJobBusyException("모의 PG 마감");
        }
        try {
            return settleDay(day);
        } finally {
            running.unlock();
        }
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-04
     * 기능: 지정한 날짜 전에 승인됐지만 은행에 송금한 적 없는 결제를 전날 명세로 한꺼번에 마감합니다.
     */
    public SettlementResult settleBefore(LocalDate date) {
        if (!running.tryLock()) {
            throw new ExternalJobBusyException("모의 PG 마감");
        }
        try {
            // 예전 결제에는 배치번호만 있고 송금 이력이 없다. 실제로 송금한 배치는 건드리지 않는다.
            pg.update("""
                UPDATE pg_db.pg_transaction t SET t.batch_id = NULL
                WHERE t.approved_at < ? AND t.status = 'APPROVED' AND t.batch_id IS NOT NULL
                  AND NOT EXISTS (SELECT 1 FROM pg_db.pg_fund_transaction f
                                  WHERE f.pg_id = t.pg_id AND f.batch_id = t.batch_id)
                """, toUtc(date));
            return settleRange(date.minusDays(1), LocalDate.EPOCH.atStartOfDay(), toUtc(date));
        } finally {
            running.unlock();
        }
    }

    private SettlementResult settleDay(LocalDate day) {
        // 원천 승인 시각은 UTC로 저장되어 있으므로 한국 영업일 범위를 UTC로 바꿔 조회한다.
        return settleRange(day, toUtc(day), toUtc(day.plusDays(1)));
    }

    private SettlementResult settleRange(LocalDate day, LocalDateTime from, LocalDateTime to) {
        List<Long> rejectedCancels = rejectedCancels(from, to);
        List<Long> merchants = pg.queryForList("""
            SELECT DISTINCT merchant_key FROM pg_db.pg_transaction
            WHERE approved_at >= ? AND approved_at < ? AND status = 'APPROVED' AND batch_id IS NULL
              AND %s
            ORDER BY merchant_key
            """.formatted(remittable(rejectedCancels)), Long.class, with(rejectedCancels, from, to));
        int batches = 0;
        int payments = 0;
        int insufficient = 0;
        BigDecimal amount = BigDecimal.ZERO;
        List<BatchSummary> items = new ArrayList<>();
        // 가맹점 배치마다 PG 트랜잭션을 나눠 한 배치의 실패가 다른 배치에 영향을 주지 않게 한다.
        for (long merchant : merchants) {
            Batch batch;
            try {
                batch = transaction.execute(status -> settleMerchant(merchant, day, from, to, rejectedCancels));
            } catch (InsufficientFund exception) {
                // 결제 대금 입금 뒤 같은 금액을 송금하므로 정상 흐름에서는 발생하지 않는다. 기존 잔액 불일치를 막는 방어 장치다.
                // 배치번호·자금 이력·전문이 함께 롤백되어 원인 확인 후 같은 정산일로 다시 실행할 수 있다.
                insufficient++;
                log.warn("PG 재원 잔액 부족으로 배치를 만들지 않았습니다. {}", exception.getMessage());
                continue;
            }
            if (batch != null) {
                batches++;
                payments += batch.count();
                amount = amount.add(batch.amount());
                items.add(new BatchSummary(batch.batchId(), batch.platformCode(), batch.count(), batch.amount()));
            }
        }
        announceExcluded(from, to, rejectedCancels);
        return new SettlementResult(batches, payments, amount, insufficient, List.copyOf(items));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-04
     * 기능: 취소 요청이 있었지만 플랫폼에서 거절되어 정상 송금해야 하는 결제 번호를 찾습니다.
     */
    private List<Long> rejectedCancels(LocalDateTime from, LocalDateTime to) {
        // PG 결제에는 취소 요청 여부만 있고 거절 여부는 플랫폼 주문에만 있다.
        Map<String, Long> requested = new LinkedHashMap<>();
        pg.query("""
            SELECT platform_cancel_request_id, transaction_id FROM pg_db.pg_transaction
            WHERE approved_at >= ? AND approved_at < ? AND status = 'APPROVED' AND batch_id IS NULL
              AND platform_cancel_request_id IS NOT NULL
            """, rs -> {
                requested.put(rs.getString(1), rs.getLong(2));
            }, from, to);
        if (requested.isEmpty()) {
            return List.of();
        }
        return platform.queryForList("SELECT cancel_request_id FROM platform_db.platform_trade"
            + " WHERE cancel_status = 'REJECTED' AND cancel_request_id IN ("
            + String.join(", ", Collections.nCopies(requested.size(), "?")) + ")",
            String.class, requested.keySet().toArray()).stream().map(requested::get).toList();
    }

    /** 취소 요청이 없거나 거절된 결제만 송금한다. 값은 with()로 뒤에 이어 바인딩한다. */
    private static String remittable(List<Long> rejectedCancels) {
        String normal = "cancel_requested_at IS NULL AND platform_cancel_request_id IS NULL";
        return rejectedCancels.isEmpty() ? "(" + normal + ")" : "((" + normal + ") OR transaction_id IN ("
            + String.join(", ", Collections.nCopies(rejectedCancels.size(), "?")) + "))";
    }

    private static Object[] with(List<Long> rejectedCancels, Object... first) {
        List<Object> values = new ArrayList<>(List.of(first));
        values.addAll(rejectedCancels);
        return values.toArray();
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-04
     * 기능: 취소 요청으로 송금에서 뺀 결제를 은행에 알려 입금 없이 환불을 끝낼 수 있게 합니다.
     */
    private void announceExcluded(LocalDateTime from, LocalDateTime to, List<Long> rejectedCancels) {
        // 결제 번호로 고정한 메시지 키로 같은 날짜를 다시 마감해도 한 번만 만든다.
        pg.update("""
            INSERT INTO pg_db.pg_outbox
                (message_id, merchant_key, message_type, payload, payload_hash, status, created_at)
            SELECT src.message_id, src.merchant_key, 'REFUND_REMITTANCE_EXCLUDED', src.body,
                   SHA2(CAST(src.body AS CHAR CHARACTER SET utf8mb4), 256), 'PENDING', UTC_TIMESTAMP(3)
            FROM (
                SELECT CONCAT('%s', t.transaction_id) AS message_id, m.merchant_key,
                       JSON_OBJECT('pg_id', m.pg_id, 'platform_code', m.platform_code,
                           'payment_id', t.payment_id, 'order_id', t.order_ref,
                           'amount', CAST(t.amount_krw AS CHAR), 'currency', 'KRW', 'status', 'EXCLUDED') AS body
                FROM pg_db.pg_transaction t JOIN pg_db.pg_merchant m ON m.merchant_key = t.merchant_key
                WHERE t.approved_at >= ? AND t.approved_at < ? AND t.status = 'APPROVED' AND t.batch_id IS NULL
                  AND t.platform_cancel_request_id IS NOT NULL AND NOT %s
            ) src
            ON DUPLICATE KEY UPDATE outbox_id = pg_outbox.outbox_id
            """.formatted(EXCLUDED_MESSAGE, remittable(rejectedCancels)), with(rejectedCancels, from, to));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-03
     * 기능: 한 가맹점의 결제에 배치번호를 묶음으로 붙이고 결제 대금 입금·PG 재원 송금 출금과 두 전문을 한 트랜잭션에 기록합니다.
     */
    private Batch settleMerchant(long merchantKey, LocalDate day, LocalDateTime from, LocalDateTime to,
            List<Long> rejectedCancels) {
        // 가맹점 행을 잠가 같은 정산일의 동시 실행이 같은 배치를 두 번 만들지 않게 한다.
        Merchant merchant = pg.queryForObject("""
            SELECT merchant_key, pg_id, pg_merchant_id, platform_code, bank_fund_account_ref
            FROM pg_db.pg_merchant WHERE merchant_key = ? FOR UPDATE
            """, (rs, i) -> new Merchant(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                rs.getString(5)), merchantKey);
        Ids ids = Ids.of(day, merchant.pgId(), merchant.mid());
        Integer issued = pg.queryForObject("SELECT COUNT(*) FROM pg_db.pg_outbox WHERE message_id IN (?, ?)",
            Integer.class, ids.depositMessageId(), ids.remittanceMessageId());
        if (issued != null && issued > 0) {
            // 이미 마감한 배치는 다시 만들지 않는다. 늦게 들어온 결제는 배치번호 없이 남겨 확인할 수 있게 한다.
            log.warn("이미 정산 전문을 발행한 배치입니다. 미정산 결제는 남겨 둡니다. {}", ids.batchId());
            return null;
        }
        List<Payment> payments = pg.query("""
            SELECT transaction_id, payment_id, amount_krw FROM pg_db.pg_transaction
            WHERE merchant_key = ? AND approved_at >= ? AND approved_at < ? AND status = 'APPROVED'
              AND batch_id IS NULL AND %s
            ORDER BY transaction_id FOR UPDATE
            """.formatted(remittable(rejectedCancels)),
            (rs, i) -> new Payment(rs.getLong(1), rs.getString(2), rs.getBigDecimal(3)),
            with(rejectedCancels, merchantKey, from, to));
        if (payments.isEmpty()) {
            return null;
        }

        BigDecimal total = payments.stream().map(Payment::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        for (int start = 0; start < payments.size(); start += WRITE_CHUNK) {
            var chunk = payments.subList(start, Math.min(start + WRITE_CHUNK, payments.size()));
            List<Object> values = new ArrayList<>();
            values.add(ids.batchId());
            chunk.forEach(payment -> values.add(payment.id()));
            pg.update("UPDATE pg_db.pg_transaction SET batch_id = ? WHERE transaction_id IN ("
                + String.join(", ", Collections.nCopies(chunk.size(), "?")) + ")", values.toArray());
        }
        remit(merchant, ids, payments, total);
        insertOutbox(ids.depositMessageId(), merchant.key(), "PG_DEPOSIT", depositPayload(merchant, ids, payments, total));
        insertOutbox(ids.remittanceMessageId(), merchant.key(), "PG_REMITTANCE_COMPLETED",
            remittancePayload(merchant, ids, total));
        log.info("모의 PG 정산 배치 생성: {} 결제 {}건, 송금액 {}", ids.batchId(), payments.size(), total.toPlainString());
        return new Batch(ids.batchId(), merchant.platformCode(), payments.size(), total);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-03
     * 기능: 배치 결제 대금을 PG 재원 계좌에 묶음으로 입금한 뒤 같은 합계를 은행 송금으로 출금하고 잔액이 부족하면 배치 전체를 취소합니다.
     */
    private void remit(Merchant merchant, Ids ids, List<Payment> payments, BigDecimal total) {
        // 개발용 대응 규칙: PG-001 → SIM-PG-FUND-001, PG-002 → SIM-PG-FUND-002
        String accountNumber = fundingAccountNumber(merchant.pgId());
        var account = pg.queryForMap("""
            SELECT account_id, balance FROM pg_db.pg_funding_account
            WHERE account_number = ? AND currency = 'KRW' FOR UPDATE
            """, accountNumber);
        long accountId = ((Number) account.get("account_id")).longValue();
        BigDecimal balance = (BigDecimal) account.get("balance");
        // 모의 환경에서는 결제 승인 대금이 PG에 들어온 것으로 보고, 배치 마감 시 결제별로 입금 이력을 남긴다.
        // 이력의 잔액은 결제 순서대로 누적하고 저장만 묶음으로 한다.
        for (int start = 0; start < payments.size(); start += WRITE_CHUNK) {
            var chunk = payments.subList(start, Math.min(start + WRITE_CHUNK, payments.size()));
            List<Object> values = new ArrayList<>();
            for (Payment payment : chunk) {
                balance = balance.add(payment.amount());
                Collections.addAll(values, accountId, merchant.pgId(), PAYMENT_CAPTURED, payment.amount(), balance,
                    ids.batchId(), payment.paymentId(), capturedEventKey(merchant.pgId(), payment.paymentId()));
            }
            pg.update("""
                INSERT INTO pg_db.pg_fund_transaction
                    (account_id, pg_id, transaction_type, amount, balance_after, batch_id, payment_id, event_key, occurred_at)
                VALUES %s
                """.formatted(String.join(", ",
                    Collections.nCopies(chunk.size(), "(?, ?, ?, ?, ?, ?, ?, ?, UTC_TIMESTAMP(3))"))), values.toArray());
        }
        balance = balance.subtract(total);
        if (balance.signum() < 0) {
            throw new InsufficientFund(ids.batchId() + " 송금액 " + total.toPlainString() + ", 계좌 " + accountNumber
                + " 잔액 " + balance.add(total).toPlainString());
        }
        // 명세: 은행 송금은 잔액을 줄이고 batch_id가 필수이며, 잔액·이력·완료 전문은 같은 PG 트랜잭션에서 반영한다.
        insertFund(accountId, merchant.pgId(), BANK_REMITTANCE, total, balance, ids.batchId(), null,
            ids.bankTransactionRef(), remittanceEventKey(ids.batchId()));
        updateBalance(accountId, balance);
    }

    private void updateBalance(long accountId, BigDecimal balance) {
        pg.update("UPDATE pg_db.pg_funding_account SET balance = ?, updated_at = UTC_TIMESTAMP(3) WHERE account_id = ?",
            balance, accountId);
    }

    private void insertFund(long accountId, String pgId, String type, BigDecimal amount, BigDecimal balanceAfter,
            String batchId, String paymentId, String bankRef, String eventKey) {
        pg.update("""
            INSERT INTO pg_db.pg_fund_transaction
                (account_id, pg_id, transaction_type, amount, balance_after, batch_id, payment_id,
                 bank_transaction_ref, event_key, occurred_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, UTC_TIMESTAMP(3))
            """, accountId, pgId, type, amount, balanceAfter, batchId, paymentId, bankRef, eventKey);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-07
     * 기능: 은행과 나눈 키로 서명한 전문을 PG 전송함에 씁니다.
     */
    private void insertOutbox(String messageId, long merchantKey, String type, Map<String, Object> payload) {
        // 해시는 MySQL이 정규화해 저장한 JSON 문자열 기준으로 계산한다. 환불 모의 전문과 같은 방식이다.
        pg.update("""
            INSERT INTO pg_db.pg_outbox (message_id, merchant_key, message_type, payload, payload_hash, status, created_at)
            SELECT ?, ?, ?, src.body, SHA2(CAST(src.body AS CHAR CHARACTER SET utf8mb4), 256), 'PENDING', UTC_TIMESTAMP(3)
            FROM (SELECT CAST(? AS JSON) AS body) src
            """, messageId, merchantKey, type, json.writeValueAsString(signer.sign(payload)));
    }

    /** PgBatchImportService가 허용하는 필드만 담는다. 수수료는 결제 수집·지급 검증과 맞춰 0원이다. */
    static Map<String, Object> depositPayload(Merchant merchant, Ids ids, List<Payment> payments, BigDecimal total) {
        var items = payments.stream().map(payment -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("payment_id", payment.paymentId());
            item.put("statement_amount", payment.amount().toPlainString());
            item.put("statement_fee", "0");
            return item;
        }).toList();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("pg_id", merchant.pgId());
        body.put("batch_id", ids.batchId());
        body.put("platform_code", merchant.platformCode());
        body.put("mid", merchant.mid());
        body.put("account_ref", merchant.accountRef());
        body.put("currency", "KRW");
        body.put("declared_count", payments.size());
        body.put("declared_amount", total.toPlainString());
        body.put("items", items);
        return body;
    }

    /** 송금액은 명세 신고 합계와 같아야 지급 검증의 입금 대사 조건을 만족한다. */
    static Map<String, Object> remittancePayload(Merchant merchant, Ids ids, BigDecimal total) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("pg_id", merchant.pgId());
        body.put("account_ref", merchant.accountRef());
        body.put("batch_id", ids.batchId());
        body.put("bank_transaction_ref", ids.bankTransactionRef());
        body.put("amount", total.toPlainString());
        body.put("currency", "KRW");
        return body;
    }

    static String fundingAccountNumber(String pgId) {
        if (!pgId.matches("PG-[0-9]{3}")) {
            throw new IllegalStateException("PG 재원 계좌 대응 규칙에 맞지 않는 PG입니다: " + pgId);
        }
        return "SIM-PG-FUND-" + pgId.substring(3);
    }

    static String capturedEventKey(String pgId, String paymentId) {
        return "PAYMENT_CAPTURED:" + pgId + ":" + paymentId;
    }

    static String remittanceEventKey(String batchId) {
        return "BANK_REMITTANCE:" + batchId;
    }

    private static LocalDateTime toUtc(LocalDate day) {
        return day.atStartOfDay(BUSINESS_ZONE).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
    }

    record Merchant(long key, String pgId, String mid, String platformCode, String accountRef) {}

    record Payment(long id, String paymentId, BigDecimal amount) {}

    /** 같은 결제일의 배치번호는 모두 이 값으로 시작한다. */
    static String batchPrefix(LocalDate day) {
        return "PGB-" + day.format(DateTimeFormatter.BASIC_ISO_DATE) + "-";
    }

    /** 전문 번호는 기존 일일 수집 패턴(LAB-DAILY-%-yyyyMMdd:%)에 맞춘다. */
    record Ids(String batchId, String depositMessageId, String remittanceMessageId, String bankTransactionRef) {
        static Ids of(LocalDate day, String pgId, String mid) {
            String date = day.format(DateTimeFormatter.BASIC_ISO_DATE);
            String suffix = date + ":" + pgId + ":" + mid;
            String batchId = batchPrefix(day) + pgId + "-" + mid;
            return new Ids(batchId, "LAB-DAILY-DEPOSIT-" + suffix, "LAB-DAILY-REMIT-" + suffix, "SIM-BTX-" + batchId);
        }
    }

    private record Batch(String batchId, String platformCode, int count, BigDecimal amount) {}

    /** 이번 실행에서 만든 가맹점 배치 한 건의 요약. */
    public record BatchSummary(String batchId, String platformCode, int payments, BigDecimal amount) {}

    private static final class InsufficientFund extends RuntimeException {
        private InsufficientFund(String message) {
            super(message);
        }
    }

    /** 이번 실행에서 새로 만든 배치 수, 결제 수, 송금 총액과 잔액 부족으로 남긴 배치 수. */
    public record SettlementResult(int batches, int payments, BigDecimal amount, int insufficient,
                                   List<BatchSummary> items) {
        public SettlementResult(int batches, int payments, BigDecimal amount, int insufficient) {
            this(batches, payments, amount, insufficient, List.of());
        }
    }
}
