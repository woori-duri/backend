/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 은행 DB의 도입 신청 테이블에 예비 플랫폼 신청을 저장하고, 은행 등록 담당용 상태별 목록·건수 조회와 처리 상태 변경을 합니다.
 */
package com.woori.wooriduri.regist.repository;

import com.woori.wooriduri.regist.dto.OnboardingRequestListResponse;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class OnboardingRequestRepository {
    public record NewRequest(String companyName, String contactName, String contactEmail, String contactPhone,
                             long industryId, long templateId, Integer monthlyOrderCount, String message,
                             String trialSummaryJson) {}

    private final JdbcTemplate bank;

    public OnboardingRequestRepository(@Qualifier("bankJdbcTemplate") JdbcTemplate bank) {
        this.bank = bank;
    }

    /** 승인 템플릿의 업종 번호. 승인본이 아니면 비어 있습니다. */
    public Optional<Long> industryOfApprovedTemplate(long templateId) {
        return bank.query("""
            SELECT t.industry_id FROM bank_settlement_db.industry_template t
            JOIN bank_settlement_db.industry i ON i.industry_id = t.industry_id
            WHERE t.template_id = ? AND t.status = 'APPROVED' AND i.industry_code IN ('AIR', 'PHM')
            """, (rs, n) -> rs.getLong(1), templateId).stream().findFirst();
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-06
     * 기능: 도입 신청을 새 신청(RECEIVED) 상태로 저장하고 신청 번호를 돌려줍니다. 시각은 UTC로 저장합니다.
     */
    public long insert(NewRequest r) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        var keys = new GeneratedKeyHolder();
        bank.update(con -> {
            var ps = con.prepareStatement("""
                INSERT INTO bank_settlement_db.platform_onboarding_request
                  (company_name, contact_name, contact_email, contact_phone, industry_id, template_id,
                   monthly_order_count, message, trial_summary, status, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'RECEIVED', ?, ?)
                """, java.sql.Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, r.companyName());
            ps.setString(2, r.contactName());
            ps.setString(3, r.contactEmail());
            ps.setString(4, r.contactPhone());
            ps.setLong(5, r.industryId());
            ps.setLong(6, r.templateId());
            ps.setObject(7, r.monthlyOrderCount());
            ps.setString(8, r.message());
            ps.setString(9, r.trialSummaryJson());
            ps.setObject(10, now);
            ps.setObject(11, now);
            return ps;
        }, keys);
        return keys.getKey().longValue();
    }

    public List<OnboardingRequestListResponse.StatusCount> countByStatus() {
        return bank.query("SELECT status, COUNT(*) FROM bank_settlement_db.platform_onboarding_request GROUP BY status",
            (rs, n) -> new OnboardingRequestListResponse.StatusCount(rs.getString(1), rs.getLong(2)));
    }

    public long count(List<String> statuses) {
        Long n = bank.queryForObject("SELECT COUNT(*) FROM bank_settlement_db.platform_onboarding_request r"
            + where(statuses), Long.class, statuses.toArray());
        return n == null ? 0 : n;
    }

    /** 최근 신청부터 한 페이지. statuses가 비면 모든 상태. */
    public List<OnboardingRequestListResponse.Item> findPage(List<String> statuses, int page, int size) {
        var args = new java.util.ArrayList<Object>(statuses);
        args.add(size);
        args.add((long) page * size);
        return bank.query("""
            SELECT r.request_id, r.company_name, r.contact_name, r.contact_email, r.contact_phone, i.industry_name,
                   t.version, r.monthly_order_count, r.message, CAST(r.trial_summary AS CHAR), r.status, r.created_at
            FROM bank_settlement_db.platform_onboarding_request r
            JOIN bank_settlement_db.industry i ON i.industry_id = r.industry_id
            JOIN bank_settlement_db.industry_template t ON t.template_id = r.template_id
            """ + where(statuses) + " ORDER BY r.created_at DESC, r.request_id DESC LIMIT ? OFFSET ?",
            (rs, n) -> new OnboardingRequestListResponse.Item(rs.getLong(1), rs.getString(2), rs.getString(3),
                rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7),
                (Integer) rs.getObject(8, Integer.class), rs.getString(9), rs.getString(10), rs.getString(11),
                rs.getObject(12, LocalDateTime.class).toInstant(ZoneOffset.UTC).toString()),
            args.toArray());
    }

    public Optional<String> statusOf(long requestId) {
        return bank.query("SELECT status FROM bank_settlement_db.platform_onboarding_request WHERE request_id = ?",
            (rs, n) -> rs.getString(1), requestId).stream().findFirst();
    }

    public void updateStatus(long requestId, String status, long userId) {
        bank.update("""
            UPDATE bank_settlement_db.platform_onboarding_request SET status = ?, handled_by = ?, updated_at = ?
            WHERE request_id = ?
            """, status, userId, LocalDateTime.now(ZoneOffset.UTC), requestId);
    }

    private static String where(List<String> statuses) {
        return statuses.isEmpty() ? "" : " WHERE r.status IN (" + String.join(",", Collections.nCopies(statuses.size(), "?")) + ")";
    }
}
