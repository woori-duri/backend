/**
 * 담당자: 최종관
 * 날짜: 2026-12-07
 * 기능: 정산 운영 실시간 처리 로그에 쓸 처리 항목별 누적 건수와 금액을 PG DB와 은행 DB에서 읽기 전용으로 집계합니다.
 */
package com.woori.wooriduri.analytics.repository;

import java.math.BigDecimal;
import java.util.List;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class OperationActivityRepository {
    /** type은 집계 구분 값, name은 플랫폼 이름처럼 나눠 보여 줄 대상(없으면 null)입니다. */
    public record Row(String type, String name, long count, BigDecimal amount) {}

    private final JdbcTemplate bank;
    private final JdbcTemplate pg;

    public OperationActivityRepository(@Qualifier("bankJdbcTemplate") JdbcTemplate bank,
                                       @Qualifier("pgJdbcTemplate") JdbcTemplate pg) {
        this.bank = bank;
        this.pg = pg;
    }

    /** PG가 은행에 보낼 전문(정산명세·송금 완료·미송금 환불 등)을 종류별로 셉니다. */
    public List<Row> pgOutbox() {
        return pg.query("SELECT message_type, COUNT(*) FROM pg_db.pg_outbox GROUP BY message_type",
                (rs, n) -> new Row(rs.getString(1), null, rs.getLong(2), null));
    }

    /** PG 재원 계좌의 입출금(결제 대금 입금, 은행 송금)을 종류별 건수·금액으로 셉니다. */
    public List<Row> pgFund() {
        return pg.query("""
            SELECT transaction_type, COUNT(*), COALESCE(SUM(amount), 0)
            FROM pg_db.pg_fund_transaction GROUP BY transaction_type""",
                (rs, n) -> new Row(rs.getString(1), null, rs.getLong(2), rs.getBigDecimal(3)));
    }

    /** 대외계가 받거나 보낸 전문을 방향·종류별로 셉니다. */
    public List<Row> interfaceMessages() {
        return bank.query("""
            SELECT CONCAT(direction, ':', message_type), COUNT(*)
            FROM bank_interface_db.interface_message GROUP BY direction, message_type""",
                (rs, n) -> new Row(rs.getString(1), null, rs.getLong(2), null));
    }

    /** 계정계 재원 계좌 입금을 플랫폼(재원 계좌 예금주)별 건수·금액으로 셉니다. */
    public List<Row> deposits() {
        return bank.query("""
            SELECT 'DEPOSIT', a.holder_name, COUNT(*), COALESCE(SUM(d.amount), 0)
            FROM bank_core_db.core_deposit d JOIN bank_core_db.core_account a ON a.account_id = d.account_id
            GROUP BY a.holder_name""",
                (rs, n) -> new Row(rs.getString(1), rs.getString(2), rs.getLong(3), rs.getBigDecimal(4)));
    }

    /** 재원 대사가 끝난 입금을 대사 결과별 건수·금액으로 셉니다. */
    public List<Row> depositReconciliations() {
        return bank.query("""
            SELECT reconciliation_status, COUNT(*), COALESCE(SUM(amount), 0)
            FROM bank_core_db.core_deposit WHERE reconciliation_status <> 'PENDING'
            GROUP BY reconciliation_status""",
                (rs, n) -> new Row(rs.getString(1), null, rs.getLong(2), rs.getBigDecimal(3)));
    }

    /** 정산계 처리 이력(대사·자격 판정·계산·지급일·승인·점검·지급 지시)을 종류별로 셉니다. */
    public List<Row> settlementEvents() {
        return bank.query("""
            SELECT event_type, COUNT(*) FROM bank_settlement_db.settlement_event
            WHERE event_type <> 'PAYOUT_SUCCEEDED' GROUP BY event_type""",
                (rs, n) -> new Row(rs.getString(1), null, rs.getLong(2), null));
    }

    /** 성공한 계정계 송금을 받는 계좌 종류(입점사·플랫폼)별 건수·금액으로 셉니다. */
    public List<Row> transfers() {
        return bank.query("""
            SELECT a.owner_type, NULL, COUNT(*), COALESCE(SUM(t.amount), 0)
            FROM bank_core_db.core_transfer t JOIN bank_core_db.core_account a ON a.account_id = t.to_account_id
            WHERE t.status = 'SUCCEEDED' GROUP BY a.owner_type""",
                (rs, n) -> new Row(rs.getString(1), null, rs.getLong(3), rs.getBigDecimal(4)));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-07
     * 기능: 같은 계좌로 한 번에 보낸 묶음 송금의 건수·금액을 받는 계좌 종류(입점사·플랫폼)별로 셉니다.
     */
    public List<Row> transferBatches() {
        return bank.query("""
            SELECT a.owner_type, NULL, COUNT(*), COALESCE(SUM(b.amount), 0)
            FROM bank_core_db.core_transfer_batch b JOIN bank_core_db.core_account a ON a.account_id = b.to_account_id
            GROUP BY a.owner_type""",
                (rs, n) -> new Row(rs.getString(1), null, rs.getLong(3), rs.getBigDecimal(4)));
    }

    /** 실패한 계정계 송금 건수·금액을 셉니다. */
    public List<Row> failedTransfers() {
        return bank.query("""
            SELECT 'FAILED', COUNT(*), COALESCE(SUM(amount), 0)
            FROM bank_core_db.core_transfer WHERE status = 'FAILED'""",
                (rs, n) -> new Row(rs.getString(1), null, rs.getLong(2), rs.getBigDecimal(3)));
    }

    /** 은행 재원에서 PG로 돌려준 반환(성공)의 건수·금액을 셉니다. */
    public List<Row> bankReturns() {
        return bank.query("""
            SELECT 'RETURNED', COUNT(*), COALESCE(SUM(amount), 0)
            FROM bank_core_db.core_refund WHERE status = 'SUCCEEDED'""",
                (rs, n) -> new Row(rs.getString(1), null, rs.getLong(2), rs.getBigDecimal(3)));
    }

    /** 환불 요청을 처리 상태별 건수·금액으로 셉니다. */
    public List<Row> refunds() {
        return bank.query("""
            SELECT status, COUNT(*), COALESCE(SUM(amount), 0)
            FROM bank_settlement_db.settlement_refund GROUP BY status""",
                (rs, n) -> new Row(rs.getString(1), null, rs.getLong(2), rs.getBigDecimal(3)));
    }
}
