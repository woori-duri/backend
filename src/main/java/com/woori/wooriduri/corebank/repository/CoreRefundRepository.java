/**
 * 담당자: 최종관
 * 날짜: 2026-11-30
 * 기능: 승인 반환의 근거와 지급 이력을 읽고 잔액·반환액·원장을 저장합니다.
 */
package com.woori.wooriduri.corebank.repository;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import com.woori.wooriduri.corebank.dto.CoreRefundResponse;
import com.woori.wooriduri.corebank.dto.CoreRefundListResponse;

@Repository
public class CoreRefundRepository {
    private final JdbcTemplate jdbc;

    public CoreRefundRepository(@Qualifier("bankJdbcTemplate") JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record Facts(long refundId, long paymentId, Long orderId, Long depositId, Long fundId, String pgId,
                        String approval, BigDecimal amount, BigDecimal allocated, boolean linked) {}
    public record Payout(Long paymentId, long depositId, long fundId, String status, String transferStatus, boolean hasLedger, BigDecimal reserved) {}

    public record RequestRecord(long refundId, String retryPayloadHash) {}

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 같은 요청 키에 처음 연결된 반환 ID와 재시도 본문의 해시를 읽습니다.
     */
    public RequestRecord lockOperation(String actor, String key, long refundId, String retryHash, LocalDateTime at) {
        // 기존 실행 기록의 해시는 null이다. 중복 요청이 이전 기록을 덮어쓰지 않는다.
        jdbc.update("""
            INSERT INTO bank_core_db.core_refund_request (actor_hash, key_hash, refund_id, retry_payload_hash, created_at)
            VALUES (?, ?, ?, ?, ?) ON DUPLICATE KEY UPDATE refund_id = refund_id
            """, actor, key, refundId, retryHash, at);
        return jdbc.queryForObject("""
            SELECT refund_id, retry_payload_hash FROM bank_core_db.core_refund_request
            WHERE actor_hash = ? AND key_hash = ? FOR UPDATE
            """, (row, index) -> new RequestRecord(row.getLong("refund_id"), row.getString("retry_payload_hash")), actor, key);
    }

    public long lockRequest(String actor, String key, long refundId, LocalDateTime at) {
        return lockOperation(actor, key, refundId, null, at).refundId();
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 반환 지시·결제·주문·입금의 연결과 승인 금액을 확인합니다.
     */
    public Optional<Facts> findFacts(long refundId, boolean lock) {
        // 최초에는 잠글 대상을 찾고, 주문·입금·계좌를 잠근 뒤 최신 근거를 다시 읽는다.
        return jdbc.query("""
            SELECT r.refund_id, p.payment_record_id, COALESCE(r.order_record_id, tr.platform_order_id) AS order_id,
                   d.deposit_id, d.account_id AS fund_id, p.pg_id, r.status, r.amount, p.allocated_amount,
                   o.pg_id = p.pg_id AND o.pg_payment_id = p.payment_id AND o.platform_id = p.platform_id
                       AND o.order_id = p.order_id AND p.currency = 'KRW' AND d.pg_id = p.pg_id
                       AND d.deposit_status = 'SUCCEEDED' AND d.reconciliation_status = 'MATCHED'
                       AND dr.deposit_status = 'MATCHED' AND dr.core_posted_amount = d.amount
                       AND b.currency = 'KRW' AND b.pg_id = d.pg_id AND b.batch_id = d.external_deposit_id
                       AND b.message_id = d.manifest_message_id AND b.declared_amount = d.amount
                       AND b.platform_code = p.platform_id AND b.mid = p.pg_merchant_id
                       AND pr.payment_record_id = p.payment_record_id AND pr.status = 'MATCHED'
                       AND pr.statement_pg_settlement_amount = p.allocated_amount
                       AND (tr.platform_order_id IS NULL OR tr.platform_order_id = o.order_record_id) AS linked
            FROM bank_settlement_db.settlement_refund r
            JOIN bank_interface_db.interface_pg_payment p ON p.payment_record_id = r.payment_record_id
            LEFT JOIN bank_settlement_db.trade_reconciliations tr ON tr.pg_payment_id = p.payment_record_id
            LEFT JOIN bank_interface_db.interface_platform_order o
                ON o.order_record_id = COALESCE(r.order_record_id, tr.platform_order_id)
            LEFT JOIN bank_core_db.core_deposit d ON d.deposit_id = p.deposit_id
            LEFT JOIN bank_settlement_db.pg_deposit_reconciliations dr ON dr.deposit_id = d.deposit_id
            LEFT JOIN bank_interface_db.interface_pg_batch b ON b.batch_record_id = dr.batch_record_id
            LEFT JOIN bank_interface_db.interface_pg_batch_item bi
                ON bi.batch_record_id = b.batch_record_id AND bi.payment_id = p.payment_id
            LEFT JOIN bank_settlement_db.pg_settlement_reconciliations pr ON pr.batch_item_id = bi.batch_item_id
            WHERE r.refund_id = ?
            """ + (lock ? " FOR UPDATE" : ""), (row, index) -> new Facts(
                row.getLong("refund_id"), row.getLong("payment_record_id"), row.getObject("order_id", Long.class),
                row.getObject("deposit_id", Long.class), row.getObject("fund_id", Long.class), row.getString("pg_id"),
                row.getString("status"), row.getBigDecimal("amount"), row.getBigDecimal("allocated_amount"),
                row.getBoolean("linked")), refundId).stream().findFirst();
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: PG 코드로 등록된 활성 반환 계좌 후보를 읽습니다.
     */
    public List<Long> activeReturnAccounts(String pgId, boolean lock) {
        // 두 곳 이상이면 어느 계좌에 보내야 할지 판단할 수 없으므로 서비스에서 차단한다.
        return jdbc.queryForList("""
            SELECT account_id FROM bank_core_db.core_account
            WHERE owner_type = 'PG_RETURN' AND owner_ref = ? AND status = 'ACTIVE'
            ORDER BY account_id LIMIT 2
            """ + (lock ? " FOR UPDATE" : ""), Long.class, pgId);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 같은 주문에 속한 입점사·플랫폼 지급 지시와 이체 상태를 잠그고 읽습니다.
     */
    public List<Payout> lockOrderPayouts(long orderId) {
        return jdbc.query("""
            SELECT tr.pg_payment_id, i.deposit_id, i.from_account_id, i.status, t.status AS transfer_status, i.reserved_amount,
                   EXISTS (SELECT 1 FROM bank_core_db.core_ledger_entry l
                           WHERE l.transfer_payout_id = i.payout_id) AS has_ledger
            FROM bank_settlement_db.trade_reconciliations tr
            JOIN bank_settlement_db.seller_settlement_items s ON s.trade_reconciliation_id = tr.trade_reconciliation_id
            JOIN bank_settlement_db.settlement_payout_instruction i ON i.seller_settlement_item_id = s.seller_settlement_item_id
            LEFT JOIN bank_core_db.core_transfer t ON t.payout_id = i.payout_id
            WHERE tr.platform_order_id = ? ORDER BY i.payout_id FOR UPDATE
            """, (row, index) -> new Payout(row.getObject("pg_payment_id", Long.class), row.getLong("deposit_id"), row.getLong("from_account_id"),
                row.getString("status"), row.getString("transfer_status"), row.getBoolean("has_ledger"),
                row.getBigDecimal("reserved_amount")), orderId);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 반환할 주문의 지급 예약과 실행 대기 지시를 취소합니다.
     */
    public int cancelOrderPayouts(long orderId) {
        return jdbc.update("""
            UPDATE bank_settlement_db.settlement_payout_instruction i
            JOIN bank_settlement_db.seller_settlement_items s ON s.seller_settlement_item_id = i.seller_settlement_item_id
            JOIN bank_settlement_db.trade_reconciliations tr ON tr.trade_reconciliation_id = s.trade_reconciliation_id
            SET i.status = 'CANCELED', i.reserved_amount = 0
            WHERE tr.platform_order_id = ? AND i.status IN ('SCHEDULED', 'RESERVED', 'HELD')
            """, orderId);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 해당 결제의 예약만 풀고 합산 입금에 전액 반환 금액을 기록합니다.
     */
    public boolean returnDepositFunds(long deposit, BigDecimal amount, BigDecimal release) {
        return jdbc.update("""
            UPDATE bank_core_db.core_deposit
            SET reserved_amount = reserved_amount - ?, returned_amount = returned_amount + ?
            WHERE deposit_id = ? AND deposit_status = 'SUCCEEDED' AND reconciliation_status = 'MATCHED'
                AND reserved_amount >= ?
                AND amount - reserved_amount - paid_amount - returned_amount + ? >= ?
            """, release, amount, deposit, release, release, amount) == 1;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 다른 결제에 잡힌 예약금은 남겨 두고 반환액만 재원 계좌에서 뺍니다.
     */
    public boolean debitFund(long fund, BigDecimal amount, BigDecimal release, LocalDateTime at) {
        return jdbc.update("""
            UPDATE bank_core_db.core_account
            SET balance = balance - ?, held_balance = held_balance - ?, updated_at = ?
            WHERE account_id = ? AND owner_type = 'FUND' AND status = 'ACTIVE'
                AND held_balance >= ? AND balance - held_balance + ? >= ?
            """, amount, release, at, fund, release, release, amount) == 1;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 같은 PG의 활성 반환 계좌에 원금을 더합니다.
     */
    public boolean creditPg(long account, String pgId, BigDecimal amount, LocalDateTime at) {
        return jdbc.update("""
            UPDATE bank_core_db.core_account SET balance = balance + ?, updated_at = ?
            WHERE account_id = ? AND owner_type = 'PG_RETURN' AND owner_ref = ? AND status = 'ACTIVE'
                AND balance <= 9999999999999999999 - ?
            """, amount, at, account, pgId, amount) == 1;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 원결제에 연결된 반환 성공과 정산계의 은행 반환 완료 상태를 저장합니다.
     */
    public boolean recordBankReturn(Facts facts, long account, String hash, LocalDateTime requested, LocalDateTime completed) {
        jdbc.update("""
            INSERT INTO bank_core_db.core_refund
                (refund_id, deposit_id, from_account_id, to_account_id, amount, payload_hash, status,
                 attempt_count, requested_at, completed_at, payment_record_id)
            VALUES (?, ?, ?, ?, ?, ?, 'SUCCEEDED', 1, ?, ?, ?)
            """, facts.refundId(), facts.depositId(), facts.fundId(), account, facts.amount(), hash,
            requested, completed, facts.paymentId());
        return markBankReturned(facts.refundId(), completed);
    }

    private boolean markBankReturned(long refundId, LocalDateTime completed) {
        return jdbc.update("""
            UPDATE bank_settlement_db.settlement_refund SET status = 'BANK_RETURNED', updated_at = ?
            WHERE refund_id = ? AND status = 'APPROVED'
            """, completed, refundId) == 1;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 원래 실패 행을 성공으로 전환하고 실행 차수를 한 번 올립니다.
     */
    public boolean completeRetry(long refundId, LocalDateTime completed) {
        // 최초 접수 시각과 원래 금액, 계좌, 결제 ID는 그대로 보존한다.
        return jdbc.update("""
            UPDATE bank_core_db.core_refund
            SET status = 'SUCCEEDED', attempt_count = attempt_count + 1, failure_reason = NULL, completed_at = ?
            WHERE refund_id = ? AND status = 'FAILED' AND attempt_count < 4294967295
            """, completed, refundId) == 1 && markBankReturned(refundId, completed);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 실패 기록에 이미 반환 원장이 있는 경우를 찾아 중복 출금을 막습니다.
     */
    public boolean hasLedger(long refundId) {
        return !jdbc.queryForList("""
            SELECT entry_id FROM bank_core_db.core_ledger_entry WHERE refund_id = ? LIMIT 1 FOR UPDATE
            """, Long.class, refundId).isEmpty();
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 반환액과 변경 후의 계좌 잔액을 원장 한 행에 남깁니다.
     */
    public boolean insertLedger(long refund, long account, String side, BigDecimal amount, LocalDateTime at) {
        return jdbc.update("""
            INSERT INTO bank_core_db.core_ledger_entry (refund_id, account_id, entry_side, amount, balance_after, occurred_at)
            SELECT ?, account_id, ?, ?, balance, ? FROM bank_core_db.core_account WHERE account_id = ?
            """, refund, side, amount, at, account) == 1;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 반환을 실행하기 전에 기존 결과가 있는지 읽어 중복 반환을 막습니다.
     */
    public Optional<CoreRefundResponse> findResult(long refundId, boolean lock) {
        return jdbc.query(REFUND_COLUMNS + "WHERE refund_id = ?" + (lock ? " FOR UPDATE" : ""),
            this::mapRefund, refundId).stream().findFirst();
    }

    // 실행과 조회는 같은 DB 필드와 응답 변환 규칙을 사용한다.
    private static final String REFUND_COLUMNS = """
        SELECT refund_id, deposit_id, from_account_id, to_account_id, amount, payload_hash,
               status, attempt_count, failure_reason, requested_at, completed_at, payment_record_id
        FROM bank_core_db.core_refund
        """;

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 반환 결과와 현재 주체의 요청 기록이 함께 존재할 때만 읽습니다.
     */
    public Optional<CoreRefundResponse> findByInstruction(long refundId, String actorHash) {
        // 일반 SELECT로 저장된 결과만 확인한다. 여러 요청 키가 있어도 반환 결과는 한 건이다.
        return jdbc.query(REFUND_COLUMNS + """
            WHERE refund_id = ? AND EXISTS (
                SELECT 1 FROM bank_core_db.core_refund_request r
                WHERE r.actor_hash = ? AND r.refund_id = core_refund.refund_id
            )
            """, this::mapRefund, refundId, actorHash).stream().findFirst();
    }

    // 서비스에서 검증과 변환을 마친 검색 조건이다.
    public record RefundFilter(String status, LocalDateTime from, LocalDateTime to, Long depositId, String pgId) {}

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 같은 필터로 전체 건수와 현재 페이지의 반환 결과를 읽습니다.
     */
    public CoreRefundListResponse findPage(RefundFilter filter, int page, int size) {
        var where = new StringBuilder("WHERE 1 = 1");
        var parameters = new ArrayList<Object>();
        // 조건이 있는 경우에만 SQL을 추가한다. 입력값은 모두 ?에 별도로 전달한다.
        if (filter.status() != null) {
            where.append(" AND status = ?");
            parameters.add(filter.status());
        }
        if (filter.from() != null) {
            where.append(" AND requested_at >= ?");
            parameters.add(filter.from());
        }
        if (filter.to() != null) {
            where.append(" AND requested_at < ?");
            parameters.add(filter.to());
        }
        if (filter.depositId() != null) {
            where.append(" AND deposit_id = ?");
            parameters.add(filter.depositId());
        }
        if (filter.pgId() != null) {
            // PG 번호는 반환 기록에 복제하지 않고 연결된 합산 입금에서 읽는다.
            where.append("""
                 AND EXISTS (SELECT 1 FROM bank_core_db.core_deposit d
                             WHERE d.deposit_id = core_refund.deposit_id AND d.pg_id = ?)
                """);
            parameters.add(filter.pgId());
        }
        long total = jdbc.queryForObject("SELECT COUNT(*) FROM bank_core_db.core_refund " + where,
            Long.class, parameters.toArray());
        long offset = (long) page * size;
        if (offset >= total) {
            return new CoreRefundListResponse(List.of(), page, size, total);
        }
        // 요청 시각이 같은 반환도 반환 ID로 순서를 정해 페이지 경계가 흔들리지 않게 한다.
        parameters.add(size);
        parameters.add(offset);
        var items = jdbc.query(REFUND_COLUMNS + where + " ORDER BY requested_at DESC, refund_id DESC LIMIT ? OFFSET ?",
            this::mapRefund, parameters.toArray());
        return new CoreRefundListResponse(items, page, size, total);
    }

    // ID·원화 금액은 정밀도를 유지하도록 문자열로 전달한다.
    private CoreRefundResponse mapRefund(ResultSet row, int index) throws SQLException {
        return new CoreRefundResponse(
            row.getString("refund_id"), row.getString("deposit_id"), row.getString("from_account_id"),
            row.getString("to_account_id"), row.getBigDecimal("amount").toPlainString(), row.getString("payload_hash"),
            row.getString("status"), row.getLong("attempt_count"), row.getString("failure_reason"),
            utcText(row, "requested_at"), utcText(row, "completed_at"), row.getString("payment_record_id"));
    }

    // DB의 UTC 값은 응답에서 Z가 붙는 문자열이 된다.
    private String utcText(ResultSet row, String column) throws SQLException {
        LocalDateTime value = row.getObject(column, LocalDateTime.class);
        return value == null ? null : value.toInstant(ZoneOffset.UTC).toString();
    }
}
