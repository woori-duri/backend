/**
 * 담당자: kimsua
 * 날짜: 2026-11-26
 * 기능: 등록 대상 업종과 활성 상태를 조회합니다.
 */
package com.woori.wooriduri.regist.repository;

import com.woori.wooriduri.regist.entity.Industry;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface IndustryRepository
        extends JpaRepository<Industry, Long> {

    Optional<Industry> findByIndustryCode(String industryCode);

    Optional<Industry> findByIndustryNameAndIsActiveTrue(
            String industryName
    );

    List<Industry> findAllByIsActiveTrue();
}
