/**
 * 담당자: kimsua
 * 날짜: 2026-11-26
 * 기능: 등록 템플릿 생성에 필요한 법령을 조회합니다.
 */
package com.woori.wooriduri.regist.repository;

import com.woori.wooriduri.regist.entity.Law;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

public interface LawRepository
        extends JpaRepository<Law, Long> {

    List<Law> findByCategory(String category);

    List<Law> findByCategoryIn(
            Collection<String> categories
    );

    List<Law>
    findByCategoryInAndEffectiveFromLessThanEqualAndVerifiedAtIsNotNull(
            Collection<String> categories,
            LocalDate date
    );
}
