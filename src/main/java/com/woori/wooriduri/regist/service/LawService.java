/**
 * 담당자: kimsua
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
     * 담당자: kimsua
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

        String industryCode = industry.getIndustryCode();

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

        // 8. 법령 데이터 부족 시 초안 생성 차단
        if (result.isEmpty()) {
            throw new IllegalStateException(
                    "AI 초안 생성에 필요한 법령 데이터가 없습니다."
            );
        }

        // 9. 업종 특화 법령 존재 여부 확인
        if (result.stream().noneMatch(
                law -> industryCode.equals(law.getCategory())
        )) {
            throw new IllegalStateException(
                    "해당 업종의 검증된 특화 법령이 없습니다."
            );
        }

        // 10. AI 초안 생성에 사용할 법령 반환
        return result;
    }
}
