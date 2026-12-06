/**
 * 담당자: 최종관
 * 날짜: 2026-11-30
 * 기능: 은행 환불 회신을 모의 상대 DB에 저장하고 수신 확인을 기록합니다.
 */
package com.woori.wooriduri.external.service;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class ExternalRefundDeliveryService {
    private static final int PAGE_SIZE = 100;
    private final JdbcTemplate bank;
    private final JdbcTemplate platform;
    private final JdbcTemplate pg;

    public ExternalRefundDeliveryService(@Qualifier("bankJdbcTemplate") JdbcTemplate bank,
            @Qualifier("platformJdbcTemplate") JdbcTemplate platform,
            @Qualifier("pgJdbcTemplate") JdbcTemplate pg) {
        this.bank = bank;
        this.platform = platform;
        this.pg = pg;
    }

    /** 발신 대기와 재시도 상태만 읽고, 한 건의 실패가 다음 건의 전달을 막지 않게 한다. */
    public DeliveryResult deliver() {
        long after = 0;
        int acknowledged = 0;
        int retry = 0;
        while (true) {
            var rows = bank.query("""
                SELECT message_id, peer_type, peer_id, message_type, external_id, payload, payload_hash
                FROM bank_interface_db.interface_message
                WHERE message_id > ? AND direction = 'OUT' AND status IN ('PENDING', 'RETRY')
                  AND ((peer_type = 'PLATFORM' AND message_type = 'REFUND_HOLD_RESULT')
                       OR (peer_type = 'PG' AND message_type = 'REFUND_RESULT'))
                ORDER BY message_id LIMIT ?
                """, (rs, index) -> new Reply(rs.getLong(1), rs.getString(2), rs.getString(3),
                    rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7)), after, PAGE_SIZE);
            for (Reply reply : rows) {
                after = reply.id();
                String failure = store(reply);
                // 상대 DB의 저장이 끝난 뒤에만 ACK를 남긴다. 중간에 종료되면 같은 ID로 다시 전달한다.
                int updated = bank.update("""
                    UPDATE bank_interface_db.interface_message
                    SET status = ?, last_error = ?, attempt_count = attempt_count + 1,
                        processed_at = IF(? = 'ACKED', UTC_TIMESTAMP(3), processed_at)
                    WHERE message_id = ? AND status IN ('PENDING', 'RETRY')
                    """, failure == null ? "ACKED" : "RETRY", failure,
                    failure == null ? "ACKED" : "RETRY", reply.id());
                if (updated == 1) {
                    if (failure == null) acknowledged++;
                    else retry++;
                }
            }
            if (rows.size() < PAGE_SIZE) {
                return new DeliveryResult(acknowledged, retry);
            }
        }
    }

    private String store(Reply reply) {
        boolean toPlatform = "PLATFORM".equals(reply.peerType());
        JdbcTemplate recipient = toPlatform ? platform : pg;
        String inbox = toPlatform ? "platform_db.bank_refund_reply_inbox" : "pg_db.bank_refund_reply_inbox";
        try {
            // 실행기가 트랜잭션 밖에서 호출한다. 상대 DB에서 INSERT가 커밋된 후 동일 ID의 본문을 검사한다.
            recipient.update("INSERT INTO " + inbox + """
                 (bank_message_id, peer_id, message_type, external_id, payload, payload_hash, received_at)
                VALUES (?, ?, ?, ?, ?, ?, UTC_TIMESTAMP(3))
                ON DUPLICATE KEY UPDATE bank_message_id = bank_message_id
                """, reply.id(), reply.peer(), reply.type(), reply.externalId(), reply.payload(), reply.hash());
            // 같은 ID의 수신 내용이 이미 다르면 덮어쓰거나 ACK하지 않는다.
            boolean matches = Boolean.TRUE.equals(recipient.queryForObject("SELECT EXISTS (SELECT 1 FROM "
                + inbox + " WHERE bank_message_id = ? AND peer_id = ? AND message_type = ?"
                + " AND external_id = ? AND payload_hash = ? AND payload = CAST(? AS JSON))",
                Boolean.class, reply.id(), reply.peer(), reply.type(), reply.externalId(), reply.hash(), reply.payload()));
            return matches ? null : "수신함에 같은 은행 메시지 ID로 다른 내용이 있습니다.";
        } catch (DataAccessException exception) {
            return "상대 DB 수신함 저장 또는 확인에 실패했습니다.";
        }
    }

    private record Reply(long id, String peerType, String peer, String type, String externalId,
                         String payload, String hash) {}

    public record DeliveryResult(int acknowledged, int retry) {}
}
