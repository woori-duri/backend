/**
 * 담당자: kimsua
 * 날짜: 2026-11-26
 * 기능: 등록 기능의 IndustryTemplateRepositoryTest 시나리오를 검증합니다.
 */
package com.woori.wooriduri.regist.repository;

import com.woori.wooriduri.regist.entity.Industry;
import com.woori.wooriduri.regist.repository.IndustryRepository;
import com.woori.wooriduri.regist.entity.IndustryTemplate;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE
)
@Transactional
class IndustryTemplateRepositoryTest {

    @Autowired
    private IndustryTemplateRepository templateRepository;

    @Autowired
    private IndustryRepository industryRepository;

    @Autowired
    private EntityManager entityManager;

    private final ObjectMapper objectMapper =
            new ObjectMapper();

    // 테스트용 업종 템플릿 생성
    private IndustryTemplate createTestTemplate() {

        Industry industry = industryRepository
                .findByIndustryCode("ACCOMMODATION")
                .orElseThrow();

        IndustryTemplate template =
                new IndustryTemplate();

        template.setIndustryId(
                industry.getIndustryId()
        );

        template.setVersion(
                "TEST-" + UUID.randomUUID()
        );

        template.setStatus("DRAFT");

        template.setApprovedBy(null);
        template.setApprovedAt(null);
        template.setRejectionReason(null);

        // 1. 수취 대상
        template.setRecipients("""
                {
                    "options": ["MERCHANT", "PLATFORM"],
                    "selected": ["MERCHANT"]
                }
                """);

        // 2. 수수료 정책
        template.setFeePolicy("""
                {
                    "rate": 10,
                    "min": 0,
                    "max": 15
                }
                """);

        // 3. 거래확정 시점
        template.setConfirmRule("""
                {
                    "source": "PLATFORM",
                    "event": "CHECKOUT",
                    "delay_days": 0
                }
                """);

        // 4. 정산주기
        template.setSettlementCycle("""
                {
                    "payout_days": 7,
                    "day_type": "BUSINESS_DAY"
                }
                """);

        // 5. 취소 및 환불 정책
        template.setRefundPolicy("""
                {
                    "refund_deadline_days": 3,
                    "day_type": "BUSINESS_DAY",
                    "groups": [
                        {
                            "group_name": "테스트 환불 조건",
                            "conditions": [
                                {
                                    "condition": "테스트 전용 조건",
                                    "action": "REVIEW"
                                }
                            ]
                        }
                    ]
                }
                """);

        // 6. 업종별 추가 항목
        template.setCustomFields("""
                [
                    {
                        "key": "peak_period",
                        "name": "성수기 기간",
                        "format": "date_range",
                        "required": true,
                        "value": {
                            "start": "07-01",
                            "end": "08-31"
                        }
                    }
                ]
                """);

        // 7. 법령 근거
        // 실제 법령 DB 구축 전이므로 빈 배열 사용
        template.setLawRefs("[]");

        return templateRepository.saveAndFlush(template);
    }

    // 테스트 1. 초안 저장 및 조회
    @Test
    void saveAndFindTemplate() {

        IndustryTemplate saved =
                createTestTemplate();

        entityManager.clear();

        IndustryTemplate found = templateRepository
                .findById(saved.getTemplateId())
                .orElseThrow();

        assertEquals(
                saved.getIndustryId(),
                found.getIndustryId()
        );

        assertEquals("DRAFT", found.getStatus());
        assertEquals(saved.getVersion(), found.getVersion());

        assertNull(found.getApprovedBy());
        assertNull(found.getApprovedAt());
        assertNull(found.getRejectionReason());

        System.out.println("초안 저장 및 조회 성공");
        System.out.println(
                "template_id: " + found.getTemplateId()
        );
    }

    // 테스트 2. JSON 컬럼 정상 저장 여부
    @Test
    void verifyJsonFields() {

        IndustryTemplate saved =
                createTestTemplate();

        entityManager.clear();

        IndustryTemplate found = templateRepository
                .findById(saved.getTemplateId())
                .orElseThrow();

        JsonNode recipients =
                objectMapper.readTree(found.getRecipients());

        JsonNode feePolicy =
                objectMapper.readTree(found.getFeePolicy());

        JsonNode confirmRule =
                objectMapper.readTree(found.getConfirmRule());

        JsonNode settlementCycle =
                objectMapper.readTree(found.getSettlementCycle());

        JsonNode refundPolicy =
                objectMapper.readTree(found.getRefundPolicy());

        JsonNode customFields =
                objectMapper.readTree(found.getCustomFields());

        JsonNode lawRefs =
                objectMapper.readTree(found.getLawRefs());

        assertTrue(recipients.isObject());
        assertTrue(feePolicy.isObject());
        assertTrue(confirmRule.isObject());
        assertTrue(settlementCycle.isObject());
        assertTrue(refundPolicy.isObject());
        assertTrue(customFields.isArray());
        assertTrue(lawRefs.isArray());

        assertEquals(
                10, feePolicy.get("rate").asInt()
        );

        assertEquals(
                "CHECKOUT",
                confirmRule.get("event").asText()
        );

        assertEquals(
                7,
                settlementCycle.get("payout_days").asInt()
        );

        System.out.println("7개 JSON 컬럼 저장 및 조회 성공");
    }

    // 테스트 3. 업종별 템플릿 조회
    @Test
    void findByIndustryId() {

        IndustryTemplate saved =
                createTestTemplate();

        entityManager.clear();

        List<IndustryTemplate> templates =
                templateRepository.findByIndustryId(
                        saved.getIndustryId()
                );

        assertTrue(templates.stream().anyMatch(
                template -> template.getTemplateId()
                        .equals(saved.getTemplateId())
        ));

        System.out.println("업종별 템플릿 조회 성공");
    }

    // 테스트 4. DRAFT 상태 조회
    @Test
    void findDraftTemplates() {

        IndustryTemplate saved =
                createTestTemplate();

        entityManager.clear();

        List<IndustryTemplate> templates =
                templateRepository.findByIndustryIdAndStatus(
                        saved.getIndustryId(),
                        "DRAFT"
                );

        assertTrue(templates.stream().anyMatch(
                template -> template.getTemplateId()
                        .equals(saved.getTemplateId())
        ));

        assertTrue(templates.stream().allMatch(
                template -> "DRAFT".equals(
                        template.getStatus()
                )
        ));

        System.out.println("DRAFT 상태 조회 성공");
    }

    // 테스트 5. 버전 조회 및 중복 확인
    @Test
    void findByVersion() {

        IndustryTemplate saved =
                createTestTemplate();

        entityManager.clear();

        IndustryTemplate found = templateRepository
                .findByIndustryIdAndVersion(
                        saved.getIndustryId(),
                        saved.getVersion()
                )
                .orElseThrow();

        assertEquals(
                saved.getTemplateId(),
                found.getTemplateId()
        );

        assertTrue(
                templateRepository
                        .existsByIndustryIdAndVersion(
                                saved.getIndustryId(),
                                saved.getVersion()
                        )
        );

        System.out.println("템플릿 버전 조회 및 중복 확인 성공");
    }
}
