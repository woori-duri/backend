/**
 * 담당자: 최종관
 * 날짜: 2026-12-05
 * 기능: 플랫폼 템플릿이 쓰는 업종 템플릿 삭제가 이유를 알려 주며 막히고, 쓰는 곳이 없으면 행을 지우지 않고 DELETED 상태로 바뀌는지 검증합니다.
 */
package com.woori.wooriduri.regist.service;

import com.woori.wooriduri.regist.entity.IndustryTemplate;
import com.woori.wooriduri.regist.repository.IndustryRepository;
import com.woori.wooriduri.regist.repository.IndustryTemplateRepository;
import com.woori.wooriduri.regist.repository.LawRepository;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class IndustryTemplateDeleteGuardTest {
    private final IndustryTemplateRepository templates = mock(IndustryTemplateRepository.class);
    private final IndustryTemplateDraftUpdateService service = new IndustryTemplateDraftUpdateService(
            templates, mock(ObjectMapper.class), mock(IndustryRepository.class),
            mock(IndustryTemplateWriter.class), mock(LawRepository.class));

    private IndustryTemplate approved() {
        var template = new IndustryTemplate();
        template.setTemplateId(218L);
        template.setStatus("APPROVED");
        when(templates.findById(218L)).thenReturn(Optional.of(template));
        return template;
    }

    @Test void blocksDeleteWithReasonWhenPlatformTemplatesUseIt() {
        approved();
        when(templates.countPlatformTemplatesUsing(218L)).thenReturn(2L);

        var error = assertThrows(ResponseStatusException.class, () -> service.deleteRegistered(218L, 2L));

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        assertEquals("이 업종 템플릿을 쓰는 플랫폼 템플릿이 2개 있어 삭제할 수 없습니다.", error.getReason());
        verify(templates, never()).delete(any());
        verify(templates, never()).saveAndFlush(any());
    }

    @Test void marksDeletedInsteadOfRemovingRowWhenNoPlatformTemplateUsesIt() {
        var template = approved();
        template.setApprovedBy(2L);
        when(templates.countPlatformTemplatesUsing(218L)).thenReturn(0L);

        service.deleteRegistered(218L, 2L);

        assertEquals("DELETED", template.getStatus());
        assertEquals(2L, template.getApprovedBy());
        verify(templates).saveAndFlush(template);
        verify(templates, never()).delete(any());
    }
}
