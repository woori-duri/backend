/**
 * 담당자: 김수아
 * 날짜: 2026-11-26
 * 기능: 업종별 등록 템플릿을 조회하고 저장합니다.
 */
package com.woori.wooriduri.regist.repository;

import com.woori.wooriduri.regist.entity.IndustryTemplate;
import org.springframework.data.jpa.repository.JpaRepository;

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
}
