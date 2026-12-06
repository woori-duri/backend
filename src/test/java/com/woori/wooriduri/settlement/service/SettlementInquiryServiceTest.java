/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 정산 문의가 입점자·플랫폼 소속으로만 접수되고(남의 건·모르는 유형·빈 내용·2000자 초과 거부), 은행 문의함 필터와 상태 변경·답변 규칙(답변 필수·종료 후 변경 불가)이 지켜지는지 검증합니다.
 */
package com.woori.wooriduri.settlement.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.woori.wooriduri.settlement.dto.SettlementInquiryAnswerRequest;
import com.woori.wooriduri.settlement.dto.SettlementInquiryCreateRequest;
import com.woori.wooriduri.settlement.repository.SettlementInquiryRepository;
import com.woori.wooriduri.settlement.repository.SettlementInquiryRepository.ItemOwner;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class SettlementInquiryServiceTest {
    private final SettlementInquiryRepository repository = mock(SettlementInquiryRepository.class);
    private final SettlementInquiryService service = new SettlementInquiryService(repository);

    @Test
    void merchantInquiryIsSavedForSessionMerchantWithTrimmedContent() {
        when(repository.platformOf(10045L)).thenReturn(Optional.of(1015L));
        when(repository.ownerOf(3468L)).thenReturn(Optional.of(new ItemOwner(10045L, 1015L)));
        when(repository.insert("MERCHANT", 1015L, 10045L, 3468L, "AMOUNT", "수수료 확인", 3L)).thenReturn(7L);

        assertEquals(7L, service.createForMerchant(10045L, 3L, new SettlementInquiryCreateRequest("AMOUNT", 3468L, "  수수료 확인 ")));
    }

    @Test
    void merchantBadRequestsAreRejectedWithoutSaving() {
        when(repository.platformOf(10045L)).thenReturn(Optional.of(1015L));
        when(repository.ownerOf(999L)).thenReturn(Optional.of(new ItemOwner(10043L, 1015L)));

        assertThrows(ResponseStatusException.class,
            () -> service.createForMerchant(null, 3L, new SettlementInquiryCreateRequest("AMOUNT", null, "내용")));
        assertThrows(ResponseStatusException.class,
            () -> service.createForMerchant(10045L, 3L, new SettlementInquiryCreateRequest("SUPPLEMENT", null, "내용")));
        assertThrows(ResponseStatusException.class,
            () -> service.createForMerchant(10045L, 3L, new SettlementInquiryCreateRequest("DELAY", null, "   ")));
        assertThrows(ResponseStatusException.class,
            () -> service.createForMerchant(10045L, 3L, new SettlementInquiryCreateRequest("DELAY", null, "가".repeat(2001))));
        assertThrows(ResponseStatusException.class,
            () -> service.createForMerchant(10045L, 3L, new SettlementInquiryCreateRequest("DISPUTE", 999L, "남의 건")));
        verify(repository, never()).insert(anyString(), anyLong(), any(), any(), anyString(), anyString(), anyLong());
    }

    @Test
    void platformInquiryRecordsMerchantOfChosenItemAndBlocksOtherPlatform() {
        when(repository.platformExists(1015L)).thenReturn(true);
        when(repository.ownerOf(3468L)).thenReturn(Optional.of(new ItemOwner(10045L, 1015L)));
        when(repository.ownerOf(5000L)).thenReturn(Optional.of(new ItemOwner(10001L, 1001L)));
        when(repository.insert("PLATFORM", 1015L, 10045L, 3468L, "SUPPLEMENT", "증빙 첨부", 2L)).thenReturn(9L);
        when(repository.insert("PLATFORM", 1015L, null, null, "OTHER", "일반 문의", 2L)).thenReturn(10L);

        assertEquals(9L, service.createForPlatform(1015L, 2L, new SettlementInquiryCreateRequest("SUPPLEMENT", 3468L, "증빙 첨부")));
        assertEquals(10L, service.createForPlatform(1015L, 2L, new SettlementInquiryCreateRequest("OTHER", null, "일반 문의")));
        assertThrows(ResponseStatusException.class,
            () -> service.createForPlatform(1015L, 2L, new SettlementInquiryCreateRequest("AMOUNT", 5000L, "남의 플랫폼")));
        assertThrows(ResponseStatusException.class,
            () -> service.createForPlatform(null, 2L, new SettlementInquiryCreateRequest("AMOUNT", null, "내용")));
    }

    @Test
    void bankFilterAndAnswerRules() {
        assertThrows(ResponseStatusException.class, () -> service.listForBank("DROP", null, 0, 20));
        assertThrows(ResponseStatusException.class, () -> service.listForBank("OPEN", "BANK", 0, 20));
        service.listForBank("OPEN", null, 0, 20);
        verify(repository).findPage(new SettlementInquiryRepository.Filter(null, null, null, List.of("RECEIVED", "IN_REVIEW")), 0, 20);

        when(repository.statusOf(1L)).thenReturn(Optional.of("RECEIVED"));
        when(repository.statusOf(2L)).thenReturn(Optional.of("CLOSED"));
        when(repository.statusOf(3L)).thenReturn(Optional.empty());
        assertThrows(ResponseStatusException.class, () -> service.answer(1L, new SettlementInquiryAnswerRequest("ANSWERED", "  ")));
        assertThrows(ResponseStatusException.class, () -> service.answer(1L, new SettlementInquiryAnswerRequest("RECEIVED", null)));
        assertThrows(ResponseStatusException.class, () -> service.answer(2L, new SettlementInquiryAnswerRequest("IN_REVIEW", null)));
        assertThrows(ResponseStatusException.class, () -> service.answer(3L, new SettlementInquiryAnswerRequest("IN_REVIEW", null)));
        service.answer(1L, new SettlementInquiryAnswerRequest("ANSWERED", " 계약 수수료율 7%로 계산되었습니다. "));
        verify(repository).updateStatus(1L, "ANSWERED", "계약 수수료율 7%로 계산되었습니다.");
    }
}
