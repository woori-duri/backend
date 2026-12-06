/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 지급 단계에서 돈이 은행에 들어오지 않고 판매자에게도 나가지 않은 환불 요청을 자동 승인합니다.
 */
package com.woori.wooriduri.settlement.service;

import com.woori.wooriduri.settlement.repository.SettlementRefundApprovalRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class SettlementRefundApprovalService {
    private static final Logger log = LoggerFactory.getLogger(SettlementRefundApprovalService.class);
    private final SettlementRefundApprovalRepository repository;

    public SettlementRefundApprovalService(SettlementRefundApprovalRepository repository) {
        this.repository = repository;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-06
     * 기능: 미입금·미지급 환불 요청을 승인하고 승인 건수를 돌려줍니다. 승인 후 고객 환불은 PG가 하고 결과는 대외계가 받습니다.
     */
    public int approveUnremitted() {
        int approved = repository.approveUnremitted();
        if (approved > 0) log.info("환불 자동 승인: {}건", approved);
        return approved;
    }
}
