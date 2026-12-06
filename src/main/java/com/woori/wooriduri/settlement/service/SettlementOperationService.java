/**
 * 담당자: 김다윤
 * 날짜: 2026-12-02
 * 기능: 정산 운영 조회 조건과 페이지 범위를 검증합니다.
 */
package com.woori.wooriduri.settlement.service;

import com.woori.wooriduri.settlement.dto.SettlementItemListResponse;
import com.woori.wooriduri.settlement.dto.SettlementOperationListResponse;
import com.woori.wooriduri.settlement.repository.SettlementOperationRepository;
import java.time.LocalDate;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class SettlementOperationService {
    private static final Set<String> REQUEST_STATUSES = Set.of("RECEIVED", "PROCESSING", "COMPLETED", "HELD");
    private final SettlementOperationRepository repository;

    public SettlementOperationService(SettlementOperationRepository repository) {
        this.repository = repository;
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-02
     * 기능: 허용된 필터로 정산 요청 목록과 진행 합계를 조회합니다.
     */
    public SettlementOperationListResponse requests(String platformName, String status,
            LocalDate from, LocalDate to, int page, int size) {
        validatePage(page, size);
        String name = platformName == null ? null : platformName.trim();
        if (name != null && name.length() > 100) badRequest("플랫폼 이름은 100자 이내로 입력해 주세요.");
        if (name != null && name.isEmpty()) name = null;
        if (status != null && !REQUEST_STATUSES.contains(status)) badRequest("정산 요청 상태를 확인해 주세요.");
        if (from != null && to != null && to.isBefore(from)) badRequest("조회 종료일을 확인해 주세요.");
        return repository.findRequests(name, status, from, to, page, size);
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-02
     * 기능: 요청 존재 여부를 확인한 후 판매자별 정산 항목을 조회합니다.
     */
    public SettlementItemListResponse items(long requestId, int page, int size) {
        validatePage(page, size);
        if (requestId <= 0) badRequest("정산 요청 ID를 확인해 주세요.");
        if (!repository.requestExists(requestId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "정산 요청을 찾을 수 없습니다.");
        }
        return repository.findItems(requestId, page, size);
    }

    private void validatePage(int page, int size) {
        if (page < 0 || page > 100000 || size < 1 || size > 100) {
            badRequest("페이지 범위를 확인해 주세요.");
        }
    }

    private void badRequest(String message) {
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
