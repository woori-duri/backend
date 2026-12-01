/**
 * 담당자: 최종관
 * 날짜: 2026-11-30
 * 기능: 은행 반환 회신을 받은 모의 PG가 고객 환불 성공 전문을 한 번 생성합니다.
 */
package com.woori.wooriduri.external.service;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class MockPgCustomerRefundService {
    private final JdbcTemplate pg;

    public MockPgCustomerRefundService(@Qualifier("pgJdbcTemplate") JdbcTemplate pg) {
        this.pg = pg;
    }

    /** 시연용 결과를 PG 전송함에 쓴다. 은행의 환불 상태는 기존 수집기가 갱신한다. */
    public void generateResults() {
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
}
