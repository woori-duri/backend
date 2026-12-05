/**
 * 담당자: 김다윤
 * 날짜: 2026-12-05
 * 기능: 정산 상태 비교가 중복을 생략하고 재변경을 보존하며 허용 필드만 기록하는지 검증합니다.
 */
package com.woori.wooriduri.settlement.event;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

class SettlementEventRepositoryTest {
    private final JdbcTemplate bank = mock(JdbcTemplate.class);
    private final ObjectMapper json = new ObjectMapper();
    private final SettlementEventRepository events = new SettlementEventRepository(bank, json);

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-05
     * 기능: 최초 상태와 상태 복귀를 기록하고 JSON 키 순서가 달라도 같은 상태는 생략합니다.
     */
    @Test @SuppressWarnings({"rawtypes", "unchecked"})
    void recordsOnlyChangesIncludingReturnToPreviousState() {
        var a = json.readTree("{\"status\":\"WAITING\",\"reason\":\"FUND_WAITING_DATA\"}");
        var same = json.readTree("{\"reason\":\"FUND_WAITING_DATA\",\"status\":\"WAITING\"}");
        var b = json.readTree("{\"status\":\"PAYABLE\",\"reason\":null}");
        var stage = SettlementEventStage.PAYOUT_CHECK_CHANGED;
        events.recordChanges(stage, Map.of(), Map.of(7L, a));
        events.recordChanges(stage, Map.of(7L, a), Map.of(7L, same));
        events.recordChanges(stage, Map.of(7L, a), Map.of(7L, b));
        events.recordChanges(stage, Map.of(7L, b), Map.of(7L, a));
        ArgumentCaptor<List<Object[]>> rows = ArgumentCaptor.forClass((Class) List.class);
        verify(bank, times(3)).batchUpdate(anyString(), rows.capture());
        assertNull(rows.getAllValues().get(0).getFirst()[4]);
        assertEquals(b.toString(), rows.getAllValues().get(2).getFirst()[4]);
        assertEquals(a.toString(), rows.getAllValues().get(2).getFirst()[5]);
        assertEquals(3, rows.getAllValues().stream().map(r -> r.getFirst()[3]).distinct().count());
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-05
     * 기능: 개인정보·전체 스냅샷·재검사 시각이 변경 판정 필드에 들어가지 않도록 확인합니다.
     */
    @Test void excludesSensitiveAndVolatileFields() {
        for (var stage : SettlementEventStage.values()) {
            assertFalse(stage.fields.contains("account_number"));
            assertFalse(stage.fields.contains("input_snapshot"));
            assertFalse(stage.fields.contains("checked_at"));
            assertFalse(stage.extra.contains("checked_at"));
            assertTrue(stage.name().length() <= 40);
        }
    }
}
