/**
 * 담당자: 김수아
 * 날짜: 2026-11-26
 * 기능: 등록 기능의 GenerationTransactionTest 시나리오를 검증합니다.
 */
package com.woori.wooriduri.regist.ai;

import com.woori.wooriduri.regist.client.ClaudeClient;
import com.woori.wooriduri.regist.repository.IndustryRepository;
import com.woori.wooriduri.regist.entity.IndustryTemplate;
import com.woori.wooriduri.regist.repository.IndustryTemplateRepository;
import com.woori.wooriduri.regist.service.IndustryTemplateService;
import com.woori.wooriduri.regist.service.LawService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.*;
import org.springframework.dao.DataIntegrityViolationException;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Uses real Spring transaction proxies, but all fixture repositories are mocked: no fake data writes. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class GenerationTransactionTest {
    @Autowired IndustryTemplateService service;
    @Autowired PlatformTransactionManager transactions;
    @MockitoBean IndustryRepository industries;
    @MockitoBean IndustryTemplateRepository templates;
    @MockitoBean LawService laws;
    @MockitoBean ClaudeClient claude;

    private void fixture() {
        when(industries.findByIndustryCode("ACC")).thenReturn(Optional.of(AiFixtures.industry()));
        when(laws.getLawsByIndustryCode("ACC")).thenReturn(List.of(AiFixtures.law()));
        when(claude.generate(anyString(),any())).thenAnswer(inv -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive(),"External call must not hold a DB transaction");
            return AiFixtures.json().toString();
        });
    }
    @Test void generationDoesNotWriteInsideOrOutsideCallerTransaction() {
        fixture();
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
            var draft = service.generate("숙박");
            assertEquals("DRAFT", draft.get("status"));
            assertFalse(draft.containsKey("template_id"));
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
            status.setRollbackOnly();
        });
        verifyNoInteractions(templates);
    }
}
