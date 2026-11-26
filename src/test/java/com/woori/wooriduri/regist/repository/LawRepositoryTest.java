/**
 * 담당자: kimsua
 * 날짜: 2026-11-26
 * 기능: 등록 기능의 LawRepositoryTest 시나리오를 검증합니다.
 */
package com.woori.wooriduri.regist.repository;

import com.woori.wooriduri.regist.entity.Law;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE
)
@Transactional
class LawRepositoryTest {

    @Autowired
    private LawRepository lawRepository;

    @Autowired
    private EntityManager entityManager;

    private Law createTestLaw(String category) {
        Law law = new Law();

        law.setCategory(category);
        law.setLawType("TEST");
        law.setLawName("테스트 전용 법령");
        law.setProvision("테스트 조문");
        law.setVersionLabel("TEST-" + UUID.randomUUID());
        law.setEffectiveFrom(LocalDate.now());
        law.setSourceText("DB 저장 및 조회 테스트용 데이터");
        law.setSourceUrl("https://example.com");
        law.setVerifiedAt(null);

        return lawRepository.saveAndFlush(law);
    }

    @Test
    void saveAndFindLaw() {
        Law saved = createTestLaw("ACCOMMODATION");

        entityManager.clear();

        Law found = lawRepository.findById(saved.getLawId())
                .orElseThrow();

        assertEquals("ACCOMMODATION", found.getCategory());
        assertEquals("테스트 전용 법령", found.getLawName());

        System.out.println("법령 저장 및 조회 성공");
        System.out.println("law_id: " + found.getLawId());
    }

    @Test
    void findByCategory() {
        Law saved = createTestLaw("ACCOMMODATION");

        entityManager.clear();

        List<Law> laws =
                lawRepository.findByCategory("ACCOMMODATION");

        assertTrue(laws.stream().anyMatch(
                law -> law.getLawId().equals(saved.getLawId())
        ));

        System.out.println("숙박 법령 조회 성공");
    }

    @Test
    void findByCategoryIn() {
        Law accommodation = createTestLaw("ACCOMMODATION");
        Law common = createTestLaw("COMMON");

        entityManager.clear();

        List<Law> laws = lawRepository.findByCategoryIn(
                List.of("ACCOMMODATION", "COMMON")
        );

        assertTrue(laws.stream().anyMatch(
                law -> law.getLawId().equals(
                        accommodation.getLawId())
        ));

        assertTrue(laws.stream().anyMatch(
                law -> law.getLawId().equals(
                        common.getLawId())
        ));

        assertTrue(laws.stream().allMatch(
                law -> List.of("ACCOMMODATION", "COMMON")
                        .contains(law.getCategory())
        ));

        System.out.println("숙박 + 공통 법령 조회 성공");
    }
}
