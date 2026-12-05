/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 업종·플랫폼 템플릿과 등록 중인 플랫폼 현황을 은행 DB에서 읽기 전용으로 조회합니다. 삭제(DELETED)된 템플릿은 뺍니다.
 */
package com.woori.wooriduri.analytics.repository;

import com.woori.wooriduri.analytics.dto.TemplateDashboardResponse.IndustryRow;
import com.woori.wooriduri.analytics.dto.TemplateDashboardResponse.PlatformRow;
import com.woori.wooriduri.analytics.dto.TemplateDashboardResponse.TemplateRow;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class TemplateDashboardRepository {
    /** 업종 템플릿과 플랫폼 템플릿을 같은 모양으로 합친 목록. */
    private static final String ALL = """
        SELECT 'INDUSTRY' kind, t.template_id id, i.industry_name target, i.industry_name industry, t.version,
               t.status, t.rejection_reason reason, t.approved_at, NULL created_at, i.industry_id
        FROM bank_settlement_db.industry_template t
        JOIN bank_settlement_db.industry i ON i.industry_id = t.industry_id
        WHERE t.status <> 'DELETED'
        UNION ALL
        SELECT 'PLATFORM', t.platform_template_id, p.platform_name, i.industry_name, t.version,
               t.status, t.rejection_reason, t.approved_at, t.created_at, i.industry_id
        FROM bank_settlement_db.platform_template t
        JOIN bank_settlement_db.platform p ON p.platform_id = t.platform_id
        JOIN bank_settlement_db.industry i ON i.industry_id = p.industry_id
        WHERE t.status <> 'DELETED'
        """;

    private final JdbcTemplate bank;

    public TemplateDashboardRepository(@Qualifier("bankJdbcTemplate") JdbcTemplate bank) {
        this.bank = bank;
    }

    /** kind별 [초안, 심사 중, 반려, 승인] 건수. */
    public long[] counts(String kind) {
        return bank.queryForObject("SELECT COALESCE(SUM(status='DRAFT'),0), COALESCE(SUM(status='IN_REVIEW'),0), "
                + "COALESCE(SUM(status='REJECTED'),0), COALESCE(SUM(status='APPROVED'),0) FROM (" + ALL + ") a WHERE kind = ?",
            (rs, i) -> new long[] {rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4)}, kind);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-06
     * 기능: 업종마다 템플릿(업종+그 업종 플랫폼) 상태별 건수와 운영 중·등록 중 플랫폼 수를 셉니다.
     */
    public List<IndustryRow> industries() {
        return bank.query("""
            SELECT i.industry_id, i.industry_name,
                   COALESCE(SUM(a.status='APPROVED'),0), COALESCE(SUM(a.status='IN_REVIEW'),0),
                   COALESCE(SUM(a.status='REJECTED'),0), COALESCE(SUM(a.status='DRAFT'),0),
                   (SELECT COUNT(*) FROM bank_settlement_db.platform p WHERE p.industry_id = i.industry_id AND p.status = 'ACTIVE'),
                   (SELECT COUNT(*) FROM bank_settlement_db.platform p WHERE p.industry_id = i.industry_id AND p.status = 'DRAFT')
            FROM bank_settlement_db.industry i
            LEFT JOIN (""" + ALL + """
            ) a ON a.industry_id = i.industry_id
            WHERE i.is_active = 1
            GROUP BY i.industry_id, i.industry_name ORDER BY i.industry_id
            """, (rs, n) -> new IndustryRow(rs.getLong(1), rs.getString(2), rs.getLong(3), rs.getLong(4), rs.getLong(5),
            rs.getLong(6), rs.getLong(7), rs.getLong(8)));
    }

    /** 상태가 같은 템플릿 목록. 심사 대기는 먼저 들어온 순, 반려는 최근 버전 순. */
    public List<TemplateRow> byStatus(String status, int limit) {
        String order = "IN_REVIEW".equals(status) ? "created_at IS NULL DESC, created_at, id" : "id DESC";
        return bank.query("SELECT * FROM (" + ALL + ") a WHERE status = ? ORDER BY " + order + " LIMIT ?",
            (rs, n) -> row(rs, "IN_REVIEW".equals(status) ? "created_at" : "approved_at"), status, limit);
    }

    /** 승인 시각이 있는 템플릿을 최근 처리 순으로. 반려는 처리 시각이 저장되지 않아 넣지 않는다. */
    public List<TemplateRow> recent(int limit) {
        return bank.query("SELECT * FROM (" + ALL + ") a WHERE approved_at IS NOT NULL ORDER BY approved_at DESC, id DESC LIMIT ?",
            (rs, n) -> row(rs, "approved_at"), limit);
    }

    /** 등록 중(DRAFT)인 플랫폼과, 그 업종에 승인된 업종 템플릿이 있는지. */
    public List<PlatformRow> registering() {
        return bank.query("""
            SELECT p.platform_id, p.platform_name, i.industry_name, p.status,
                   EXISTS (SELECT 1 FROM bank_settlement_db.industry_template t
                           WHERE t.industry_id = p.industry_id AND t.status = 'APPROVED')
            FROM bank_settlement_db.platform p JOIN bank_settlement_db.industry i ON i.industry_id = p.industry_id
            WHERE p.status = 'DRAFT' ORDER BY p.platform_id
            """, (rs, n) -> new PlatformRow(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
            rs.getBoolean(5)));
    }

    private static TemplateRow row(ResultSet rs, String timeColumn) throws SQLException {
        return new TemplateRow(rs.getString("kind"), rs.getLong("id"), rs.getString("target"), rs.getString("industry"),
            rs.getString("version"), rs.getString("status"), rs.getString("reason"),
            rs.getObject(timeColumn, LocalDateTime.class));
    }
}
