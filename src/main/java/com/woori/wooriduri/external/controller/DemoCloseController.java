/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 정산 운영 화면의 단계별 버튼이 PG 마감, 대외계 수집, 정산, 지급을 날짜 순서대로 즉시 실행하도록 받고 진행 상태와 날짜별 입금, 날짜별 지급 처리 구간을 돌려줍니다.
 */
package com.woori.wooriduri.external.controller;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;

import com.woori.wooriduri.external.dto.DemoDayRequest;
import com.woori.wooriduri.external.dto.DemoDepositResponse;
import com.woori.wooriduri.external.dto.DemoPayoutResponse;
import com.woori.wooriduri.external.dto.DemoPayoutWindowResponse;
import com.woori.wooriduri.external.dto.DemoProgressResponse;
import com.woori.wooriduri.external.dto.DemoSettleResponse;
import com.woori.wooriduri.external.dto.DemoStartRequest;
import com.woori.wooriduri.external.dto.ExternalCollectRequest;
import com.woori.wooriduri.external.dto.ExternalCollectResponse;
import com.woori.wooriduri.external.dto.ExternalErrorResponse;
import com.woori.wooriduri.external.dto.PgCloseBatchResponse;
import com.woori.wooriduri.external.dto.PgCloseRequest;
import com.woori.wooriduri.external.dto.PgCloseResponse;
import com.woori.wooriduri.external.service.DemoDepositService;
import com.woori.wooriduri.external.service.DemoFlowService;
import com.woori.wooriduri.external.service.DemoFlowService.Step;
import com.woori.wooriduri.external.service.DemoRuleException;
import com.woori.wooriduri.external.service.DemoSettlementService;
import com.woori.wooriduri.external.service.ExternalDailyImportService;
import com.woori.wooriduri.external.service.ExternalJobBusyException;
import com.woori.wooriduri.external.service.MockPgSettlementService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 심사 시연에서 마감 시각을 기다리지 않도록 스케줄과 같은 서비스 메서드를 버튼으로 호출한다.
 */
@RestController
@RequestMapping("/api/demo")
public class DemoCloseController {
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Seoul");

    private final MockPgSettlementService mockPg;
    private final ExternalDailyImportService daily;
    private final DemoFlowService flow;
    private final DemoDepositService deposits;
    private final DemoSettlementService settlement;

    public DemoCloseController(MockPgSettlementService mockPg, ExternalDailyImportService daily, DemoFlowService flow,
            DemoDepositService deposits, DemoSettlementService settlement) {
        this.mockPg = mockPg;
        this.daily = daily;
        this.flow = flow;
        this.deposits = deposits;
        this.settlement = settlement;
    }

    /** 화면은 새로고침해도 이 응답으로 완료 표시와 다음에 켤 버튼을 정한다. */
    @GetMapping("/progress")
    public DemoProgressResponse progress() {
        return flow.progress();
    }

    /** date는 입금한 날이 아니라 고객이 결제한 날이다. */
    /** 고른 날짜의 지급 처리 구간. 화면은 이 구간으로 그날 지급·환불 건만 조회한다. */
    @GetMapping("/payout-window")
    public DemoPayoutWindowResponse payoutWindow(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return flow.payoutWindow(date);
    }

    @GetMapping("/deposits")
    public DemoDepositResponse deposits(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return deposits.find(date);
    }

    @PostMapping("/start")
    public DemoProgressResponse start(@RequestBody DemoStartRequest request) {
        if (request == null || request.date() == null) {
            throw new InvalidDemoRequest("정산을 시작할 날짜(date)를 입력해 주세요.");
        }
        return flow.start(request.date());
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-02
     * 기능: 지정한 결제일을 모의 PG가 가맹점별로 마감·송금하게 하고 배치별 결과를 돌려줍니다.
     */
    @PostMapping("/pg-close")
    public PgCloseResponse closePg(@RequestBody PgCloseRequest request) {
        if (request == null || request.date() == null) {
            throw new InvalidDemoRequest("마감할 결제일(date)을 입력해 주세요.");
        }
        // 잔액 부족으로 남은 배치가 있으면 완료로 기록하지 않아 다시 실행할 수 있다.
        var result = flow.run(request.date(), Step.PG_CLOSE, () -> mockPg.settle(request.date()),
            closed -> closed.insufficient() == 0);
        var items = result.items().stream()
            .map(item -> new PgCloseBatchResponse(item.batchId(), item.platformCode(), item.payments(),
                item.amount().toPlainString()))
            .toList();
        return new PgCloseResponse(request.date(), result.batches(), result.payments(),
            result.amount().toPlainString(), result.insufficient(), items);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-02
     * 기능: 지정한 기준 시각(없으면 현재 한국 시간)으로 대외계 마감 수집을 실행하고 단계별 결과를 돌려줍니다.
     */
    @PostMapping("/external-collect")
    public ExternalCollectResponse collect(@RequestBody(required = false) ExternalCollectRequest request) {
        LocalDateTime asOf = request == null || request.asOf() == null
            ? LocalDateTime.now(BUSINESS_ZONE).withNano(0) : request.asOf();
        // 하루치 수집은 다음 날 00:00 기준이다. 다른 시각은 순서 오류로 거절된다.
        LocalDate day = asOf.toLocalTime().equals(LocalTime.MIDNIGHT) ? asOf.toLocalDate().minusDays(1) : null;
        return flow.run(day, Step.COLLECT, () -> daily.collect(asOf),
            collected -> collected.steps().stream().allMatch(step -> "OK".equals(step.status())));
    }

    /** 금액 계산과 자동 승인까지만 한다. 송금은 지급 버튼에서 한다. */
    @PostMapping("/settle")
    public DemoSettleResponse settle(@RequestBody DemoDayRequest request) {
        LocalDate date = requireDate(request);
        return flow.run(date, Step.SETTLE, () -> settlement.settle(date), settled -> true);
    }

    @PostMapping("/payout")
    public DemoPayoutResponse payout(@RequestBody DemoDayRequest request) {
        LocalDate date = requireDate(request);
        return flow.run(date, Step.PAYOUT, () -> settlement.pay(date), paid -> true);
    }

    private static LocalDate requireDate(DemoDayRequest request) {
        if (request == null || request.date() == null) {
            throw new InvalidDemoRequest("날짜(date)를 입력해 주세요.");
        }
        return request.date();
    }

    @ExceptionHandler(ExternalJobBusyException.class)
    ResponseEntity<ExternalErrorResponse> busy(ExternalJobBusyException exception) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
            .body(new ExternalErrorResponse("ALREADY_RUNNING", exception.getMessage()));
    }

    @ExceptionHandler(DemoRuleException.class)
    ResponseEntity<ExternalErrorResponse> rejected(DemoRuleException exception) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
            .body(new ExternalErrorResponse(exception.code(), exception.getMessage()));
    }

    @ExceptionHandler(InvalidDemoRequest.class)
    ResponseEntity<ExternalErrorResponse> badRequest(InvalidDemoRequest exception) {
        return ResponseEntity.badRequest().body(new ExternalErrorResponse("INVALID_REQUEST", exception.getMessage()));
    }

    /** 이 컨트롤러가 직접 만든 입력 오류만 400으로 돌려준다. 다른 예외의 내부 메시지는 응답에 싣지 않는다. */
    static final class InvalidDemoRequest extends RuntimeException {
        InvalidDemoRequest(String message) {
            super(message);
        }
    }
}
