/**
 * 담당자: 최종관
 * 날짜: 2026-12-02
 * 기능: 명세·입금·결제가 모두 대외계에 들어와 정산계가 대사를 시작할 수 있는 PG 배치를 조회합니다.
 */
package com.woori.wooriduri.external.service;

import java.util.List;

import com.woori.wooriduri.external.dto.ReadyPgBatchResponse;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** 정산계가 대외계 테이블 구조를 몰라도 되도록 준비 완료 기준을 이 서비스에 모은다. 읽기 전용이다. */
@Service
public class PgBatchReadinessService {
    private final JdbcTemplate bank;

    public PgBatchReadinessService(@Qualifier("bankJdbcTemplate") JdbcTemplate bank) {
        this.bank = bank;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-02
     * 기능: 명세 반영 완료, 같은 배치번호의 계정계 입금 성공, 명세 상세의 모든 결제 수집을 만족하는 미대사 배치를 반환합니다.
     */
    public List<ReadyPgBatchResponse> findReadyBatches() {
        // 1) 명세 원문이 APPLIED 2) 계정계 입금이 SUCCEEDED이고 아직 대사 전(PENDING)
        // 3) 명세 상세의 결제번호가 같은 PG의 수집 결제에 빠짐없이 있음
        // 입금 여부는 계정계 core_deposit을 읽기만 한다. 대사 결과 갱신은 정산계가 맡는다.
        return bank.query("""
            SELECT b.batch_record_id, b.pg_id, b.batch_id, b.platform_code, b.mid,
                   b.declared_count, b.declared_amount, d.deposit_id, d.amount
            FROM bank_interface_db.interface_pg_batch b
            JOIN bank_interface_db.interface_message m ON m.message_id = b.message_id AND m.status = 'APPLIED'
            JOIN bank_core_db.core_deposit d ON d.pg_id = b.pg_id AND d.external_deposit_id = b.batch_id
            WHERE d.deposit_status = 'SUCCEEDED' AND d.reconciliation_status = 'PENDING'
              AND NOT EXISTS (
                  SELECT 1 FROM bank_interface_db.interface_pg_batch_item i
                  WHERE i.batch_record_id = b.batch_record_id
                    AND NOT EXISTS (
                        SELECT 1 FROM bank_interface_db.interface_pg_payment p
                        WHERE p.pg_id = b.pg_id AND p.payment_id = i.payment_id))
            ORDER BY b.batch_record_id
            """, (rs, index) -> new ReadyPgBatchResponse(rs.getLong("batch_record_id"), rs.getString("pg_id"),
                rs.getString("batch_id"), rs.getString("platform_code"), rs.getString("mid"),
                rs.getInt("declared_count"), rs.getBigDecimal("declared_amount"), rs.getLong("deposit_id"),
                rs.getBigDecimal("amount")));
    }
}
