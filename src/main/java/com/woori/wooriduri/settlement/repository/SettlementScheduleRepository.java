/**
 * 담당자: 김다윤
 * 날짜: 2026-12-04
 * 기능: 계산 완료 항목의 지급 조건을 묶음 잠금 조회하고 일정·오류 근거를 일괄 저장합니다.
 */
package com.woori.wooriduri.settlement.repository;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class SettlementScheduleRepository {
    private final JdbcTemplate bank;
    private static final String TARGET = """
        i.eligibility_status='ELIGIBLE' AND i.calculation_status='CALCULATED'
        AND i.approval_status='PENDING' AND (i.scheduled_payout_date IS NULL OR i.scheduled_at IS NULL)
        AND NOT EXISTS (SELECT 1 FROM bank_settlement_db.settlement_payout_instruction p
                        WHERE p.seller_settlement_item_id=i.seller_settlement_item_id)
        """;

    public SettlementScheduleRepository(@Qualifier("bankJdbcTemplate") JdbcTemplate bank) {
        this.bank = bank;
    }

    public record Input(long id, Long contractId, LocalDateTime qualifiedAt, String cycle) {}

    public List<Long> findAfter(long after) {
        return bank.queryForList("SELECT i.seller_settlement_item_id FROM bank_settlement_db.seller_settlement_items i "
            + "WHERE i.seller_settlement_item_id>? AND " + TARGET
            + " ORDER BY i.seller_settlement_item_id LIMIT " + SettlementBatch.SIZE,Long.class,after);
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-03
     * 기능: 미승인·미예약 항목과 연결 계약의 지급 조건을 같은 트랜잭션에서 잠급니다.
     */
    public Optional<Input> findLocked(long id) {
        return findAllLocked(List.of(id)).stream().findFirst();
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 기존 상태 보호 조건을 유지하며 항목 번호 순서로 최대 백 건의 근거를 잠금 조회합니다.
     */
    public List<Input> findAllLocked(List<Long> ids) {
        if (ids.isEmpty()) return List.of();
        return bank.query(("""
            SELECT i.seller_settlement_item_id,i.contract_id,
              CASE WHEN JSON_TYPE(JSON_EXTRACT(i.input_snapshot,'$.eligibility.qualified_at'))='STRING'
                THEN CAST(JSON_UNQUOTE(JSON_EXTRACT(i.input_snapshot,'$.eligibility.qualified_at')) AS DATETIME(3))
                ELSE i.qualified_at END AS qualified_at,c.settlement_cycle
            FROM bank_settlement_db.seller_settlement_items i
            LEFT JOIN bank_settlement_db.platform_merchant_contract c ON c.contract_id=i.contract_id
            WHERE i.seller_settlement_item_id IN (%s) AND
            """ + TARGET + " ORDER BY i.seller_settlement_item_id FOR UPDATE").formatted(SettlementBatch.placeholders(ids)),(rs,n)->new Input(rs.getLong(1),rs.getObject("contract_id",Long.class),
            rs.getObject("qualified_at",LocalDateTime.class),rs.getString("settlement_cycle")),ids.toArray());
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-03
     * 기능: 한국 지급 날짜와 UTC 지급 시각을 저장하고 계약 조건 스냅샷을 보존합니다.
     */
    public record Update(Input input, LocalDate date, LocalDateTime utcTime, LocalDateTime checkedAt) {}
    private static final String SAVE_SQL = """
            UPDATE bank_settlement_db.seller_settlement_items i
            SET scheduled_payout_date=?,scheduled_at=?,checked_at=?,qualified_at=?,
                input_snapshot=JSON_SET(input_snapshot,'$.schedule',JSON_OBJECT(
                  'status','SCHEDULED','contract_id',?,'qualified_at',?,'settlement_cycle',CAST(? AS JSON),
                  'scheduled_payout_date',?,'scheduled_at_utc',?,'checked_at',?))
            WHERE i.seller_settlement_item_id=? AND
            """ + TARGET;

    public void save(Input input, LocalDate date, LocalDateTime utcTime, LocalDateTime checkedAt) {
        saveAll(List.of(new Update(input,date,utcTime,checkedAt)));
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 잠금 검증 결과를 기존 상태 보호 조건과 함께 한 SQL로 묶음 저장합니다.
     */
    public void saveAll(List<Update> rows) {
        SettlementBatch.update(bank, SAVE_SQL, rows.stream().map(row -> new Object[]{
            row.date(),row.utcTime(),row.checkedAt(),row.input().qualifiedAt(),row.input().contractId(),row.input().qualifiedAt().toString(),row.input().cycle(),row.date().toString(),row.utcTime().toString(),row.checkedAt().toString(),row.input().id()
        }).toList());
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-03
     * 기능: 지급 조건 오류를 스냅샷에 기록하고 금액 계산·승인 상태는 유지합니다.
     */
    public record Failure(long id, String reason, LocalDateTime now) {}
    private static final String FAIL_SQL = """
            UPDATE bank_settlement_db.seller_settlement_items i
            SET input_snapshot=JSON_SET(input_snapshot,'$.schedule',JSON_OBJECT(
                'status','BLOCKED','reason',?,'checked_at',?)),checked_at=?
            WHERE i.seller_settlement_item_id=? AND
            """ + TARGET;

    public void fail(long id, String reason, LocalDateTime now) {
        failAll(List.of(new Failure(id,reason,now)));
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 잠금 검증 결과를 기존 상태 보호 조건과 함께 한 SQL로 묶음 저장합니다.
     */
    public void failAll(List<Failure> rows) {
        SettlementBatch.update(bank, FAIL_SQL, rows.stream().map(row -> new Object[]{
            row.reason(),row.now().toString(),row.now(),row.id()
        }).toList());
    }
}
