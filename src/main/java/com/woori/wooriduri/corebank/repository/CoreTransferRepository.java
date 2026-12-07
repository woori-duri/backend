/**
 * 담당자: 최종관
 * 날짜: 2026-12-07
 * 기능: 지급 요청 키·계좌·입금 사용액·건별 이체 결과·원장과 같은 계좌로 가는 지급의 묶음 송금 기록을 은행 DB에서 처리합니다.
 */
package com.woori.wooriduri.corebank.repository;

import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;
import com.woori.wooriduri.corebank.dto.CoreTransferListResponse;
import com.woori.wooriduri.corebank.dto.CoreTransferResponse;
import com.woori.wooriduri.corebank.service.CorePayoutValidationService.ValidatedPayout;

@Repository
public class CoreTransferRepository {
    private final JdbcTemplate jdbc;

    public CoreTransferRepository(@Qualifier("bankJdbcTemplate") JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // 예전 지급 실행의 요청 기록에는 재시도 해시가 없다.
    public record TransferRequestRecord(long payoutId, String retryPayloadHash) {}

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 동일 주체의 요청 키를 잠그고 기존 지급 지시와 재시도 본문 해시를 읽습니다.
     */
    public TransferRequestRecord lockRequest(String actorHash, String keyHash, long payoutId,
                                             String retryPayloadHash, LocalDateTime requestedAt) {
        // 같은 키를 다시 사용해도 최초로 저장한 지급 지시와 해시를 덮어쓰지 않는다.
        jdbc.update("""
            INSERT INTO bank_core_db.core_transfer_request (actor_hash, key_hash, payout_id, retry_payload_hash, created_at)
            VALUES (?, ?, ?, ?, ?) ON DUPLICATE KEY UPDATE payout_id = payout_id
            """, actorHash, keyHash, payoutId, retryPayloadHash, requestedAt);
        return jdbc.queryForObject("""
            SELECT payout_id, retry_payload_hash FROM bank_core_db.core_transfer_request
            WHERE actor_hash = ? AND key_hash = ? FOR UPDATE
            """, (row, index) -> new TransferRequestRecord(row.getLong("payout_id"), row.getString("retry_payload_hash")),
            actorHash, keyHash);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 이미 실행된 지급의 확정 정보를 읽어 재호출에 활용합니다.
     */
    public Optional<CoreTransferResponse> findLockedTransfer(long payoutId) {
        return jdbc.query(TRANSFER_COLUMNS + "WHERE payout_id = ? FOR UPDATE", this::mapTransfer, payoutId)
            .stream().findFirst();
    }

    // 지급 응답과 조회 응답은 같은 컬럼과 변환 규칙을 사용한다.
    private static final String TRANSFER_COLUMNS = """
        SELECT payout_id, deposit_id, from_account_id, to_account_id, amount, payload_hash,
               status, attempt_count, failure_reason, requested_at, completed_at
        FROM bank_core_db.core_transfer
        """;

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 이체 결과와 인증 주체의 요청 기록이 함께 존재할 때만 결과를 반환합니다.
     */
    public Optional<CoreTransferResponse> findByInstruction(long payoutId, String actorHash) {
        // EXISTS는 같은 지급에 요청 키가 여럿 있어도 이체를 한 행만 반환한다.
        // 읽기 전용 SELECT라서 계좌·원장·지급 상태나 요청 키를 변경하지 않는다.
        return jdbc.query(TRANSFER_COLUMNS + """
            WHERE payout_id = ? AND EXISTS (
                SELECT 1 FROM bank_core_db.core_transfer_request r
                WHERE r.actor_hash = ? AND r.payout_id = core_transfer.payout_id
            )
            """, this::mapTransfer, payoutId, actorHash).stream().findFirst();
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 운영자에게 지급 지시 ID에 해당하는 이체 한 건을 읽어줍니다.
     */
    public Optional<CoreTransferResponse> findDetail(long payoutId) {
        // 운영자 조회는 계좌나 요청 기록을 잠그지 않는 일반 SELECT를 사용한다.
        return jdbc.query(TRANSFER_COLUMNS + "WHERE payout_id = ?", this::mapTransfer, payoutId)
            .stream().findFirst();
    }

    // 서비스에서 검증과 변환을 마친 검색 조건이다.
    public record TransferFilter(String status, LocalDateTime from, LocalDateTime to, Long depositId, String pgId) {}

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 같은 필터로 전체 건수와 현재 페이지의 지급 이체를 읽습니다.
     */
    public CoreTransferListResponse findPage(TransferFilter filter, int page, int size) {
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
            // PG 번호는 이체에 복제하지 않고 연결된 합산 입금에서 읽는다.
            where.append("""
                 AND EXISTS (SELECT 1 FROM bank_core_db.core_deposit d
                             WHERE d.deposit_id = core_transfer.deposit_id AND d.pg_id = ?)
                """);
            parameters.add(filter.pgId());
        }
        long total = jdbc.queryForObject("SELECT COUNT(*) FROM bank_core_db.core_transfer " + where,
            Long.class, parameters.toArray());
        long offset = (long) page * size;
        if (offset >= total) {
            return new CoreTransferListResponse(java.util.List.of(), page, size, total);
        }
        // 요청 시각이 같은 이체도 지급 ID로 순서를 정해 페이지 경계가 흔들리지 않게 한다.
        parameters.add(size);
        parameters.add(offset);
        var items = jdbc.query(TRANSFER_COLUMNS + where + " ORDER BY requested_at DESC, payout_id DESC LIMIT ? OFFSET ?",
            this::mapTransfer, parameters.toArray());
        return new CoreTransferListResponse(items, page, size, total);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 지급 실행과 조회 결과를 같은 JSON 응답 객체로 변환합니다.
     */
    private CoreTransferResponse mapTransfer(ResultSet row, int index) throws SQLException {
        return new CoreTransferResponse(
            row.getString("payout_id"), row.getString("deposit_id"), row.getString("from_account_id"),
            row.getString("to_account_id"), row.getBigDecimal("amount").toPlainString(),
            row.getString("payload_hash"), row.getString("status"), row.getLong("attempt_count"),
            row.getString("failure_reason"), utcText(row, "requested_at"), utcText(row, "completed_at"));
    }

    // DATETIME에 저장한 UTC 시각을 API의 Z가 붙은 문자열로 변환한다.
    private String utcText(ResultSet row, String column) throws SQLException {
        LocalDateTime value = row.getObject(column, LocalDateTime.class);
        return value == null ? null : value.toInstant(ZoneOffset.UTC).toString();
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 출금 계좌에서 이미 예약한 돈을 차감하고 같은 금액의 보류를 해제합니다.
     */
    public boolean debitHeldFunds(long accountId, BigDecimal amount, LocalDateTime at) {
        return jdbc.update("""
            UPDATE bank_core_db.core_account
            SET balance = balance - ?, held_balance = held_balance - ?, updated_at = ?
            WHERE account_id = ? AND status = 'ACTIVE' AND owner_type = 'FUND'
                AND held_balance >= ? AND balance >= ?
            """, amount, amount, at, accountId, amount, amount) == 1;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 수취 계좌에 지급금을 더하고 19자리 금액 범위를 지킵니다.
     */
    public boolean creditRecipient(long accountId, BigDecimal amount, LocalDateTime at) {
        return jdbc.update("""
            UPDATE bank_core_db.core_account SET balance = balance + ?, updated_at = ?
            WHERE account_id = ? AND status = 'ACTIVE' AND balance <= 9999999999999999999 - ?
            """, amount, at, accountId, amount) == 1;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 합산 입금의 예약액을 지급 완료액으로 전환합니다.
     */
    public boolean consumeDepositReservation(long depositId, BigDecimal amount) {
        return jdbc.update("""
            UPDATE bank_core_db.core_deposit SET reserved_amount = reserved_amount - ?, paid_amount = paid_amount + ?
            WHERE deposit_id = ? AND deposit_status = 'SUCCEEDED' AND reconciliation_status = 'MATCHED'
                AND reserved_amount >= ?
            """, amount, amount, depositId, amount) == 1;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 한 수취인에 대한 지급 지시를 완료 상태로 바꿉니다.
     */
    public boolean markPaid(long payoutId, BigDecimal amount) {
        return jdbc.update("""
            UPDATE bank_settlement_db.settlement_payout_instruction SET status = 'PAID', reserved_amount = 0
            WHERE payout_id = ? AND status = 'RESERVED' AND amount = ? AND reserved_amount = ?
            """, payoutId, amount, amount) == 1;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 원장의 부모 행이 되는 성공 이체 기록을 같은 트랜잭션에 저장합니다.
     */
    public void insertCompleted(ValidatedPayout payout, String hash, LocalDateTime requestedAt, LocalDateTime completedAt) {
        // 원장까지 저장한 뒤에야 커밋되므로 외부에서는 성공 기록만 먼저 보이는 일이 없다.
        jdbc.update("""
            INSERT INTO bank_core_db.core_transfer
                (payout_id, deposit_id, from_account_id, to_account_id, amount, payload_hash, status,
                 attempt_count, requested_at, completed_at)
            VALUES (?, ?, ?, ?, ?, ?, 'SUCCEEDED', 1, ?, ?)
            """, payout.payoutId(), payout.depositId(), payout.fromAccountId(), payout.toAccountId(),
            payout.amount(), hash, requestedAt, completedAt);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 성공한 재시도를 원래 이체 행에 반영하고 실행 차수를 한 번 올립니다.
     */
    public boolean completeRetry(long payoutId, LocalDateTime completedAt) {
        // 최초 접수 시각, 승인 금액, 계좌와 원래 해시는 유지한다.
        return jdbc.update("""
            UPDATE bank_core_db.core_transfer
            SET status = 'SUCCEEDED', failure_reason = NULL, completed_at = ?, attempt_count = attempt_count + 1
            WHERE payout_id = ? AND status = 'FAILED' AND attempt_count < 4294967295
            """, completedAt, payoutId) == 1;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 실패 건에 기존 지급 원장이 있다면 중복 출금을 막도록 알려줍니다.
     */
    public boolean hasLedger(long payoutId) {
        // 상위 트랜잭션은 이 원장의 부모인 이체 행을 이미 잠근 상태다.
        return !jdbc.queryForList("""
            SELECT entry_id FROM bank_core_db.core_ledger_entry
            WHERE transfer_payout_id = ? LIMIT 1 FOR UPDATE
            """, Long.class, payoutId).isEmpty();
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 해당 계좌의 실제 변경 후 잔액을 지급 원장에 남깁니다.
     */
    public boolean insertLedger(long payoutId, long accountId, String side, BigDecimal amount, LocalDateTime at) {
        return jdbc.update("""
            INSERT INTO bank_core_db.core_ledger_entry
                (transfer_payout_id, account_id, entry_side, amount, balance_after, occurred_at)
            SELECT ?, account_id, ?, ?, balance, ? FROM bank_core_db.core_account WHERE account_id = ?
            """, payoutId, side, amount, at, accountId) == 1;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-07
     * 기능: 묶음 송금 전에 계좌를 잠그고 현재 잔액을 읽어 건별 원장의 잔액을 이어서 계산할 수 있게 합니다.
     */
    public BigDecimal lockBalance(long accountId) {
        return jdbc.queryForObject("SELECT balance FROM bank_core_db.core_account WHERE account_id = ? FOR UPDATE",
            BigDecimal.class, accountId);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-07
     * 기능: 같은 출금 계좌에서 같은 수취 계좌로 한 번에 보낸 송금 1건을 저장하고 묶음 번호를 돌려줍니다.
     */
    public long insertBatch(long fromAccountId, long toAccountId, int count, BigDecimal amount,
                            LocalDateTime requestedAt, LocalDateTime completedAt) {
        var key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement statement = connection.prepareStatement("""
                INSERT INTO bank_core_db.core_transfer_batch
                    (from_account_id, to_account_id, item_count, amount, requested_at, completed_at)
                VALUES (?, ?, ?, ?, ?, ?)
                """, Statement.RETURN_GENERATED_KEYS);
            statement.setLong(1, fromAccountId);
            statement.setLong(2, toAccountId);
            statement.setInt(3, count);
            statement.setBigDecimal(4, amount);
            statement.setObject(5, requestedAt);
            statement.setObject(6, completedAt);
            return statement;
        }, key);
        return key.getKey().longValue();
    }

    /** 묶음 송금에 들어간 지급 지시 한 건을 연결합니다. 한 지급 지시는 한 묶음에만 들어갑니다. */
    public void insertBatchItem(long batchId, long payoutId) {
        jdbc.update("INSERT INTO bank_core_db.core_transfer_batch_item (batch_id, payout_id) VALUES (?, ?)",
            batchId, payoutId);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-07
     * 기능: 묶음 송금 안의 지급 지시 한 건을 원장에 남기고, 묶음 안에서 이어 계산한 그 시점의 잔액을 기록합니다.
     */
    public void insertLedgerWithBalance(long payoutId, long accountId, String side, BigDecimal amount,
                                        BigDecimal balanceAfter, LocalDateTime at) {
        jdbc.update("""
            INSERT INTO bank_core_db.core_ledger_entry
                (transfer_payout_id, account_id, entry_side, amount, balance_after, occurred_at)
            VALUES (?, ?, ?, ?, ?, ?)
            """, payoutId, accountId, side, amount, balanceAfter, at);
    }
}
