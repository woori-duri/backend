/**
 * 담당자: 최종관
 * 날짜: 2026-12-02
 * 기능: 모의 PG 정산 전문이 은행 명세·송금 수집기의 계약 필드와 합계 규칙을 지키는지 검증합니다.
 */
package com.woori.wooriduri.external.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MockPgSettlementServiceTest {
    private final MockPgSettlementService.Merchant merchant =
        new MockPgSettlementService.Merchant(1, "PG-001", "MID-AIR-001", "PLT-AIR-001", "SIM-FUND-1001");
    private final MockPgSettlementService.Ids ids =
        MockPgSettlementService.Ids.of(LocalDate.of(2026, 6, 1), "PG-001", "MID-AIR-001");
    private final List<MockPgSettlementService.Payment> payments = List.of(
        new MockPgSettlementService.Payment(10, "PAY-A", new BigDecimal("56000")),
        new MockPgSettlementService.Payment(11, "PAY-B", new BigDecimal("4000")));

    @Test
    void depositPayloadMatchesBatchImportContract() {
        var body = MockPgSettlementService.depositPayload(merchant, ids, payments, new BigDecimal("60000"));

        assertEquals(Set.of("pg_id", "batch_id", "platform_code", "mid", "account_ref", "currency",
            "declared_count", "declared_amount", "items"), body.keySet());
        assertEquals(2, body.get("declared_count"));
        assertEquals("60000", body.get("declared_amount"));
        @SuppressWarnings("unchecked")
        var items = (List<Map<String, Object>>) body.get("items");
        assertEquals(Set.of("payment_id", "statement_amount", "statement_fee"), items.getFirst().keySet());
        BigDecimal sum = items.stream().map(item -> new BigDecimal((String) item.get("statement_amount")))
            .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(new BigDecimal("60000"), sum);
    }

    @Test
    void remittanceAmountEqualsDeclaredAmountAndKeepsBatchLink() {
        var body = MockPgSettlementService.remittancePayload(merchant, ids, new BigDecimal("60000"));

        assertEquals("60000", body.get("amount"));
        assertEquals(ids.batchId(), body.get("batch_id"));
        assertEquals("SIM-FUND-1001", body.get("account_ref"));
        assertEquals(ids.bankTransactionRef(), body.get("bank_transaction_ref"));
    }

    @Test
    void messageIdsFollowDailyCollectionPattern() {
        // PgBatchImportService·PgRemittanceImportService의 일자별 LIKE 패턴과 같은 규칙이다.
        String pattern = "LAB-DAILY-.*-20260601:.*";
        assertTrue(ids.depositMessageId().matches(pattern));
        assertTrue(ids.remittanceMessageId().matches(pattern));
        assertTrue(ids.batchId().length() <= 100 && ids.bankTransactionRef().length() <= 100);
    }

    @Test
    void mapsPgToSeededFundingAccount() {
        assertEquals("SIM-PG-FUND-001", MockPgSettlementService.fundingAccountNumber("PG-001"));
        assertEquals("SIM-PG-FUND-002", MockPgSettlementService.fundingAccountNumber("PG-002"));
        assertThrows(IllegalStateException.class, () -> MockPgSettlementService.fundingAccountNumber("TOSS"));
    }

    @Test
    void usesFundTransactionTypesAndKeysFromDbSpec() {
        // DB 명세서: OPENING_FUND / PAYMENT_CAPTURED / BANK_REMITTANCE / BANK_RETURN / CUSTOMER_REFUND
        var allowed = Set.of("OPENING_FUND", "PAYMENT_CAPTURED", "BANK_REMITTANCE", "BANK_RETURN", "CUSTOMER_REFUND");
        assertTrue(allowed.contains(MockPgSettlementService.PAYMENT_CAPTURED));
        assertTrue(allowed.contains(MockPgSettlementService.BANK_REMITTANCE));
        // VARCHAR(24) 컬럼에 들어가야 한다.
        assertTrue(MockPgSettlementService.PAYMENT_CAPTURED.length() <= 24);
        // 결제·배치별 고정 키라 재실행해도 같은 키가 나와 UNIQUE(event_key)로 한 번만 반영된다.
        assertEquals("PAYMENT_CAPTURED:PG-001:PAY-A", MockPgSettlementService.capturedEventKey("PG-001", "PAY-A"));
        assertEquals("BANK_REMITTANCE:" + ids.batchId(), MockPgSettlementService.remittanceEventKey(ids.batchId()));
        assertTrue(MockPgSettlementService.remittanceEventKey(ids.batchId()).length() <= 200);
    }
}
