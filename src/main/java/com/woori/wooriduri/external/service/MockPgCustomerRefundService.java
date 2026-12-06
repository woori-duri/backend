/**
 * 담당자: 최종관
 * 날짜: 2026-12-04
 * 기능: 은행 반환이 끝났거나 송금 전 취소가 승인된 결제의 고객 환불 성공 전문을 모의 PG가 한 번 생성합니다.
 */
package com.woori.wooriduri.external.service;

import java.util.Collections;
import java.util.List;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class MockPgCustomerRefundService {
    private static final int PAGE_SIZE = 250;
    private final JdbcTemplate pg;
    private final JdbcTemplate platform;

    public MockPgCustomerRefundService(@Qualifier("pgJdbcTemplate") JdbcTemplate pg,
            @Qualifier("platformJdbcTemplate") JdbcTemplate platform) {
        this.pg = pg;
        this.platform = platform;
    }

    /** 시연용 결과를 PG 전송함에 쓴다. 은행의 환불 상태는 기존 수집기가 갱신한다. */
    public void generateResults() {
        refundUnremitted();
        // 원 PG 결제에 있는 플랫폼·주문·결제·금액이 회신과 일치할 때만 성공 결과를 만든다.
        // 은행 회신 ID로 고정한 메시지 키에 PG 전송함의 UNIQUE 제약이 적용된다.
        // 두 실행이 겹치거나 다시 실행해도 기존 전문과 전송 상태를 보존한다.
        pg.update("""
            INSERT INTO pg_db.pg_outbox
                (message_id, merchant_key, message_type, payload, payload_hash, status, created_at)
            SELECT src.result_id, src.merchant_key, 'REFUND_RESULT', src.body,
                   SHA2(CAST(src.body AS CHAR CHARACTER SET utf8mb4), 256), 'PENDING', UTC_TIMESTAMP(3)
            FROM (
                SELECT CONCAT('MOCK-CUSTOMER-REFUND:', i.bank_message_id) AS result_id,
                       m.merchant_key,
                       JSON_OBJECT('pg_id', m.pg_id, 'platform_code', m.platform_code,
                           'payment_id', t.payment_id, 'order_id', t.order_ref,
                           'amount', CAST(t.amount_krw AS CHAR), 'currency', 'KRW',
                           'status', 'SUCCEEDED') AS body
                FROM pg_db.bank_refund_reply_inbox i
                JOIN pg_db.pg_merchant m ON m.pg_id = i.peer_id
                  AND m.platform_code = i.payload->>'$.platform_code'
                JOIN pg_db.pg_transaction t ON t.merchant_key = m.merchant_key
                  AND t.pg_id = m.pg_id AND t.payment_id = i.payload->>'$.payment_id'
                  AND t.order_ref = i.payload->>'$.order_id'
                  AND CAST(t.amount_krw AS CHAR) = i.payload->>'$.amount'
                WHERE i.message_type = 'REFUND_RESULT' AND i.payload->>'$.status' = 'BANK_RETURNED'
                  AND i.payload->>'$.pg_id' = m.pg_id AND i.payload->>'$.currency' = 'KRW'
            ) src
            ON DUPLICATE KEY UPDATE outbox_id = pg_outbox.outbox_id
            """);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-04
     * 기능: 은행이 취소를 승인했고 은행에 송금하지 않은 결제의 고객 환불 성공 전문을 만듭니다.
     */
    private void refundUnremitted() {
        // 은행의 취소 승인 회신은 플랫폼이 받는다. 승인 전에는 고객에게 환불하지 않는다.
        var approved = platform.query("""
            SELECT payload->>'$.pg_id', payload->>'$.payment_id' FROM platform_db.bank_refund_reply_inbox
            WHERE message_type = 'REFUND_HOLD_RESULT' AND payload->>'$.status' = 'APPROVED'
            ORDER BY bank_message_id
            """, (rs, i) -> List.of(rs.getString(1), rs.getString(2)));
        for (int start = 0; start < approved.size(); start += PAGE_SIZE) {
            var chunk = approved.subList(start, Math.min(start + PAGE_SIZE, approved.size()));
            // 미송금 전문이 있는 결제만 대상이다. 송금한 결제는 은행 반환 뒤 generateResults가 처리한다.
            pg.update("""
                INSERT INTO pg_db.pg_outbox
                    (message_id, merchant_key, message_type, payload, payload_hash, status, created_at)
                SELECT src.result_id, src.merchant_key, 'REFUND_RESULT', src.body,
                       SHA2(CAST(src.body AS CHAR CHARACTER SET utf8mb4), 256), 'PENDING', UTC_TIMESTAMP(3)
                FROM (
                    SELECT CONCAT('MOCK-CUSTOMER-REFUND:TX-', t.transaction_id) AS result_id, e.merchant_key,
                           JSON_SET(e.payload, '$.status', 'SUCCEEDED') AS body
                    FROM pg_db.pg_transaction t
                    JOIN pg_db.pg_outbox e ON e.message_id = CONCAT('%s', t.transaction_id)
                    WHERE t.batch_id IS NULL AND (t.pg_id, t.payment_id) IN (%s)
                ) src
                ON DUPLICATE KEY UPDATE outbox_id = pg_outbox.outbox_id
                """.formatted(MockPgSettlementService.EXCLUDED_MESSAGE,
                    String.join(", ", Collections.nCopies(chunk.size(), "(?, ?)"))),
                chunk.stream().flatMap(List::stream).toArray());
        }
    }
}
