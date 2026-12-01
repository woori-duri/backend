/**
 * 담당자: 최종관
 * 날짜: 2026-11-30
 * 기능: 플랫폼 취소 판단과 PG 은행 반환 결과를 은행 발신함에 기록합니다.
 */
package com.woori.wooriduri.external.service;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class ExternalRefundReplyService {
    private final JdbcTemplate bank;

    public ExternalRefundReplyService(@Qualifier("bankJdbcTemplate") JdbcTemplate bank) {
        this.bank = bank;
    }

    /** 확정된 은행 상태를 읽어 발신 대기 메시지를 만든다. */
    public void enqueue() {
        // 같은 환불의 보류와 거절은 서로 다른 판단이다. 같은 상태를 다시 읽으면 최초 메시지를 유지한다.
        enqueue("""
            SELECT 'PLATFORM' AS peer_type, m.peer_id, 'REFUND_HOLD_RESULT' AS message_type,
                   CONCAT(r.refund_id, ':', r.status) AS external_id,
                   JSON_OBJECT('refund_id', CAST(r.refund_id AS CHAR),
                       'platform_code', m.peer_id, 'order_id', p.order_id,
                       'pg_id', p.pg_id, 'payment_id', p.payment_id,
                       'cancel_request_id', m.external_id, 'status', r.status, 'reason', r.reason) AS payload
            FROM bank_settlement_db.settlement_refund r
            JOIN bank_interface_db.interface_message m ON m.message_id = r.platform_message_id
            JOIN bank_interface_db.interface_pg_payment p ON p.payment_record_id = r.payment_record_id
            WHERE r.status IN ('HELD', 'REJECTED', 'APPROVED')
              AND m.direction = 'IN' AND m.peer_type = 'PLATFORM' AND m.message_type = 'PLATFORM_REFUND'
            """);
        // 고객 환불 완료로 상태가 바뀌어도 실제 은행 반환에 성공한 거래는 PG에 회신할 수 있다.
        // 계정계 반환 행이 없는 미입금 취소에서는 이 메시지를 생성하지 않는다.
        enqueue("""
            SELECT 'PG' AS peer_type, p.pg_id AS peer_id, 'REFUND_RESULT' AS message_type,
                   CONCAT(r.refund_id, ':BANK_RETURNED') AS external_id,
                   JSON_OBJECT('refund_id', CAST(r.refund_id AS CHAR),
                       'platform_code', p.platform_id, 'order_id', p.order_id,
                       'pg_id', p.pg_id, 'payment_id', p.payment_id,
                       'amount', CAST(c.amount AS CHAR), 'currency', 'KRW',
                       'status', 'BANK_RETURNED',
                       'completed_at', DATE_FORMAT(c.completed_at, '%Y-%m-%dT%H:%i:%s.%fZ')) AS payload
            FROM bank_settlement_db.settlement_refund r
            JOIN bank_core_db.core_refund c ON c.refund_id = r.refund_id
            JOIN bank_interface_db.interface_pg_payment p ON p.payment_record_id = c.payment_record_id
            WHERE r.status IN ('BANK_RETURNED', 'COMPLETED') AND c.status = 'SUCCEEDED'
            """);
    }

    private void enqueue(String candidates) {
        // 발신함의 고유 키로 재시도와 동시 실행을 제어한다. 이미 전송한 상태나 본문도 보존한다.
        bank.update("""
            INSERT INTO bank_interface_db.interface_message
                (direction, peer_type, peer_id, message_type, external_id, payload, payload_hash, status, created_at)
            SELECT 'OUT', source.peer_type, source.peer_id, source.message_type, source.external_id,
                   source.payload, SHA2(CAST(source.payload AS CHAR CHARACTER SET utf8mb4), 256),
                   'PENDING', UTC_TIMESTAMP(3)
            FROM (
            """ + candidates + """
            ) source
            ON DUPLICATE KEY UPDATE message_id = interface_message.message_id
            """);
    }
}
