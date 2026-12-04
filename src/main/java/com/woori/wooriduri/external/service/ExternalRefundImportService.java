/**
 * 담당자: 최종관
 * 날짜: 2026-12-04
 * 기능: 기준 시각까지의 플랫폼 취소 요청, PG 미송금 확정 및 고객 환불 결과를 수집합니다.
 */
package com.woori.wooriduri.external.service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import javax.sql.DataSource;

import com.woori.wooriduri.corebank.repository.CorePayoutReservationRepository;
import com.woori.wooriduri.corebank.repository.CoreRefundRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
public class ExternalRefundImportService {
    private static final Logger log = LoggerFactory.getLogger(ExternalRefundImportService.class);
    private static final int PAGE_SIZE = 100;
    private final JdbcTemplate platform;
    private final JdbcTemplate pg;
    private final JdbcTemplate bank;
    private final CorePayoutReservationRepository locks;
    private final CoreRefundRepository refunds;
    private final ObjectMapper json;
    private final TransactionTemplate transaction;

    public ExternalRefundImportService(@Qualifier("platformJdbcTemplate") JdbcTemplate platform,
            @Qualifier("pgJdbcTemplate") JdbcTemplate pg, @Qualifier("bankJdbcTemplate") JdbcTemplate bank,
            @Qualifier("bankDataSource") DataSource dataSource, CorePayoutReservationRepository locks,
            CoreRefundRepository refunds, ObjectMapper json) {
        this.platform = platform;
        this.pg = pg;
        this.bank = bank;
        this.locks = locks;
        this.refunds = refunds;
        this.json = json;
        transaction = new TransactionTemplate(new JdbcTransactionManager(dataSource));
    }

    /** 주문의 취소 요청을 환불 심사에 연결한다. 자금 반환은 정산계 승인 후 계정계가 실행한다. */
    public void collectRequests() {
        collectRequests(null);
    }

    /** 기준 시각보다 나중에 요청된 취소는 다음 수집으로 미룬다. null이면 전체를 수집한다. */
    public void collectRequests(LocalDateTime throughUtc) {
        long after = 0;
        var counts = new HashMap<String, Integer>();
        while (true) {
            var rows = platform.query("""
                SELECT t.trade_id, c.platform_code, t.order_id, t.pg_id, t.pg_payment_id,
                       t.cancel_request_id, t.cancel_reason, t.amount_krw
                FROM platform_db.platform_trade t
                JOIN platform_db.platform_company c ON c.platform_key = t.platform_key
                WHERE t.trade_id > ? AND t.cancel_status = 'REQUESTED'
                  AND t.cancel_request_id IS NOT NULL AND t.pg_payment_id IS NOT NULL
                  AND (? IS NULL OR t.cancel_requested_at IS NULL OR t.cancel_requested_at <= ?)
                ORDER BY t.trade_id LIMIT ?
                """, (rs, i) -> new Cancellation(rs.getLong(1), rs.getString(2), rs.getString(3),
                    rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7), rs.getBigDecimal(8)),
                after, throughUtc, throughUtc, PAGE_SIZE);
            for (var row : rows) {
                after = row.id();
                String state = transaction.execute(status -> receiveRequest(row));
                if (state != null) counts.merge(state, 1, Integer::sum);
            }
            if (rows.size() < PAGE_SIZE) {
                log.info("환불 요청 수집 완료: 접수 {}건, 보류 {}건, 거절 {}건", counts.getOrDefault("REQUESTED", 0),
                    counts.getOrDefault("HELD", 0), counts.getOrDefault("REJECTED", 0));
                return;
            }
        }
    }

    /** 새로 처리한 환불 상태를 돌려준다. 이미 처리했거나 아직 처리할 수 없으면 null이다. */
    private String receiveRequest(Cancellation row) {
        // 지급·반환과 같은 주문 행을 먼저 잠가 지급이 동시에 확정되는 경우에도 최신 상태를 본다.
        var orderIds = bank.queryForList("""
            SELECT order_record_id FROM bank_interface_db.interface_platform_order
            WHERE platform_id = ? AND order_id = ? AND pg_id = ? AND pg_payment_id = ?
            """, Long.class, row.platform(), row.order(), row.pg(), row.payment());
        if (orderIds.isEmpty() || !locks.lockOrder(orderIds.getFirst())) return null;
        long orderId = orderIds.getFirst();
        var message = receive("PLATFORM", row.platform(), "PLATFORM_REFUND", row.reference(),
            json.writeValueAsString(Map.of("platform_code", row.platform(), "order_id", row.order(),
                "pg_id", row.pg(), "payment_id", row.payment(), "cancel_request_id", row.reference(),
                "amount", row.amount().toPlainString(), "reason", row.reason() == null ? "" : row.reason())));
        if (message == null) return null;

        var payments = bank.queryForList("""
            SELECT payment_record_id, amount_krw FROM bank_interface_db.interface_pg_payment
            WHERE pg_id = ? AND payment_id = ? AND platform_id = ? AND order_id = ? FOR UPDATE
            """, row.pg(), row.payment(), row.platform(), row.order());
        // PG 승인 기록이 늦게 도착하면 원문을 접수 상태로 두고 다음 실행에서 다시 확인한다.
        if (payments.isEmpty()) return null;
        var payment = payments.getFirst();
        long paymentId = ((Number) payment.get("payment_record_id")).longValue();
        if (row.amount().compareTo((BigDecimal) payment.get("amount_krw")) != 0) {
            finish(message, "REJECTED", "플랫폼 취소액과 PG 원결제액이 다릅니다.");
            return "REJECTED";
        }

        var payouts = refunds.lockOrderPayouts(orderId);
        boolean paid = payouts.stream().anyMatch(p ->
            "PAID".equals(p.status()) || "SUCCEEDED".equals(p.transferStatus()) || p.hasLedger());
        boolean pending = payouts.stream().anyMatch(p ->
            p.transferStatus() != null && !"FAILED".equals(p.transferStatus()));
        String state = paid ? "REJECTED" : pending ? "HELD" : "REQUESTED";
        String reason = paid ? "REFUND_ALREADY_PAID" : pending ? "PAYOUT_PENDING" : null;

        // 동일 PG 결제의 기존 환불 승인·반환 이력을 반복 수집으로 덮어쓰지 않는다.
        bank.update("""
            INSERT INTO bank_settlement_db.settlement_refund
                (payment_record_id, order_record_id, platform_message_id, amount, status, reason, requested_at, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, UTC_TIMESTAMP(3), UTC_TIMESTAMP(3))
            ON DUPLICATE KEY UPDATE refund_id = refund_id
            """, paymentId, orderId, message, row.amount(), state, reason);
        if (paid) {
            // 원천 취소 요청으로 차단된 지급은 거절 상태로 바꾼다. 이미 나간 금액에는 손대지 않는다.
            bank.update("""
                UPDATE bank_interface_db.interface_platform_order SET cancel_status = 'REJECTED'
                WHERE order_record_id = ? AND cancel_status = 'REQUESTED'
                """, orderId);
        } else {
            bank.update("""
                UPDATE bank_interface_db.interface_platform_order SET cancel_status = 'REQUESTED'
                WHERE order_record_id = ? AND cancel_status = 'NONE'
                """, orderId);
        }
        finish(message, paid ? "REJECTED" : "APPLIED", reason);
        return state;
    }

    /** PG 고객 환불 결과만 읽는다. 이 작업에서는 돈이나 원장을 변경하지 않는다. */
    public void collectResults() {
        long after = 0;
        while (true) {
            var rows = pg.query("""
                SELECT o.outbox_id, o.message_id, o.payload, m.pg_id, m.platform_code, m.pg_merchant_id, o.message_type
                FROM pg_db.pg_outbox o JOIN pg_db.pg_merchant m ON m.merchant_key = o.merchant_key
                WHERE o.outbox_id > ? AND o.message_type IN ('REFUND_RESULT', 'REFUND_REMITTANCE_EXCLUDED')
                  AND o.status IN ('PENDING', 'RETRY', 'ACKED')
                ORDER BY o.outbox_id LIMIT ?
                """, (rs, i) -> new Result(rs.getLong(1), rs.getString(2), rs.getString(3),
                    rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7)), after, PAGE_SIZE);
            for (var row : rows) {
                after = row.id();
                transaction.executeWithoutResult(status -> receiveResult(row));
            }
            if (rows.size() < PAGE_SIZE) return;
        }
    }

    private void receiveResult(Result row) {
        // 미송금 확정과 고객 환불 결과는 원천에서 별도 메시지로 보낸다.
        boolean exclusion = "REFUND_REMITTANCE_EXCLUDED".equals(row.type());
        Long message = receive("PG", row.pg(), exclusion ? row.type() : "REFUND_RESULT", row.reference(), row.payload());
        if (message == null) return;
        JsonNode body = json.readTree(row.payload());
        String amount = field(body, "amount");
        String result = field(body, "status");
        if (!row.pg().equals(field(body, "pg_id")) || !row.platform().equals(field(body, "platform_code"))
                || !"KRW".equals(field(body, "currency")) || !amount.matches("[0-9]{1,19}")
                || !(exclusion ? "EXCLUDED".equals(result) : "SUCCEEDED".equals(result) || "FAILED".equals(result))
                || field(body, "payment_id").isBlank() || field(body, "order_id").isBlank()) {
            finish(message, "REJECTED", "PG 환불 결과의 형식 또는 발신 정보가 올바르지 않습니다.");
            return;
        }
        var rows = bank.queryForList("""
            SELECT r.refund_id, r.status, r.amount, p.deposit_id
            FROM bank_settlement_db.settlement_refund r
            JOIN bank_interface_db.interface_pg_payment p ON p.payment_record_id = r.payment_record_id
            WHERE p.pg_id = ? AND p.payment_id = ? AND p.platform_id = ?
              AND p.order_id = ? AND p.pg_merchant_id = ? FOR UPDATE
            """, row.pg(), field(body, "payment_id"), row.platform(), field(body, "order_id"), row.mid());
        if (rows.isEmpty()) return;
        var refund = rows.getFirst();
        if (new BigDecimal(amount).compareTo((BigDecimal) refund.get("amount")) != 0
                || "REJECTED".equals(refund.get("status"))) {
            finish(message, "REJECTED", "은행 환불 금액과 다르거나 은행에서 거절한 건입니다.");
            return;
        }
        if (exclusion || "COMPLETED".equals(refund.get("status"))) {
            // PG 미송금 확정 원문을 검증해 저장한다. 취소 승인 상태는 정산계가 정한다.
            finish(message, "APPLIED", null);
            return;
        }
        boolean bankReturned = "BANK_RETURNED".equals(refund.get("status"));
        boolean noReturn = "APPROVED".equals(refund.get("status")) && refund.get("deposit_id") == null
            && hasExclusion(row, body, amount);
        // 둘 다 충족되지 않으면 원문만 보관하고 다음 실행에서 재검사한다.
        if (!bankReturned && !noReturn) return;
        bank.update("""
            UPDATE bank_settlement_db.settlement_refund
            SET pg_result_message_id = ?, status = ?, reason = ?, updated_at = UTC_TIMESTAMP(3)
            WHERE refund_id = ?
            """, message, "SUCCEEDED".equals(result) ? "COMPLETED" : refund.get("status"),
            "FAILED".equals(result) ? "PG_CUSTOMER_REFUND_FAILED" : null, refund.get("refund_id"));
        finish(message, "APPLIED", null);
    }

    private boolean hasExclusion(Result row, JsonNode body, String amount) {
        // DB에 입금이 없다는 사실만으로 판단하지 않는다. PG가 배치 제외를 확정한 증빙이 필요하다.
        return Boolean.TRUE.equals(bank.queryForObject("""
            SELECT EXISTS (
                SELECT 1 FROM bank_interface_db.interface_message m
                WHERE m.direction = 'IN' AND m.peer_type = 'PG' AND m.peer_id = ?
                  AND m.message_type = 'REFUND_REMITTANCE_EXCLUDED' AND m.status = 'APPLIED'
                  AND m.payload->>'$.platform_code' = ? AND m.payload->>'$.payment_id' = ?
                  AND m.payload->>'$.order_id' = ?
                  AND CAST(m.payload->>'$.amount' AS DECIMAL(19,0)) = ?
            ) AND NOT EXISTS (
                SELECT 1 FROM bank_interface_db.interface_pg_batch b
                JOIN bank_interface_db.interface_pg_batch_item i ON i.batch_record_id = b.batch_record_id
                WHERE b.pg_id = ? AND i.payment_id = ?
            )
            """, Boolean.class, row.pg(), row.platform(), field(body, "payment_id"), field(body, "order_id"),
            new BigDecimal(amount), row.pg(), field(body, "payment_id")));
    }

    private Long receive(String peerType, String peer, String type, String reference, String payload) {
        String hash = ExternalTradeImportService.sha256(payload);
        bank.update("""
            INSERT INTO bank_interface_db.interface_message
                (direction, peer_type, peer_id, message_type, external_id, payload, payload_hash, status, created_at)
            VALUES ('IN', ?, ?, ?, ?, ?, ?, 'RECEIVED', UTC_TIMESTAMP(3))
            ON DUPLICATE KEY UPDATE message_id = message_id
            """, peerType, peer, type, reference, payload, hash);
        var message = bank.queryForMap("""
            SELECT message_id, status, payload_hash FROM bank_interface_db.interface_message
            WHERE direction = 'IN' AND peer_type = ? AND peer_id = ? AND message_type = ? AND external_id = ?
            FOR UPDATE
            """, peerType, peer, type, reference);
        // 같은 원천 ID로 본문을 바꿔 보내도 최초 원문·업무 결과를 보존한다.
        return "RECEIVED".equals(message.get("status")) && hash.equals(message.get("payload_hash"))
            ? ((Number) message.get("message_id")).longValue() : null;
    }

    private void finish(long messageId, String state, String reason) {
        bank.update("""
            UPDATE bank_interface_db.interface_message
            SET status = ?, last_error = ?, processed_at = UTC_TIMESTAMP(3) WHERE message_id = ?
            """, state, reason, messageId);
    }

    private static String field(JsonNode body, String name) {
        JsonNode node = body.path(name);
        return node.isTextual() ? node.asText() : "";
    }

    private record Cancellation(long id, String platform, String order, String pg, String payment,
                                String reference, String reason, BigDecimal amount) {}
    private record Result(long id, String reference, String payload, String pg, String platform, String mid, String type) {}
}
