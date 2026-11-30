/**
 * 담당자: 최종관
 * 날짜: 2026-11-29
 * 기능: 하나의 은행 DB에서 입금과 결제별 귀속 금액을 같은 조회 시점에 읽습니다.
 */
package com.woori.wooriduri.corebank.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import com.woori.wooriduri.corebank.dto.CoreDepositAllocationResponse;

@Repository
public class CoreDepositAllocationRepository {
    private final JdbcTemplate bankJdbc;

    // 입금·결제 귀속·지급 지시는 모두 같은 은행 MySQL 안의 스키마에 있다.
    public CoreDepositAllocationRepository(@Qualifier("bankJdbcTemplate") JdbcTemplate bankJdbc) {
        this.bankJdbc = bankJdbc;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 입금 존재 여부와 각 결제의 배정·예약·지급·반환 금액을 한 SQL로 읽습니다.
     */
    public Optional<CoreDepositAllocationResponse> findByDepositId(long depositId) {
        return readAllocations(depositId, null, false);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 지급 검사에 필요한 한 결제의 귀속 내역만 읽습니다.
     */
    public Optional<CoreDepositAllocationResponse.Item> findPayment(long depositId, long paymentRecordId) {
        return readAllocations(depositId, paymentRecordId, false)
            .flatMap(result -> result.items().stream().findFirst());
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 예약 중인 트랜잭션에서 결제의 최신 예약·지급·반환 금액을 읽습니다.
     */
    public Optional<CoreDepositAllocationResponse.Item> findLockedPayment(long depositId, long paymentRecordId) {
        return readAllocations(depositId, paymentRecordId, true)
            .flatMap(result -> result.items().stream().findFirst());
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 입금 전체와 개별 결제 조회가 같은 자금 계산을 사용하도록 합니다.
     */
    private Optional<CoreDepositAllocationResponse> readAllocations(long depositId, Long paymentRecordId, boolean lock) {
        // 결제 ID가 있으면 그 행만, null이면 입금에 연결된 모든 결제를 읽는다.
        // LEFT JOIN으로 입금은 있지만 아직 결제가 연결되지 않은 경우도 구별한다.
        // 상태와 금액을 한 SQL에서 읽으므로 여러 조회 사이에 상태가 바뀌어 섞이는 일을 피한다.
        // FOR UPDATE는 현재 값으로 읽는다. 하위 조회도 각각 잠가 예전 예약액을 읽지 않게 한다.
        String readMode = lock ? "FOR UPDATE" : "";
        return bankJdbc.query("""
            SELECT d.deposit_id, UTC_TIMESTAMP(3) AS data_as_of,
                   p.payment_record_id, p.payment_id, p.order_id, p.platform_id,
                   p.allocated_amount,
                   COALESCE((
                       SELECT SUM(i.reserved_amount)
                       FROM bank_settlement_db.trade_reconciliations tr
                       JOIN bank_settlement_db.seller_settlement_items s
                           ON s.trade_reconciliation_id = tr.trade_reconciliation_id
                       JOIN bank_settlement_db.settlement_payout_instruction i
                           ON i.seller_settlement_item_id = s.seller_settlement_item_id
                       LEFT JOIN bank_core_db.core_transfer t ON t.payout_id = i.payout_id
                       WHERE tr.pg_payment_id = p.payment_record_id AND i.deposit_id = d.deposit_id
                           AND i.status = 'RESERVED' AND (t.status IS NULL OR t.status <> 'SUCCEEDED')
                       %s
                   ), 0) AS reserved_amount,
                   COALESCE((
                       SELECT SUM(t.amount)
                       FROM bank_settlement_db.trade_reconciliations tr
                       JOIN bank_settlement_db.seller_settlement_items s
                           ON s.trade_reconciliation_id = tr.trade_reconciliation_id
                       JOIN bank_settlement_db.settlement_payout_instruction i
                           ON i.seller_settlement_item_id = s.seller_settlement_item_id
                       JOIN bank_core_db.core_transfer t ON t.payout_id = i.payout_id
                       WHERE tr.pg_payment_id = p.payment_record_id AND i.deposit_id = d.deposit_id
                           AND t.deposit_id = d.deposit_id AND t.status = 'SUCCEEDED'
                       %s
                   ), 0) AS paid_amount,
                   COALESCE(r.amount, 0) AS returned_amount
            FROM bank_core_db.core_deposit d
            LEFT JOIN bank_interface_db.interface_pg_payment p ON p.deposit_id = d.deposit_id
                AND (? IS NULL OR p.payment_record_id = ?)
            LEFT JOIN bank_core_db.core_refund r
                ON r.payment_record_id = p.payment_record_id AND r.deposit_id = d.deposit_id
                AND r.status = 'SUCCEEDED'
            WHERE d.deposit_id = ?
            ORDER BY p.payment_record_id
            %s
            """.formatted(readMode, readMode, readMode), rows -> {
                if (!rows.next()) {
                    return Optional.empty();
                }
                var dataAsOf = rows.getObject("data_as_of", LocalDateTime.class).toInstant(ZoneOffset.UTC).toString();
                var items = new ArrayList<CoreDepositAllocationResponse.Item>();
                do {
                    // 연결된 결제가 없으면 입금 정보만 있고 결제 ID는 NULL이다.
                    if (rows.getString("payment_record_id") != null) {
                        items.add(mapPayment(rows));
                    }
                } while (rows.next());
                return Optional.of(new CoreDepositAllocationResponse(Long.toString(depositId), items, dataAsOf));
            }, paymentRecordId, paymentRecordId, depositId);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 배정 금액에서 사용한 금액을 빼고 명세에 맞춰 문자열로 반환합니다.
     */
    private CoreDepositAllocationResponse.Item mapPayment(ResultSet row) throws SQLException {
        // 입점사 몫과 플랫폼 몫은 같은 결제에 속할 수 있다. SQL에서 각 금액을 먼저 합쳤다.
        var allocated = row.getBigDecimal("allocated_amount");
        var reserved = row.getBigDecimal("reserved_amount");
        var paid = row.getBigDecimal("paid_amount");
        var returned = row.getBigDecimal("returned_amount");
        var available = allocated.subtract(reserved).subtract(paid).subtract(returned);
        if (available.signum() < 0) {
            // 잘못 연결된 데이터는 0원으로 숨기지 않고 기존 조회 오류 처리기로 넘긴다.
            throw new DataIntegrityViolationException("결제에 배정된 금액을 사용액이 초과했습니다.");
        }
        return new CoreDepositAllocationResponse.Item(
            row.getString("payment_record_id"), row.getString("payment_id"),
            row.getString("order_id"), row.getString("platform_id"), allocated.toPlainString(),
            reserved.toPlainString(), paid.toPlainString(), returned.toPlainString(), available.toPlainString());
    }
}
