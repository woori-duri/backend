/**
 * 담당자: kimsua
 * 날짜: 2026-11-26
 * 기능: 등록 기능의 GenerationTransactionTest 시나리오를 검증합니다.
 */
package com.woori.wooriduri.regist.ai;

import com.woori.wooriduri.regist.client.GeminiClient;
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
    @MockitoBean GeminiClient gemini;

    private void fixture() {
        when(industries.findByIndustryNameAndIsActiveTrue("숙박")).thenReturn(Optional.of(AiFixtures.industry()));
        when(industries.findById(1L)).thenReturn(Optional.of(AiFixtures.industry()));
        when(laws.getLawsByIndustryName("숙박")).thenReturn(List.of(AiFixtures.law()));
        when(gemini.generate(anyString(),any())).thenAnswer(inv -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive(),"External call must not hold a DB transaction");
            return AiFixtures.json().toString();
        });
    }
    @Test void suspendsCallerAndCommitsOnlyTheShortWriterTransaction() {
        fixture();
        AtomicInteger completion=new AtomicInteger(-1);
        when(templates.saveAndFlush(any())).thenAnswer(inv -> {
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCompletion(int status) { completion.set(status); }
            });
            IndustryTemplate e=inv.getArgument(0); e.setTemplateId(1L); return e;
        });
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
            service.generate("숙박");
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive(),"Caller transaction must resume");
            assertEquals(TransactionSynchronization.STATUS_COMMITTED,completion.get());
            status.setRollbackOnly();
        });
    }
    @Test void rollsBackTheWriterOnConstraintFailure() {
        fixture();
        AtomicInteger completion=new AtomicInteger(-1);
        when(templates.saveAndFlush(any())).thenAnswer(inv -> {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCompletion(int status) { completion.set(status); }
            });
            throw new DataIntegrityViolationException("synthetic test conflict");
        });
        assertThrows(DataIntegrityViolationException.class,()->service.generate("숙박"));
        assertEquals(TransactionSynchronization.STATUS_ROLLED_BACK,completion.get());
    }
}
