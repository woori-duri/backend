/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 도입 전 체험에 쓰는 항공·의약품 은행 승인 템플릿을 은행 DB에서, 업종 예시 거래(금액·결제·이용 완료·취소 여부만)를 플랫폼 DB에서 읽기만 합니다.
 */
package com.woori.wooriduri.regist.repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class TrialRepository {
    /** JSON 열은 문자열 그대로 돌려줍니다. */
    public record Template(long templateId, String industryCode, String industryName, String version, String feePolicy,
                           String confirmRule, String settlementCycle) {}

    /** 회사·주문번호·입점사 정보는 읽지 않습니다. 시각은 UTC. */
    public record SampleTrade(BigDecimal amount, boolean canceled, LocalDateTime paidAtUtc, LocalDateTime completedAtUtc) {}

    private static final String TEMPLATES = """
        SELECT t.template_id, i.industry_code, i.industry_name, t.version,
               CAST(t.fee_policy AS CHAR), CAST(t.confirm_rule AS CHAR), CAST(t.settlement_cycle AS CHAR)
        FROM bank_settlement_db.industry_template t
        JOIN bank_settlement_db.industry i ON i.industry_id = t.industry_id
        WHERE t.status = 'APPROVED' AND i.industry_code IN ('AIR', 'PHM')
        """;
    private static final RowMapper<Template> TEMPLATE = (rs, n) -> new Template(rs.getLong(1), rs.getString(2),
        rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7));

    private final JdbcTemplate bank;
    private final JdbcTemplate platform;

    public TrialRepository(@Qualifier("bankJdbcTemplate") JdbcTemplate bank,
                           @Qualifier("platformJdbcTemplate") JdbcTemplate platform) {
        this.bank = bank;
        this.platform = platform;
    }

    public List<Template> approvedTemplates() {
        return bank.query(TEMPLATES + " ORDER BY i.industry_id, t.template_id", TEMPLATE);
    }

    public Optional<Template> approvedTemplate(long templateId) {
        return bank.query(TEMPLATES + " AND t.template_id = ?", TEMPLATE, templateId).stream().findFirst();
    }

    /** 결제 시각이 [from, to) 안인 업종 거래를 결제 순으로 최대 limit건. */
    public List<SampleTrade> sampleTrades(String industryCode, LocalDateTime fromUtc, LocalDateTime toUtc, int limit) {
        return platform.query("""
            SELECT t.amount_krw, t.status = 'CANCELED', t.created_at, t.service_completed_at
            FROM platform_db.platform_trade t
            JOIN platform_db.platform_company c ON c.platform_key = t.platform_key
            WHERE c.industry_code = ? AND t.created_at >= ? AND t.created_at < ?
            ORDER BY t.created_at, t.trade_id
            LIMIT ?
            """, (rs, n) -> new SampleTrade(rs.getBigDecimal(1), rs.getBoolean(2),
                rs.getObject(3, LocalDateTime.class), rs.getObject(4, LocalDateTime.class)),
            industryCode, fromUtc, toUtc, limit);
    }
}
