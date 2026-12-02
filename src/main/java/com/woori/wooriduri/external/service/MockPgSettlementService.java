/**
 * 담당자: 최종관
 * 날짜: 2026-12-02
 * 기능: 모의 PG가 시작 재원을 적재하고, 하루치 승인 결제를 가맹점별로 묶어 은행 송금 출금과 정산명세·송금 완료 전문을 생성합니다.
 */
package com.woori.wooriduri.external.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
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
    static final String OPENING_FUND = "OPENING_FUND";
    static final String BANK_REMITTANCE = "BANK_REMITTANCE";

    private final JdbcTemplate pg;
    private final ObjectMapper json;
    private final TransactionTemplate transaction;

    public MockPgSettlementService(@Qualifier("pgJdbcTemplate") JdbcTemplate pg,
            @Qualifier("pgDataSource") DataSource pgDataSource, ObjectMapper json) {
        this.pg = pg;
        this.json = json;
        this.transaction = new TransactionTemplate(new JdbcTransactionManager(pgDataSource));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-02
     * 기능: 시작 재원이 없는 PG 재원 계좌마다 지정 금액의 시작 재원을 한 번만 적재합니다.
     */
    public int loadOpeningFund(BigDecimal amount) {
        if (amount.signum() <= 0) {
            throw new IllegalArgumentException("시작 재원은 0원보다 커야 합니다.");
        }
        return transaction.execute(status -> {
            var accounts = pg.queryForList("""
                SELECT account_id, account_number, balance FROM pg_db.pg_funding_account
                WHERE currency = 'KRW' ORDER BY account_id FOR UPDATE
                """);
            int loaded = 0;
            for (var account : accounts) {
                String eventKey = openingEventKey((String) account.get("account_number"));
                // 계좌별 고정 키로 이미 적재한 계좌는 건너뛴다. 명세상 공용 시작 재원은 pg_id가 NULL이다.
                Integer existing = pg.queryForObject(
                    "SELECT COUNT(*) FROM pg_db.pg_fund_transaction WHERE event_key = ?", Integer.class, eventKey);
                if (existing != null && existing > 0) {
                    continue;
                }
                long accountId = ((Number) account.get("account_id")).longValue();
                BigDecimal balance = ((BigDecimal) account.get("balance")).add(amount);
                insertFund(accountId, null, OPENING_FUND, amount, balance, null, null, null, eventKey);
                updateBalance(accountId, balance);
                loaded++;
            }
            return loaded;
        });
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-02
     * 기능: 한국 시간 기준 정산일에 승인된 미정산 결제를 가맹점별 배치로 정산하고 잔액 부족 배치는 미정산으로 남깁니다.
     */
    public SettlementResult settle(LocalDate day) {
        // 원천 승인 시각은 UTC로 저장되어 있으므로 한국 영업일 범위를 UTC로 바꿔 조회한다.
        LocalDateTime from = toUtc(day);
        LocalDateTime to = toUtc(day.plusDays(1));
        List<Long> merchants = pg.queryForList("""
            SELECT DISTINCT merchant_key FROM pg_db.pg_transaction
            WHERE approved_at >= ? AND approved_at < ? AND status = 'APPROVED' AND batch_id IS NULL
              AND cancel_requested_at IS NULL AND platform_cancel_request_id IS NULL
            ORDER BY merchant_key
            """, Long.class, from, to);
        int batches = 0;
        int payments = 0;
        int insufficient = 0;
        BigDecimal amount = BigDecimal.ZERO;
        // 가맹점 배치마다 PG 트랜잭션을 나눠 한 배치의 실패가 다른 배치에 영향을 주지 않게 한다.
        for (long merchant : merchants) {
            Batch batch;
            try {
                batch = transaction.execute(status -> settleMerchant(merchant, day, from, to));
            } catch (InsufficientFund exception) {
                // 배치번호·자금 이력·전문이 함께 롤백되어 시작 재원 적재 후 같은 정산일로 다시 실행할 수 있다.
                insufficient++;
                log.warn("PG 재원 잔액 부족으로 배치를 만들지 않았습니다. {}", exception.getMessage());
                continue;
            }
            if (batch != null) {
                batches++;
                payments += batch.count();
                amount = amount.add(batch.amount());
            }
        }
        return new SettlementResult(batches, payments, amount, insufficient);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-02
     * 기능: 한 가맹점의 결제에 배치번호를 붙이고 PG 재원 송금 출금과 두 전문을 한 트랜잭션에 기록합니다.
     */
    private Batch settleMerchant(long merchantKey, LocalDate day, LocalDateTime from, LocalDateTime to) {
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
              AND batch_id IS NULL AND cancel_requested_at IS NULL AND platform_cancel_request_id IS NULL
            ORDER BY transaction_id FOR UPDATE
            """, (rs, i) -> new Payment(rs.getLong(1), rs.getString(2), rs.getBigDecimal(3)), merchantKey, from, to);
        if (payments.isEmpty()) {
            return null;
        }

        BigDecimal total = payments.stream().map(Payment::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        for (Payment payment : payments) {
            pg.update("UPDATE pg_db.pg_transaction SET batch_id = ? WHERE transaction_id = ?",
                ids.batchId(), payment.id());
        }
        remit(merchant, ids, total);
        insertOutbox(ids.depositMessageId(), merchant.key(), "PG_DEPOSIT", depositPayload(merchant, ids, payments, total));
        insertOutbox(ids.remittanceMessageId(), merchant.key(), "PG_REMITTANCE_COMPLETED",
            remittancePayload(merchant, ids, total));
        log.info("모의 PG 정산 배치 생성: {} 결제 {}건, 송금액 {}", ids.batchId(), payments.size(), total.toPlainString());
        return new Batch(payments.size(), total);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-02
     * 기능: 배치 송금액을 PG 재원 계좌에서 은행 송금으로 출금하고 잔액이 부족하면 배치 전체를 취소합니다.
     */
    private void remit(Merchant merchant, Ids ids, BigDecimal total) {
        // 개발용 대응 규칙: PG-001 → SIM-PG-FUND-001, PG-002 → SIM-PG-FUND-002
        String accountNumber = fundingAccountNumber(merchant.pgId());
        var account = pg.queryForMap("""
            SELECT account_id, balance FROM pg_db.pg_funding_account
            WHERE account_number = ? AND currency = 'KRW' FOR UPDATE
            """, accountNumber);
        long accountId = ((Number) account.get("account_id")).longValue();
        BigDecimal balance = ((BigDecimal) account.get("balance")).subtract(total);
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

    private void insertOutbox(String messageId, long merchantKey, String type, Map<String, Object> payload) {
        // 해시는 MySQL이 정규화해 저장한 JSON 문자열 기준으로 계산한다. 환불 모의 전문과 같은 방식이다.
        pg.update("""
            INSERT INTO pg_db.pg_outbox (message_id, merchant_key, message_type, payload, payload_hash, status, created_at)
            SELECT ?, ?, ?, src.body, SHA2(CAST(src.body AS CHAR CHARACTER SET utf8mb4), 256), 'PENDING', UTC_TIMESTAMP(3)
            FROM (SELECT CAST(? AS JSON) AS body) src
            """, messageId, merchantKey, type, json.writeValueAsString(payload));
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

    static String openingEventKey(String accountNumber) {
        return "OPENING_FUND:" + accountNumber;
    }

    static String remittanceEventKey(String batchId) {
        return "BANK_REMITTANCE:" + batchId;
    }

    private static LocalDateTime toUtc(LocalDate day) {
        return day.atStartOfDay(BUSINESS_ZONE).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
    }

    record Merchant(long key, String pgId, String mid, String platformCode, String accountRef) {}

    record Payment(long id, String paymentId, BigDecimal amount) {}

    /** 전문 번호는 기존 일일 수집 패턴(LAB-DAILY-%-yyyyMMdd:%)에 맞춘다. */
    record Ids(String batchId, String depositMessageId, String remittanceMessageId, String bankTransactionRef) {
        static Ids of(LocalDate day, String pgId, String mid) {
            String date = day.format(DateTimeFormatter.BASIC_ISO_DATE);
            String suffix = date + ":" + pgId + ":" + mid;
            String batchId = "PGB-" + date + "-" + pgId + "-" + mid;
            return new Ids(batchId, "LAB-DAILY-DEPOSIT-" + suffix, "LAB-DAILY-REMIT-" + suffix, "SIM-BTX-" + batchId);
        }
    }

    private record Batch(int count, BigDecimal amount) {}

    private static final class InsufficientFund extends RuntimeException {
        private InsufficientFund(String message) {
            super(message);
        }
    }

    /** 이번 실행에서 새로 만든 배치 수, 결제 수, 송금 총액과 잔액 부족으로 남긴 배치 수. */
    public record SettlementResult(int batches, int payments, BigDecimal amount, int insufficient) {}
}
