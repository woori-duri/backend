/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 문제 유형별 건수와 유형별 목록, 처리 시각 구간별 처리 결과, 환불 완료 전체 합계 조회 요청의 유형·페이지·구간 값을 검사합니다.
 */
package com.woori.wooriduri.settlement.service;

import com.woori.wooriduri.settlement.dto.SettlementProcessedResponse;
import com.woori.wooriduri.settlement.dto.SettlementRefundTotalResponse;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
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

    public SettlementRefundTotalResponse refundTotal() {
        return repository.refundTotal();
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-05
     * 기능: 알 수 없는 유형이나 범위를 벗어난 페이지는 400으로 막고, 유형별 해당 건 목록을 돌려줍니다.
     */
    public SettlementIssueListResponse list(String type, int page, int size) {
        return list(type, page, size, null, null);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-06
     * 기능: 구간(from·to, ISO 시각)을 주면 정상 지급·환불 완료를 그 구간에 처리된 건만 돌려줍니다. 한쪽만 주거나 순서가 틀리면 400입니다.
     */
    public SettlementIssueListResponse list(String type, int page, int size, String from, String to) {
        if (type == null || !SettlementIssueRepository.supports(type))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "문제 유형을 확인해 주세요.");
        if (page < 0 || page > 100000 || size < 1 || size > 100)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "페이지 범위를 확인해 주세요.");
        return repository.findPage(type, page, size, window(from, to, false));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-06
     * 기능: 구간 안에 끝난 판매자 지급과 고객 환불의 건수·금액을 돌려줍니다. 구간은 꼭 있어야 합니다.
     */
    public SettlementProcessedResponse processed(String from, String to) {
        return repository.processed(window(from, to, true));
    }

    private static SettlementIssueRepository.Window window(String from, String to, boolean required) {
        if (from == null && to == null && !required) return null;
        try {
            var start = LocalDateTime.ofInstant(Instant.parse(from), ZoneOffset.UTC);
            var end = LocalDateTime.ofInstant(Instant.parse(to), ZoneOffset.UTC);
            if (!start.isBefore(end) || start.plusDays(31).isBefore(end)) throw new IllegalArgumentException();
            return new SettlementIssueRepository.Window(start, end);
        } catch (RuntimeException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "조회 구간(from, to)을 확인해 주세요.");
        }
    }
}
