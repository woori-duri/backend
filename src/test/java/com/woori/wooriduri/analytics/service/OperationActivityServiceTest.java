/**
 * 담당자: 최종관
 * 날짜: 2026-12-07
 * 기능: 실시간 처리 로그 집계가 처리 항목을 한국어 이름·구분·금액으로 바꾸고, 한 DB 조회가 실패해도 나머지 항목은 돌려주는지 검증합니다.
 */
package com.woori.wooriduri.analytics.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.woori.wooriduri.analytics.dto.OperationActivityResponse.Metric;
import com.woori.wooriduri.analytics.repository.OperationActivityRepository;
import com.woori.wooriduri.analytics.repository.OperationActivityRepository.Row;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

class OperationActivityServiceTest {
    private final OperationActivityRepository repository = mock(OperationActivityRepository.class);
    private final OperationActivityService service = new OperationActivityService(repository);

    @Test
    void labelsEachProcessedItemWithGroupAndAmount() {
        when(repository.interfaceMessages()).thenReturn(List.of(new Row("IN:PG_PAYMENT", null, 12, null)));
        when(repository.deposits()).thenReturn(List.of(new Row("DEPOSIT", "모의 재원 누리항공", 2, new BigDecimal("330000"))));
        when(repository.transfers()).thenReturn(List.of(new Row("MERCHANT", null, 3, new BigDecimal("306900"))));
        when(repository.refunds()).thenReturn(List.of(new Row("COMPLETED", null, 1, new BigDecimal("50000"))));
        when(repository.settlementEvents()).thenReturn(List.of(new Row("NEW_EVENT", null, 4, null)));

        Map<String, Metric> metrics = byKey(service.snapshot().metrics());

        Metric payment = metrics.get("message:IN:PG_PAYMENT");
        assertEquals("수집", payment.group());
        assertEquals("PG 결제 수집", payment.label());
        assertNull(payment.amount());
        Metric deposit = metrics.get("deposit:DEPOSIT:모의 재원 누리항공");
        assertEquals("누리항공 PG 송금 입금 반영(대사 전)", deposit.label());
        assertEquals("330000", deposit.amount());
        assertEquals("입점사 계좌로 송금", metrics.get("transfer:MERCHANT").label());
        assertEquals("고객 환불 완료", metrics.get("refund:COMPLETED").label());
        // 이름표가 없는 새 종류도 빠뜨리지 않고 원래 값으로 보여 줍니다.
        assertEquals("NEW_EVENT", metrics.get("event:NEW_EVENT").label());
    }

    @Test
    void keepsOtherMetricsWhenOneDatabaseQueryFails() {
        when(repository.pgOutbox()).thenThrow(new DataAccessResourceFailureException("pg down"));
        when(repository.pgFund()).thenThrow(new DataAccessResourceFailureException("pg down"));
        when(repository.transfers()).thenReturn(List.of(new Row("PLATFORM", null, 1, new BigDecimal("23100"))));

        Map<String, Metric> metrics = byKey(service.snapshot().metrics());

        assertTrue(metrics.keySet().stream().noneMatch(key -> key.startsWith("pg-")));
        assertEquals("23100", metrics.get("transfer:PLATFORM").amount());
    }

    private static Map<String, Metric> byKey(List<Metric> metrics) {
        return metrics.stream().collect(Collectors.toMap(Metric::key, m -> m));
    }
}
