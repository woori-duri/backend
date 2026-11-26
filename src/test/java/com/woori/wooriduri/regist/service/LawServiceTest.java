/**
 * 담당자: kimsua
 * 날짜: 2026-11-26
 * 기능: 등록 기능의 LawServiceTest 시나리오를 검증합니다.
 */
package com.woori.wooriduri.regist.service;

import com.woori.wooriduri.regist.entity.Industry;
import com.woori.wooriduri.regist.repository.IndustryRepository;
import com.woori.wooriduri.regist.entity.Law;
import com.woori.wooriduri.regist.repository.LawRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class LawServiceTest {

    @Mock
    private LawRepository lawRepository;

    @Mock
    private IndustryRepository industryRepository;

    @InjectMocks
    private LawService lawService;

    private Industry industry;
    private LocalDate today;

    @BeforeEach
    void setUp() {

        today = LocalDate.now(
                ZoneId.of("Asia/Seoul")
        );

        industry = new Industry();
        industry.setIndustryId(1L);
        industry.setIndustryCode("ACCOMMODATION");
        industry.setIndustryName("숙박");
        industry.setIsActive(true);
    }

    // 테스트 전용 법령 객체 생성
    private Law createLaw(
            Long id,
            String category,
            String name,
            String provision,
            LocalDate effectiveFrom
    ) {

        Law law = new Law();

        law.setLawId(id);
        law.setCategory(category);
        law.setLawType("ACT");
        law.setLawName(name);
        law.setProvision(provision);
        law.setVersionLabel("MOCK-" + id);
        law.setEffectiveFrom(effectiveFrom);
        law.setSourceText("테스트 전용 법령 원문");
        law.setSourceUrl("https://example.com");
        law.setVerifiedAt(today);

        return law;
    }

    private Law createAccommodationLaw(Long id) {

        return createLaw(
                id,
                "ACCOMMODATION",
                "숙박 테스트 법령",
                "제1조",
                today.minusYears(1)
        );
    }

    private void mockIndustry() {

        when(industryRepository
                .findByIndustryNameAndIsActiveTrue("숙박"))
                .thenReturn(Optional.of(industry));
    }

    private void mockLaws(List<Law> laws) {

        when(lawRepository
                .findByCategoryInAndEffectiveFromLessThanEqualAndVerifiedAtIsNotNull(
                        eq(List.of("ACCOMMODATION", "COMMON")),
                        eq(today)
                ))
                .thenReturn(laws);
    }

    // 1. 업종 특화 법령 및 공통 법령 조회
    @Test
    void getIndustryAndCommonLaws() {

        mockIndustry();

        Law accommodation = createAccommodationLaw(1L);

        Law common = createLaw(
                2L,
                "COMMON",
                "공통 테스트 법령",
                "제17조",
                today.minusYears(1)
        );

        mockLaws(List.of(accommodation, common));

        List<Law> result =
                lawService.getLawsByIndustryName("숙박");

        assertEquals(2, result.size());
        assertTrue(result.contains(accommodation));
        assertTrue(result.contains(common));

        System.out.println("업종 및 공통 법령 조회 성공");
    }

    // 2. 동일 조문의 최신 판본 선택
    @Test
    void selectLatestVersion() {

        mockIndustry();

        Law oldLaw = createAccommodationLaw(1L);
        oldLaw.setEffectiveFrom(today.minusYears(2));

        Law newLaw = createAccommodationLaw(2L);
        newLaw.setEffectiveFrom(today.minusYears(1));

        mockLaws(List.of(oldLaw, newLaw));

        List<Law> result =
                lawService.getLawsByIndustryName("숙박");

        assertEquals(1, result.size());
        assertEquals(2L, result.getFirst().getLawId());

        System.out.println("최신 법령 판본 선택 성공");
    }

    // 3. 등록되지 않은 업종 차단
    @Test
    void rejectUnknownIndustry() {

        when(industryRepository
                .findByIndustryNameAndIsActiveTrue("미등록업종"))
                .thenReturn(Optional.empty());

        assertThrows(
                IllegalArgumentException.class,
                () -> lawService.getLawsByIndustryName("미등록업종")
        );

        verifyNoInteractions(lawRepository);

        System.out.println("미등록 업종 차단 성공");
    }

    // 4. 법령이 없는 경우 차단
    @Test
    void rejectEmptyLaws() {

        mockIndustry();
        mockLaws(List.of());

        assertThrows(
                IllegalStateException.class,
                () -> lawService.getLawsByIndustryName("숙박")
        );

        System.out.println("법령 데이터 부족 차단 성공");
    }

    // 5. 공통 법령만 존재하는 경우 차단
    @Test
    void rejectCommonOnly() {

        mockIndustry();

        Law common = createLaw(
                1L,
                "COMMON",
                "공통 테스트 법령",
                "제17조",
                today.minusYears(1)
        );

        mockLaws(List.of(common));

        assertThrows(
                IllegalStateException.class,
                () -> lawService.getLawsByIndustryName("숙박")
        );

        System.out.println("업종 특화 법령 부족 차단 성공");
    }

    // 6. 동일 조문이라도 category가 다르면 유지
    @Test
    void preserveDifferentCategories() {

        mockIndustry();

        Law accommodation = createAccommodationLaw(1L);

        Law common = createLaw(
                2L,
                "COMMON",
                accommodation.getLawName(),
                accommodation.getProvision(),
                accommodation.getEffectiveFrom()
        );

        mockLaws(List.of(accommodation, common));

        List<Law> result =
                lawService.getLawsByIndustryName("숙박");

        assertEquals(2, result.size());
        assertTrue(result.contains(accommodation));
        assertTrue(result.contains(common));

        System.out.println("업종 간 중복 제거 오류 방지 성공");
    }

    // 7. TEST 유형 법령 제외
    @Test
    void excludeTestLaws() {

        mockIndustry();

        Law validLaw = createAccommodationLaw(1L);

        Law testLaw = createAccommodationLaw(2L);
        testLaw.setLawType("TEST");

        mockLaws(List.of(validLaw, testLaw));

        List<Law> result =
                lawService.getLawsByIndustryName("숙박");

        assertEquals(1, result.size());
        assertEquals(1L, result.getFirst().getLawId());

        System.out.println("TEST 유형 법령 제외 성공");
    }

    // 8. 미래 시행일 법령 제외
    @Test
    void excludeFutureEffectiveLaws() {

        mockIndustry();

        Law validLaw = createAccommodationLaw(1L);

        Law futureLaw = createAccommodationLaw(2L);
        futureLaw.setEffectiveFrom(today.plusDays(10));

        mockLaws(List.of(validLaw, futureLaw));

        List<Law> result =
                lawService.getLawsByIndustryName("숙박");

        assertEquals(1, result.size());
        assertEquals(1L, result.getFirst().getLawId());

        System.out.println("미시행 법령 제외 성공");
    }

    // 9. 미검증 및 미래 검증일 법령 제외
    @Test
    void excludeUnverifiedLaws() {

        mockIndustry();

        Law validLaw = createAccommodationLaw(1L);

        Law unverifiedLaw = createAccommodationLaw(2L);
        unverifiedLaw.setVerifiedAt(null);

        Law futureVerifiedLaw = createAccommodationLaw(3L);
        futureVerifiedLaw.setVerifiedAt(today.plusDays(10));

        mockLaws(List.of(
                validLaw,
                unverifiedLaw,
                futureVerifiedLaw
        ));

        List<Law> result =
                lawService.getLawsByIndustryName("숙박");

        assertEquals(1, result.size());
        assertEquals(1L, result.getFirst().getLawId());

        System.out.println("미검증 및 미래 검증일 법령 제외 성공");
    }

    // 10. 원문 또는 출처가 없는 법령 제외
    @Test
    void excludeIncompleteLaws() {

        mockIndustry();

        Law validLaw = createAccommodationLaw(1L);

        Law emptySourceLaw = createAccommodationLaw(2L);
        emptySourceLaw.setProvision("제2조");
        emptySourceLaw.setSourceText(" ");

        Law emptyUrlLaw = createAccommodationLaw(3L);
        emptyUrlLaw.setProvision("제3조");
        emptyUrlLaw.setSourceUrl("");

        mockLaws(List.of(
                validLaw,
                emptySourceLaw,
                emptyUrlLaw
        ));

        List<Law> result =
                lawService.getLawsByIndustryName("숙박");

        assertEquals(1, result.size());
        assertEquals(1L, result.getFirst().getLawId());

        System.out.println("원문 및 출처 누락 법령 제외 성공");
    }

    // 11. 빈 업종명 입력 차단
    @Test
    void rejectBlankIndustryName() {

        assertThrows(
                IllegalArgumentException.class,
                () -> lawService.getLawsByIndustryName("")
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> lawService.getLawsByIndustryName(" ")
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> lawService.getLawsByIndustryName(null)
        );

        verifyNoInteractions(
                industryRepository,
                lawRepository
        );

        System.out.println("빈 업종명 입력 차단 성공");
    }
}
