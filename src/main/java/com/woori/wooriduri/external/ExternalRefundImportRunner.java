/**
 * 담당자: 최종관
 * 날짜: 2026-11-30
 * 기능: 실행 옵션이 켜지면 환불 전문을 한 번 수집하고 은행 회신을 모의 상대 DB에 전달합니다.
 */
package com.woori.wooriduri.external;

import com.woori.wooriduri.external.service.ExternalRefundDeliveryService;
import com.woori.wooriduri.external.service.ExternalRefundImportService;
import com.woori.wooriduri.external.service.MockPgCustomerRefundService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.woori.wooriduri.external.service.ExternalRefundReplyService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "app.external.refund-import.enabled", havingValue = "true")
public class ExternalRefundImportRunner implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(ExternalRefundImportRunner.class);
    private final ExternalRefundImportService service;

    private final ExternalRefundReplyService replies;

    private final ExternalRefundDeliveryService delivery;
    private final MockPgCustomerRefundService mockPg;
    private final boolean mockPgEnabled;

    public ExternalRefundImportRunner(ExternalRefundImportService service, ExternalRefundReplyService replies,
            ExternalRefundDeliveryService delivery, MockPgCustomerRefundService mockPg,
            @Value("${app.external.mock-pg-refund.enabled:false}") boolean mockPgEnabled) {
        this.service = service;
        this.replies = replies;
        this.delivery = delivery;
        this.mockPg = mockPg;
        this.mockPgEnabled = mockPgEnabled;
    }

    @Override
    public void run(ApplicationArguments args) {
        service.collectRequests();
        service.collectResults();
        // 수집 결과와 이미 완료된 계정계 반환을 기반으로 발신 대기 행을 만든다.
        replies.enqueue();
        var result = delivery.deliver();
        // 시연 옵션을 켠 경우에만 PG 역할을 모의 실행하고, 생성된 결과를 같은 실행에서 다시 수집한다.
        if (mockPgEnabled) {
            mockPg.generateResults();
            service.collectResults();
        }
        log.info("환불 회신 전달 완료. 수신 확인 {}, 재시도 {}", result.acknowledged(), result.retry());
    }
}
