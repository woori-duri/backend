/**
 * 담당자: 최종관
 * 날짜: 2026-12-05
 * 기능: 문제 유형별 건수와 유형별 목록 조회 요청의 유형·페이지 값을 검사합니다.
 */
package com.woori.wooriduri.settlement.service;

import com.woori.wooriduri.settlement.dto.SettlementIssueListResponse;
import com.woori.wooriduri.settlement.dto.SettlementIssueSummaryResponse;
import com.woori.wooriduri.settlement.repository.SettlementIssueRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class SettlementIssueService {
    private final SettlementIssueRepository repository;

    public SettlementIssueService(SettlementIssueRepository repository) {
        this.repository = repository;
    }

    public SettlementIssueSummaryResponse summary() {
        return repository.countAll();
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-05
     * 기능: 알 수 없는 유형이나 범위를 벗어난 페이지는 400으로 막고, 유형별 해당 건 목록을 돌려줍니다.
     */
    public SettlementIssueListResponse list(String type, int page, int size) {
        if (type == null || !SettlementIssueRepository.supports(type))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "문제 유형을 확인해 주세요.");
        if (page < 0 || page > 100000 || size < 1 || size > 100)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "페이지 범위를 확인해 주세요.");
        return repository.findPage(type, page, size);
    }
}
