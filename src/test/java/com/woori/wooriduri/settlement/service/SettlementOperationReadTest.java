/**
 * 담당자: 김다윤
 * 날짜: 2026-12-02
 * 기능: 실제 은행 DB에서 정산 요청과 판매자 항목 조회 SQL을 확인합니다.
 */
package com.woori.wooriduri.settlement.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class SettlementOperationReadTest {
    @Autowired SettlementOperationService service;

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-02
     * 기능: 요청 목록과 첫 요청의 항목 조회가 현재 스키마에서 실행되는지 확인합니다.
     */
    @Test
    void readsRequestsAndItems() {
        var requests = service.requests(null, null, null, null, 0, 1);
        assertNotNull(requests);
        assertEquals(1, requests.size());
        var searched = service.requests(" 조회 결과가 없는 플랫폼 ", null, null, null, 0, 1);
        assertNotNull(searched);
        if (!requests.items().isEmpty()) {
            var first = requests.items().getFirst();
            var byName = service.requests(first.platformName(), null, null, null, 0, 1);
            assertTrue(byName.total() >= 1);
            var items = service.items(Long.parseLong(first.requestId()), 0, 1);
            assertNotNull(items);
            assertEquals(1, items.size());
        }
    }
}
