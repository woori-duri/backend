/**
 * 담당자: 김다윤
 * 날짜: 2026-12-04
 * 기능: 서로 다른 페이지의 주문이 같은 결제를 참조할 때 전체 범위에서 중복을 탐지하는지 검증합니다.
 */
package com.woori.wooriduri.settlement.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@Transactional
class TradeReconciliationRepositoryIntegrationTest {
    @Autowired @Qualifier("bankJdbcTemplate") JdbcTemplate bank;
    @Autowired TradeReconciliationRepository repository;

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 페이지 밖의 동일 결제 참조도 차단하고 주문 없는 결제와 혼동하지 않는지 확인합니다.
     */
    @Test
    void detectsDuplicateReferencesAcrossSeparatePages() {
        String ref = "RECON-TEST-" + UUID.randomUUID();
        bank.update("""
            INSERT INTO bank_interface_db.interface_message
                (direction, peer_type, peer_id, message_type, external_id, payload, payload_hash, status, created_at)
            VALUES ('IN', 'PLATFORM', ?, 'PLATFORM_ORDER', ?, '{}', REPEAT('a', 64), 'APPLIED', UTC_TIMESTAMP(3))
            """, ref, ref);
        long message = bank.queryForObject("""
            SELECT message_id FROM bank_interface_db.interface_message
            WHERE direction='IN' AND peer_type='PLATFORM' AND peer_id=?
              AND message_type='PLATFORM_ORDER' AND external_id=?
            """, Long.class, ref, ref);
        long first = insertOrder(message, ref, "FIRST");
        long second = insertOrder(message, ref, "SECOND");
        var duplicates = repository.findDuplicatePaymentOrders();
        assertTrue(duplicates.contains(first));
        assertTrue(duplicates.contains(second));
        var firstPage = repository.findAfter(first - 1, 1, duplicates);
        var secondPage = repository.findAfter(second - 1, 1, duplicates);
        assertEquals(first, firstPage.getFirst().orderRecordId());
        assertEquals(second, secondPage.getFirst().orderRecordId());
        assertTrue(firstPage.getFirst().paymentReferenceCount() > 1);
        assertTrue(secondPage.getFirst().paymentReferenceCount() > 1);
    }

    private long insertOrder(long message, String ref, String order) {
        bank.update("""
            INSERT INTO bank_interface_db.interface_platform_order
                (source_message_id,platform_id,order_id,merchant_id,pg_id,pg_payment_id,
                 order_amount_krw,canceled_amount_krw,currency,order_status,account_snapshot,
                 source_revision,ordered_at)
            VALUES (?,?,?,'SYNTHETIC',?,?,10000,0,'KRW','PAID','{}',1,UTC_TIMESTAMP(3))
            """, message, ref, order, ref, ref);
        return bank.queryForObject("""
            SELECT order_record_id FROM bank_interface_db.interface_platform_order WHERE platform_id=? AND order_id=?
            """, Long.class, ref, order);
    }
}
