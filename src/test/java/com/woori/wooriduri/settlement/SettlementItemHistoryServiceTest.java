/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 정산 이벤트가 판정·계산·지급일·승인·지급 점검 보류·지급 완료 단계 이름과 상태로 바뀌는지 검증합니다.
 */
package com.woori.wooriduri.settlement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.woori.wooriduri.settlement.repository.SettlementItemHistoryRepository;
import com.woori.wooriduri.settlement.repository.SettlementItemHistoryRepository.Row;
import com.woori.wooriduri.settlement.service.SettlementItemHistoryService;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;

class SettlementItemHistoryServiceTest {
    @Test void eventsBecomeReadableSteps() {
        var repository = mock(SettlementItemHistoryRepository.class);
        var at = LocalDateTime.of(2026, 12, 5, 17, 0);
        when(repository.events(7L)).thenReturn(List.of(
            new Row("ELIGIBILITY_CHANGED", "{\"after\":{\"eligibility_status\":\"WAITING_USAGE\",\"eligibility_reason\":\"CONFIRM_DAYS_NOT_ELAPSED\"}}", at),
            new Row("AMOUNT_CALCULATED", "{\"after\":{\"seller_settlement_amount\":646749}}", at),
            new Row("APPROVAL_CHANGED", "{\"after\":{\"approval_status\":\"APPROVED\",\"approval_mode\":\"AUTO\"}}", at),
            new Row("PAYOUT_CHECK_CHANGED", "{\"after\":{\"payout_status\":\"HELD\",\"reason_codes\":[\"RECIPIENT_ACCOUNT_INVALID\",\"PAYOUT_NOT_DUE\"]}}", at),
            new Row("PAYOUT_SUCCEEDED", "{\"amount\":113925,\"status\":\"SUCCEEDED\"}", at)));
        var events = new SettlementItemHistoryService(repository).history(7L).events();
        assertEquals("서비스 이용 대기", events.get(0).title());
        assertEquals("이용 완료 확인 대기", events.get(0).detail());
        assertEquals("판매자 정산액 646,749원", events.get(1).detail());
        assertEquals("자동 승인", events.get(2).title());
        assertEquals("HOLD", events.get(3).tone());
        assertEquals("받는 계좌 확인 안 됨 · 지급일 전", events.get(3).detail());
        assertEquals("113,925원이 입점사 계좌로 들어갔습니다.", events.get(4).detail());
    }
}
