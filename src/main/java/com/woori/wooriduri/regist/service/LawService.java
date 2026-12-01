/**
 * 담당자: 김수아
 * 날짜: 2026-11-26
 * 기능: 업종에 적용할 검증된 최신 법령을 선별합니다.
 */
package com.woori.wooriduri.regist.service;

import com.woori.wooriduri.regist.entity.Industry;
import com.woori.wooriduri.regist.repository.IndustryRepository;
import com.woori.wooriduri.regist.entity.Law;
import com.woori.wooriduri.regist.repository.LawRepository;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Comparator;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class LawService {

    private final LawRepository lawRepository;
    private final IndustryRepository industryRepository;

    /**
     * 담당자: 김수아
     * 날짜: 2026-11-26
     * 기능: 활성 업종에 적용할 검증된 최신 법령을 선별하고 법령 부족을 차단합니다.
     */
    public List<Law> getLawsByIndustryName(
            String industryName
    ) {

        // 1. 업종명 입력값 검증
        if (industryName == null || industryName.isBlank()) {
            throw new IllegalArgumentException(
                    "업종명을 입력해주세요."
            );
        }

        // 2. 활성 업종 조회
        Industry industry = industryRepository
                .findByIndustryNameAndIsActiveTrue(
                        industryName.trim()
                )
                .orElseThrow(() ->
                        new IllegalArgumentException(
                                "등록되지 않은 업종입니다."
                        )
                );

        return getLawsByIndustryCode(industry.getIndustryCode());
    }

    /**
     * 담당자: 김수아
     * 날짜: 2026-11-30
     * 기능: 아직 industry에 적재되지 않은 팀 공통 업종 코드로도 초안 근거를 조회합니다.
     */
    public List<Law> getLawsByIndustryCode(String industryCode) {
        if (industryCode == null || industryCode.isBlank())
            throw new IllegalArgumentException("업종 코드가 필요합니다.");

        // 3. 한국 기준 현재 날짜
        LocalDate today = LocalDate.now(
                ZoneId.of("Asia/Seoul")
        );

        // 4. 업종별 법령 + 공통 법령 조회
        List<Law> laws = lawRepository
                .findByCategoryInAndEffectiveFromLessThanEqualAndVerifiedAtIsNotNull(
                        List.of(industryCode, "COMMON"),
                        today
                );

        // 5. 유효한 법령 필터링 및 최신 판본 우선 정렬
        List<Law> sortedLaws = laws.stream()

                // 테스트용 법령 제외
                .filter(law ->
                        !"TEST".equalsIgnoreCase(
                                law.getLawType()
                        )
                )

                // 아직 시행되지 않은 법령 제외
                .filter(law ->
                        law.getEffectiveFrom() != null
                                && !law.getEffectiveFrom()
                                .isAfter(today)
                )

                // 미검증 법령 및 미래 검증일 제외
                .filter(law ->
                        law.getVerifiedAt() != null
                                && !law.getVerifiedAt()
                                .isAfter(today)
                )

                // 최신 시행일 우선 정렬
                .sorted(
                        Comparator.comparing(
                                        Law::getEffectiveFrom
                                ).reversed()
                                .thenComparing(
                                        Law::getLawId,
                                        Comparator.reverseOrder()
                                )
                )
                .toList();

        // 6. 동일 업종 내 동일 조문의 최신 판본 선별
        Map<List<String>, Law> latestLaws =
                new LinkedHashMap<>();

        for (Law law : sortedLaws) {

            List<String> key = List.of(
                    law.getCategory(),
                    law.getLawType(),
                    law.getLawName(),
                    law.getProvision()
            );

            latestLaws.putIfAbsent(key, law);
        }

        // 7. 법령 원문 및 출처가 존재하는 데이터만 선택
        List<Law> result = latestLaws.values()
                .stream()
                .filter(law ->
                        law.getSourceText() != null
                                && !law.getSourceText().isBlank()
                )
                .filter(law ->
                        law.getSourceUrl() != null
                                && !law.getSourceUrl().isBlank()
                )
                .toList();

        // 업종 전용 근거가 없으면 공통 근거만 전달하고, 근거가 없으면 미확정 초안을 허용합니다.
        return result;
    }
}
