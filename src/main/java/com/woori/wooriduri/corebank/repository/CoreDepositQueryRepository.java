/**
 * 담당자: 최종관
 * 날짜: 2026-11-29
 * 기능: 은행 DB에서 입금 ID에 해당하는 합산 입금 정보를 변경 없이 조회합니다.
 */
package com.woori.wooriduri.corebank.repository;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import com.woori.wooriduri.corebank.dto.CoreDepositResponse;

@Repository // Spring에 DB 조회 담당 객체로 등록한다.
public class CoreDepositQueryRepository {
    private final JdbcTemplate jdbc;

    // 여러 DB 중 은행 연결을 명시적으로 선택한다. PG·플랫폼 DB를 조회하지 않는다.
    public CoreDepositQueryRepository(@Qualifier("bankJdbcTemplate") JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 입금 한 건을 명세의 응답으로 변환하며 없으면 빈 Optional을 반환합니다.
     */
    public Optional<CoreDepositResponse> findById(long id) {
        // ?에 ID를 별도로 전달하므로 입력값을 SQL 문장으로 실행하지 않는다.
        // 일반 SELECT 한 번으로 15개 필드를 함께 읽는다. UPDATE나 FOR UPDATE는 필요 없다.
        return jdbc.query("""
            SELECT deposit_id, external_deposit_id, pg_id, account_id, counter_account_id,
                   amount, payload_hash, deposit_status, reserved_amount, paid_amount,
                   returned_amount, deposited_at, bank_transaction_ref, manifest_message_id,
                   reconciliation_status
            FROM bank_core_db.core_deposit WHERE deposit_id = ?
            """, this::mapDeposit, id).stream().findFirst();
    }

    // 두 조회 경로가 같은 필드와 같은 UTC 시각을 응답하도록 변환을 공유한다.
    private CoreDepositResponse mapDeposit(java.sql.ResultSet rs, int rowNumber) throws java.sql.SQLException {
                // DB에 UTC로 저장한 시각을 Z로 끝나는 UTC ISO 문자열로 변환한다.
                // 아직 시각이 없는 입금은 명세대로 null을 유지한다.
                LocalDateTime depositedAt = rs.getObject("deposited_at", LocalDateTime.class);
                return new CoreDepositResponse(
                    Long.toString(rs.getLong("deposit_id")), rs.getString("external_deposit_id"),
                    rs.getString("pg_id"), Long.toString(rs.getLong("account_id")),
                    Long.toString(rs.getLong("counter_account_id")),
                    rs.getBigDecimal("amount").toPlainString(), rs.getString("payload_hash"),
                    rs.getString("deposit_status"), rs.getBigDecimal("reserved_amount").toPlainString(),
                    rs.getBigDecimal("paid_amount").toPlainString(),
                    rs.getBigDecimal("returned_amount").toPlainString(),
                    depositedAt == null ? null : depositedAt.toInstant(ZoneOffset.UTC).toString(),
                    rs.getString("bank_transaction_ref"), rs.getString("manifest_message_id"),
                    rs.getString("reconciliation_status"));

    }
    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 은행 거래번호와 인증 주체의 요청 기록이 일치하는 입금을 조회합니다.
     */
    public Optional<CoreDepositResponse> findByReference(String reference, String actorHash) {
        // EXISTS는 이 사용자의 요청 기록이 입금에 연결돼 있는지 확인한다.
        // 같은 입금을 여러 번 요청했더라도 결과는 한 건이다.
        return jdbc.query("""
            SELECT d.* FROM bank_core_db.core_deposit d
            WHERE d.bank_transaction_ref = ? AND EXISTS (
                SELECT 1 FROM bank_core_db.core_deposit_request r
                WHERE r.deposit_id = d.deposit_id AND r.actor_hash = ?
            )
            """, this::mapDeposit, reference, actorHash).stream().findFirst();
    }
}
