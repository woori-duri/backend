/**
 * 담당자: 최종관
 * 날짜: 2026-11-26
 * 기능: 은행 DB의 입금·계좌·원장 및 요청 키를 같은 연결로 처리합니다.
 */
package com.woori.wooriduri.corebank.repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import com.woori.wooriduri.corebank.dto.CoreDepositResponse;

@Repository
public class CoreDepositRepository {
    private final JdbcTemplate jdbc;

    // 기존 은행 연결을 주입받는다. 전용 트랜잭션도 이 연결을 써야 원자적 반영이 가능하다.
    public CoreDepositRepository(@Qualifier("bankJdbcTemplate") JdbcTemplate jdbc) { this.jdbc = jdbc; }

    // 불변 record로 잠근 계좌의 현재 상태를 서비스에 전달한다. API 응답으로 공개하지 않는다.
    public record LockedAccount(long id, String ownerType, String status, BigDecimal balance) {}
    public record RequestRecord(String payloadHash, Long depositId) {}

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-26
     * 기능: 동일 요청 키의 동시 처리를 DB의 고유 키와 행 잠금으로 직렬화합니다.
     */
    public RequestRecord lockRequest(String actorHash, String keyHash, String payloadHash, LocalDateTime now) {
        // 최초면 행을 추가한다. 이미 있으면 값을 바꾸지 않고 기존 행 잠금이 풀릴 때까지 기다린다.
        // 서로 다른 서버에서도 DB의 PK가 동시 요청을 한 줄로 세운다. 메모리 캐시만 사용하지 않는다.
        jdbc.update("""
            INSERT INTO bank_core_db.core_deposit_request
                (actor_hash, key_hash, payload_hash, created_at) VALUES (?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE key_hash = key_hash
            """, actorHash, keyHash, payloadHash, now);
        return jdbc.queryForObject("""
            SELECT payload_hash, deposit_id FROM bank_core_db.core_deposit_request
            WHERE actor_hash = ? AND key_hash = ? FOR UPDATE
            """, (rs, n) -> new RequestRecord(rs.getString("payload_hash"), rs.getObject("deposit_id", Long.class)),
            actorHash, keyHash);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-26
     * 기능: 계좌 한 행을 잠그고 최신 잔액과 용도를 읽습니다.
     */
    public Optional<LockedAccount> lockAccount(long id) {
        // FOR UPDATE: 트랜잭션이 끝날 때까지 다른 입출금이 같은 계좌 행을 변경하지 못하게 한다.
        return jdbc.query("""
            SELECT account_id, owner_type, status, balance FROM bank_core_db.core_account
            WHERE account_id = ? FOR UPDATE
            """, (rs, n) -> new LockedAccount(rs.getLong("account_id"), rs.getString("owner_type"),
                rs.getString("status"), rs.getBigDecimal("balance")), id).stream().findFirst();
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-26
     * 기능: 은행 거래번호로 최신 입금 결과를 확인하여 중복 반영을 막습니다.
     */
    public Optional<CoreDepositResponse> findByReference(String reference) {
        // 잠금 읽기는 MySQL REPEATABLE READ에서도 이전 스냅샷이 아닌 최신 확정 행을 확인한다.
        return jdbc.query("SELECT * FROM bank_core_db.core_deposit WHERE bank_transaction_ref = ? FOR UPDATE",
            (rs, n) -> new CoreDepositResponse(
                Long.toString(rs.getLong("deposit_id")), rs.getString("external_deposit_id"),
                rs.getString("pg_id"), Long.toString(rs.getLong("account_id")),
                Long.toString(rs.getLong("counter_account_id")), rs.getBigDecimal("amount").toPlainString(),
                rs.getString("payload_hash"), rs.getString("deposit_status"),
                rs.getBigDecimal("reserved_amount").toPlainString(), rs.getBigDecimal("paid_amount").toPlainString(),
                rs.getBigDecimal("returned_amount").toPlainString(),
                rs.getObject("deposited_at", LocalDateTime.class) == null ? null :
                    rs.getObject("deposited_at", LocalDateTime.class).toInstant(ZoneOffset.UTC).toString(),
                rs.getString("bank_transaction_ref"), rs.getString("manifest_message_id"),
                rs.getString("reconciliation_status")), reference).stream().findFirst();
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-26
     * 기능: 실제 확인된 합산 입금 한 건을 성공·미대사 상태로 저장합니다.
     */
    public long insertDeposit(String reference, String batch, String pg, long account, long counter,
                              BigDecimal amount, String hash, LocalDateTime now) {
        jdbc.update("""
            INSERT INTO bank_core_db.core_deposit
                (bank_transaction_ref, external_deposit_id, pg_id, account_id, counter_account_id,
                 amount, payload_hash, deposit_status, reserved_amount, paid_amount, returned_amount,
                 deposited_at, manifest_message_id, reconciliation_status)
            VALUES (?, ?, ?, ?, ?, ?, ?, 'SUCCEEDED', 0, 0, 0, ?, NULL, 'PENDING')
            """, reference, batch, pg, account, counter, amount, hash, now);
        // 같은 트랜잭션 연결에서 이번 INSERT의 ID만 가져온다. 다른 요청과 혼동할 수 있는 MAX(id)는 쓰지 않는다.
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-26
     * 기능: 잠근 계좌의 계산된 잔액과 변경 시각을 저장합니다.
     */
    public void updateBalance(long account, BigDecimal balance, LocalDateTime now) {
        int changed = jdbc.update("UPDATE bank_core_db.core_account SET balance = ?, updated_at = ? WHERE account_id = ?",
            balance, now, account);
        if (changed != 1) throw new IllegalStateException("잠근 계좌 갱신에 실패했습니다.");
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-26
     * 기능: 입금으로 변한 각 계좌의 금액·방향·처리 후 잔액을 원장에 기록합니다.
     */
    public void insertLedger(long deposit, long account, String side, BigDecimal amount,
                             BigDecimal balanceAfter, LocalDateTime now) {
        // 프로젝트의 모의 원장 규칙: DEBIT은 감소, CREDIT은 증가다. 실제 은행 전체 회계 모델과는 구별한다.
        jdbc.update("""
            INSERT INTO bank_core_db.core_ledger_entry
                (deposit_id, account_id, entry_side, amount, balance_after, occurred_at)
            VALUES (?, ?, ?, ?, ?, ?)
            """, deposit, account, side, amount, balanceAfter, now);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-26
     * 기능: 처리한 요청 키와 입금 ID를 연결하여 재요청 때 기존 결과를 찾도록 합니다.
     */
    public void completeRequest(String actor, String key, long deposit) {
        jdbc.update("UPDATE bank_core_db.core_deposit_request SET deposit_id = ? WHERE actor_hash = ? AND key_hash = ?",
            deposit, actor, key);
    }
}
