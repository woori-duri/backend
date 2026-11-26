/**
 * 담당자: kimsua
 * 날짜: 2026-11-26
 * 기능: 등록 기능의 IndustryRepositoryTest 시나리오를 검증합니다.
 */
package com.woori.wooriduri.regist.repository;

import com.woori.wooriduri.regist.entity.Industry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE
)
@Transactional(readOnly = true)
class IndustryRepositoryTest {

    @Autowired
    private IndustryRepository industryRepository;

    @Test
    void findAllActiveIndustries() {

        List<Industry> industries =
                industryRepository.findAllByIsActiveTrue();

        assertFalse(industries.isEmpty());

        System.out.println("===== 활성 업종 목록 =====");

        for (Industry industry : industries) {
            System.out.println(
                    industry.getIndustryId() + " | "
                            + industry.getIndustryCode() + " | "
                            + industry.getIndustryName()
            );
        }

        List<String> expectedCodes = List.of(
                "ACCOMMODATION",
                "TRAVEL",
                "DELIVERY",
                "PHARMA",
                "AIRLINE",
                "CULTURE"
        );

        List<String> actualCodes = industries.stream()
                .map(Industry::getIndustryCode)
                .toList();

        assertTrue(actualCodes.containsAll(expectedCodes));

        System.out.println("6개 업종 조회 성공");
    }

    @Test
    void findByIndustryCode() {

        Industry industry = industryRepository
                .findByIndustryCode("ACCOMMODATION")
                .orElseThrow();

        assertEquals(
                "ACCOMMODATION",
                industry.getIndustryCode()
        );

        System.out.println(
                "업종 코드 조회 성공: "
                        + industry.getIndustryName()
        );
    }

    @Test
    void findByIndustryName() {

        Industry industry = industryRepository
                .findByIndustryNameAndIsActiveTrue("숙박")
                .orElseThrow();

        assertEquals(
                "ACCOMMODATION",
                industry.getIndustryCode()
        );

        System.out.println(
                "업종명 매핑 성공: 숙박 → "
                        + industry.getIndustryCode()
        );
    }
}
