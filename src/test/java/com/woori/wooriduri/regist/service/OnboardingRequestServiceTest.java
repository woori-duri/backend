/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 도입 신청이 필수 항목·이메일·연락처 형식과 승인 규칙을 검사해 저장되고, 체험 요약은 정해진 숫자만 남기며, 처리 상태 변경 규칙(종료 후 변경 불가)이 지켜지는지 검증합니다.
 */
package com.woori.wooriduri.regist.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.woori.wooriduri.regist.dto.OnboardingRequestCreateRequest;
import com.woori.wooriduri.regist.dto.OnboardingStatusRequest;
import com.woori.wooriduri.regist.repository.OnboardingRequestRepository;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.server.ResponseStatusException;

class OnboardingRequestServiceTest {
    private final OnboardingRequestRepository repository = mock(OnboardingRequestRepository.class);
    private final OnboardingRequestService service = new OnboardingRequestService(repository);

    private static OnboardingRequestCreateRequest request(String email, Long templateId) {
        return new OnboardingRequestCreateRequest(" 하늘항공 ", "김담당", email, "02-123-4567", templateId, 3000, null,
            new OnboardingRequestCreateRequest.TrialSnapshot("SAMPLE", 2, 312L, 145_200_000L, 132_310_000L, -5L));
    }

    @Test
    void savesTrimmedRequestWithIndustryOfApprovedRuleAndSafeSummary() {
        when(repository.industryOfApprovedTemplate(1L)).thenReturn(Optional.of(1L));
        when(repository.insert(any())).thenReturn(5L);

        assertEquals(5L, service.create(request("kim@sky.example", 1L)));
        var saved = ArgumentCaptor.forClass(OnboardingRequestRepository.NewRequest.class);
        verify(repository).insert(saved.capture());
        assertEquals("하늘항공", saved.getValue().companyName());
        assertEquals(1L, saved.getValue().industryId());
        assertEquals("{\"source\":\"SAMPLE\",\"weeks\":2,\"orderCount\":312,\"orderAmount\":145200000,\"sellerAmount\":132310000,\"platformFee\":null}",
            saved.getValue().trialSummaryJson());
    }

    @Test
    void rejectsBadEmailMissingFieldsAndUnapprovedRule() {
        when(repository.industryOfApprovedTemplate(1L)).thenReturn(Optional.of(1L));
        when(repository.industryOfApprovedTemplate(9L)).thenReturn(Optional.empty());
        assertThrows(ResponseStatusException.class, () -> service.create(request("not-an-email", 1L)));
        assertThrows(ResponseStatusException.class, () -> service.create(request("kim@sky.example", 9L)));
        assertThrows(ResponseStatusException.class, () -> service.create(new OnboardingRequestCreateRequest(
            "", "김담당", "kim@sky.example", null, 1L, null, null, null)));
        verify(repository, never()).insert(any());
    }

    @Test
    void statusRules() {
        when(repository.statusOf(1L)).thenReturn(Optional.of("RECEIVED"));
        when(repository.statusOf(2L)).thenReturn(Optional.of("CLOSED"));
        service.updateStatus(1L, new OnboardingStatusRequest("CONTACTED"), 4L);
        verify(repository).updateStatus(1L, "CONTACTED", 4L);
        assertThrows(ResponseStatusException.class, () -> service.updateStatus(2L, new OnboardingStatusRequest("CONTACTED"), 4L));
        assertThrows(ResponseStatusException.class, () -> service.updateStatus(1L, new OnboardingStatusRequest("RECEIVED"), 4L));
        assertThrows(ResponseStatusException.class, () -> service.list("DROP", 0, 20));
    }
}
