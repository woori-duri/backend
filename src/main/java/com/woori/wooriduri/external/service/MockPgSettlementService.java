/**
 * 담당자: 최종관
 * 날짜: 2026-12-02
 * 기능: 모의 PG가 하루치 승인 결제를 가맹점별로 묶어 PG 자금 입출금과 정산명세·송금 완료 전문을 생성합니다.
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
     * 기능: 한국 시간 기준 정산일에 승인된 미정산 결제를 가맹점별 배치로 정산합니다.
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
        BigDecimal amount = BigDecimal.ZERO;
        // 가맹점 배치마다 PG 트랜잭션을 나눠 한 배치의 실패가 다른 배치에 영향을 주지 않게 한다.
        for (long merchant : merchants) {
            Batch batch = transaction.execute(status -> settleMerchant(merchant, day, from, to));
            if (batch != null) {
                batches++;
                payments += batch.count();
                amount = amount.add(batch.amount());
            }
        }
        return new SettlementResult(batches, payments, amount);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-02
     * 기능: 한 가맹점의 결제에 배치번호를 붙이고 PG 자금 입금·송금 출금과 두 전문을 한 트랜잭션에 기록합니다.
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
        moveFunds(merchant, ids, payments, total);
        insertOutbox(ids.depositMessageId(), merchant.key(), "PG_DEPOSIT", depositPayload(merchant, ids, payments, total));
        insertOutbox(ids.remittanceMessageId(), merchant.key(), "PG_REMITTANCE_COMPLETED",
            remittancePayload(merchant, ids, total));
        log.info("모의 PG 정산 배치 생성: {} 결제 {}건, 송금액 {}", ids.batchId(), payments.size(), total.toPlainString());
        return new Batch(payments.size(), total);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-02
     * 기능: 결제별 카드 정산 입금으로 PG 재원 잔액을 늘린 뒤 배치 송금액만큼 출금합니다.
     */
    private void moveFunds(Merchant merchant, Ids ids, List<Payment> payments, BigDecimal total) {
        // 개발용 대응 규칙: PG-001 → SIM-PG-FUND-001, PG-002 → SIM-PG-FUND-002
        var account = pg.queryForMap("""
            SELECT account_id, balance FROM pg_db.pg_funding_account
            WHERE account_number = ? AND currency = 'KRW' FOR UPDATE
            """, fundingAccountNumber(merchant.pgId()));
        long accountId = ((Number) account.get("account_id")).longValue();
        BigDecimal balance = (BigDecimal) account.get("balance");
        for (Payment payment : payments) {
            balance = balance.add(payment.amount());
            insertFund(accountId, merchant.pgId(), "CARD_SETTLEMENT_IN", payment.amount(), balance, ids.batchId(),
                payment.paymentId(), null, "CARD-IN:" + merchant.pgId() + ":" + payment.paymentId());
        }
        // 잔액이 음수가 되면 DB 제약으로 실패하고 이 배치 전체가 롤백된다.
        balance = balance.subtract(total);
        insertFund(accountId, merchant.pgId(), "REMITTANCE_OUT", total, balance, ids.batchId(), null,
            ids.bankTransactionRef(), "REMIT:" + ids.batchId());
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

    /** 이번 실행에서 새로 만든 배치 수, 결제 수와 송금 총액. */
    public record SettlementResult(int batches, int payments, BigDecimal amount) {}
}
