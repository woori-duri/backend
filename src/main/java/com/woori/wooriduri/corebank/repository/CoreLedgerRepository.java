/**
 * 담당자: 최종관
 * 날짜: 2026-11-30
 * 기능: 은행 DB의 원장과 검색 건수를 읽습니다.
 */
package com.woori.wooriduri.corebank.repository;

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
import com.woori.wooriduri.corebank.dto.CoreLedgerEntryResponse;
import com.woori.wooriduri.corebank.dto.CoreLedgerListResponse;

@Repository
public class CoreLedgerRepository {
    // 목록과 상세에서 같은 컬럼을 읽어 두 응답의 필드를 일치시킨다.
    private static final String SELECT_ENTRY = """
        SELECT entry_id, deposit_id, transfer_payout_id, refund_id, account_id,
               entry_side, amount, balance_after, occurred_at
        """;

    private final JdbcTemplate jdbc;

    public CoreLedgerRepository(@Qualifier("bankJdbcTemplate") JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean accountExists(long accountId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS (SELECT 1 FROM bank_core_db.core_account WHERE account_id = ?)", Boolean.class, accountId));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 지정된 조건으로 원장을 골라 조건에 맞는 전체 건수와 현재 페이지를 읽습니다.
     */
    public CoreLedgerListResponse findEntries(Long accountId, Long depositId, Long payoutId, Long refundId,
                                              int page, int size, LocalDateTime from, LocalDateTime to, String side) {
        var where = new StringBuilder(" FROM bank_core_db.core_ledger_entry WHERE 1 = 1");
        var args = new ArrayList<Object>();
        // API의 payout_id는 원장 테이블의 transfer_payout_id에 해당한다.
        addIdFilter(where, args, "account_id", accountId);
        addIdFilter(where, args, "deposit_id", depositId);
        addIdFilter(where, args, "transfer_payout_id", payoutId);
        addIdFilter(where, args, "refund_id", refundId);
        // from은 시작을 포함하고, to는 종료 시각과 정확히 같은 원장을 제외한다.
        if (from != null) {
            where.append(" AND occurred_at >= ?");
            args.add(from);
        }
        if (to != null) {
            where.append(" AND occurred_at < ?");
            args.add(to);
        }
        if (side != null) {
            where.append(" AND entry_side = ?");
            args.add(side);
        }
        long total = jdbc.queryForObject("SELECT COUNT(*)" + where, Long.class, args.toArray());
        long offset = (long) page * size;
        if (offset >= total) {
            return new CoreLedgerListResponse(List.of(), page, size, total);
        }
        args.add(size);
        args.add(offset);
        // 시각이 같을 때도 원장 ID로 정렬하면 한 페이지의 순서가 고정된다.
        var items = jdbc.query(SELECT_ENTRY + where + " ORDER BY occurred_at DESC, entry_id DESC LIMIT ? OFFSET ?",
            this::mapEntry, args.toArray());
        return new CoreLedgerListResponse(items, page, size, total);
    }

    /** 기본 키로 원장 한 행을 읽고, 조회 결과가 없다는 사실을 서비스에 전달한다. */
    public Optional<CoreLedgerEntryResponse> findEntry(long entryId) {
        return jdbc.query(SELECT_ENTRY + " FROM bank_core_db.core_ledger_entry WHERE entry_id = ?",
            this::mapEntry, entryId).stream().findFirst();
    }

    private CoreLedgerEntryResponse mapEntry(ResultSet row, int rowNumber) throws SQLException {
        // 거래 종류에 해당하지 않는 ID는 null이고, 금액은 부호와 정밀도를 유지한 문자열로 반환한다.
        return new CoreLedgerEntryResponse(row.getString("entry_id"), row.getString("deposit_id"),
            row.getString("transfer_payout_id"), row.getString("refund_id"), row.getString("account_id"),
            row.getString("entry_side"), row.getBigDecimal("amount").toPlainString(),
            row.getBigDecimal("balance_after").toPlainString(),
            row.getObject("occurred_at", LocalDateTime.class).toInstant(ZoneOffset.UTC).toString());
    }

    private void addIdFilter(StringBuilder where, List<Object> args, String column, Long id) {
        // 컬럼 이름은 코드의 고정값을 쓰고, 사용자 입력은 SQL 매개변수로 전달한다.
        if (id != null) {
            where.append(" AND ").append(column).append(" = ?");
            args.add(id);
        }
    }
}
