/**
 * 담당자: 최종관
 * 날짜: 2026-12-05
 * 기능: 실제 MySQL에서 판매자 항목이 확인 필요 → 진행 중 → 끝남 순으로 나오고, 사유가 한국어이며 정산 전 항목은 거래 금액이 오는지 읽기만 하여 검증합니다.
 */
package com.woori.wooriduri.settlement;

import static org.junit.jupiter.api.Assertions.*;

import com.woori.wooriduri.settlement.service.SettlementOperationService;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class SettlementItemOrderTest {
    private static final List<String> ORDER = List.of("HELD", "IN_PROGRESS", "DONE");

    @Autowired SettlementOperationService service;

    @Test void heldFirstThenInProgressThenDone() {
        var requests = service.requests(null, null, null, null, 0, 20);
        for (var request : requests.items()) {
            var items = service.items(Long.parseLong(request.requestId()), 0, 100).items();
            for (int k = 1; k < items.size(); k++) {
                int before = ORDER.indexOf(items.get(k - 1).itemGroup());
                int now = ORDER.indexOf(items.get(k).itemGroup());
                assertTrue(before >= 0 && now >= 0 && before <= now, "요청 " + request.requestId() + " 순서");
            }
            for (var item : items) {
                if (item.reason() != null) assertFalse(item.reason().matches(".*[A-Z]{3,}_[A-Z_]+.*"), "코드 그대로: " + item.reason());
                if (item.sellerSettlementAmount() == null) assertNotNull(item.orderAmount(), "정산 전 거래 금액 " + item.itemId());
                else assertNull(item.orderAmount());
            }
        }
    }
}
