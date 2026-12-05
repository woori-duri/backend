/**
 * 담당자: 김수아
 * 날짜: 2026-11-26
 * 기능: 업종별 등록 템플릿을 조회하고 저장합니다.
 */
/**
 * 담당자: 최종관
 * 날짜: 2026-12-05
 * 기능: 업종 템플릿을 쓰는 (삭제되지 않은) 플랫폼 템플릿 개수 조회를 추가했습니다(삭제 전 사용 여부 안내용).
 */
package com.woori.wooriduri.regist.repository;

import com.woori.wooriduri.regist.entity.IndustryTemplate;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface IndustryTemplateRepository
        extends JpaRepository<IndustryTemplate, Long> {

    List<IndustryTemplate> findByIndustryId(
            Long industryId
    );

    List<IndustryTemplate> findByIndustryIdAndVersionStartingWith(Long industryId, String versionPrefix);

    List<IndustryTemplate> findByIndustryIdAndStatus(
            Long industryId,
            String status
    );

    Optional<IndustryTemplate> findByIndustryIdAndVersion(
            Long industryId,
            String version
    );

    boolean existsByIndustryIdAndVersion(
            Long industryId,
            String version
    );

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-05
     * 기능: 이 업종 템플릿을 기반으로 만든 플랫폼 템플릿 중 삭제(DELETED)되지 않은 것이 몇 개인지 은행 정산 DB에서 셉니다.
     */
    @Query(value = "SELECT COUNT(*) FROM bank_settlement_db.platform_template "
            + "WHERE industry_template_id = ?1 AND status <> 'DELETED'",
            nativeQuery = true)
    long countPlatformTemplatesUsing(long industryTemplateId);
}
