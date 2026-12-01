/**
 * 담당자: 김수아
 * 날짜: 2026-12-01
 * 기능: 업종 초안의 수취 대상 후보 선택을 검증합니다.
 */
package com.woori.wooriduri.regist.ai;

import com.woori.wooriduri.regist.entity.IndustryTemplate;
import com.woori.wooriduri.regist.repository.IndustryTemplateRepository;
import com.woori.wooriduri.regist.service.RecipientSelectionService;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RecipientSelectionServiceTest {
    private final IndustryTemplateRepository repository = mock(IndustryTemplateRepository.class);
    private final ObjectMapper mapper = new ObjectMapper();
    private final RecipientSelectionService service = new RecipientSelectionService(repository, mapper);

    @Test void savesSelectedLabelsAndCodesInRecipientsColumn() {
        var template = new IndustryTemplate();
        template.setTemplateId(108L);
        template.setStatus("DRAFT");
        template.setRecipients("""
                {"options":["PLATFORM","MERCHANT"],"selected":[],"option_details":[
                  {"code":"PLATFORM","label":"플랫폼"},
                  {"code":"MERCHANT","label":"숙박업자"},
                  {"code":"MERCHANT","label":"호텔 운영사"}]}
                """);
        when(repository.findById(108L)).thenReturn(Optional.of(template));
        service.save(108L, List.of("숙박업자", "호텔 운영사"));
        var saved = mapper.readTree(template.getRecipients());
        assertEquals("MERCHANT", saved.get("selected").get(0).asText());
        assertEquals(1, saved.get("selected").size());
        verify(repository).save(template);
        assertThrows(ResponseStatusException.class, () -> service.save(108L, List.of("없는 후보")));
    }
}
