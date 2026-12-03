/**
 * 담당자: 최종관
 * 날짜: 2026-12-03
 * 기능: 결제일 하루치 PG 배치로 은행에 들어온 입금을 플랫폼별로 합산해 조회합니다.
 */
package com.woori.wooriduri.external.service;

import java.math.BigDecimal;
import java.time.LocalDate;

import com.woori.wooriduri.external.dto.DemoDepositResponse;
import com.woori.wooriduri.external.dto.DemoDepositResponse.PlatformDeposit;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** 계정계 입금은 읽기만 한다. */
@Service
public class DemoDepositService {
    private final JdbcTemplate bank;

    public DemoDepositService(@Qualifier("bankJdbcTemplate") JdbcTemplate bank) {
        this.bank = bank;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-03
     * 기능: 입금 시각이 아닌 배치번호의 결제일로 성공한 입금을 찾아 플랫폼별로 합산합니다.
     */
    public DemoDepositResponse find(LocalDate date) {
        // 시연에서는 버튼을 누른 시각이 입금 시각이 되므로 결제일은 모의 PG 배치번호에서 확인한다.
        var platforms = bank.query("""
            SELECT b.platform_code, COUNT(*), SUM(d.amount)
            FROM bank_core_db.core_deposit d
            LEFT JOIN bank_interface_db.interface_pg_batch b
              ON b.pg_id = d.pg_id AND b.batch_id = d.external_deposit_id
            WHERE d.deposit_status = 'SUCCEEDED' AND d.external_deposit_id LIKE ?
            GROUP BY b.platform_code ORDER BY b.platform_code
            """, (rs, i) -> new PlatformDeposit(rs.getString(1), rs.getInt(2), rs.getBigDecimal(3).toPlainString()),
            MockPgSettlementService.batchPrefix(date) + "%");
        BigDecimal total = platforms.stream().map(item -> new BigDecimal(item.amount()))
            .reduce(BigDecimal.ZERO, BigDecimal::add);
        return new DemoDepositResponse(date, platforms.stream().mapToInt(PlatformDeposit::deposits).sum(),
            total.toPlainString(), platforms);
    }
}
