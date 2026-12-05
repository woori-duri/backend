/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 정산 이벤트 기록을 담당자가 읽을 수 있는 한국어 처리 단계(판정·계산·지급일·승인·점검·송금)로 바꿉니다.
 */
package com.woori.wooriduri.settlement.service;

import com.woori.wooriduri.settlement.dto.SettlementItemHistoryResponse;
import com.woori.wooriduri.settlement.dto.SettlementItemHistoryResponse.Event;
import com.woori.wooriduri.settlement.repository.SettlementItemHistoryRepository;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
public class SettlementItemHistoryService {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Map<String, String> REASONS = Map.of(
        "RECIPIENT_ACCOUNT_INVALID", "받는 계좌 확인 안 됨",
        "PAYOUT_NOT_DUE", "지급일 전",
        "SERVICE_NOT_COMPLETED", "서비스 이용 전",
        "CONFIRM_DAYS_NOT_ELAPSED", "이용 완료 확인 대기",
        "APPROVED_CONTRACT_NOT_FOUND", "승인된 계약을 찾지 못함",
        "PARTICIPANT_NOT_ACTIVE", "거래가 정지된 업체",
        "FUND_INSUFFICIENT", "재원 부족");

    private final SettlementItemHistoryRepository repository;

    public SettlementItemHistoryService(SettlementItemHistoryRepository repository) {
        this.repository = repository;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-06
     * 기능: 항목의 이벤트를 시간순으로 읽어 단계 이름·설명·상태(정상·보류·대기)를 붙여 돌려줍니다.
     */
    public SettlementItemHistoryResponse history(long itemId) {
        var events = new ArrayList<Event>();
        for (var row : repository.events(itemId)) {
            JsonNode evidence = parse(row.evidence());
            JsonNode after = evidence.has("after") ? evidence.path("after") : evidence;
            events.add(describe(row.type(), after, row));
        }
        return new SettlementItemHistoryResponse(itemId, events);
    }

    private static Event describe(String type, JsonNode after, SettlementItemHistoryRepository.Row row) {
        return switch (type) {
            case "ITEM_CREATED" -> new Event(type, "정산 항목 생성", "대외계에서 받은 거래로 판매자 정산 항목을 만들었습니다.", "DONE", row.at());
            case "ELIGIBILITY_CHANGED" -> switch (after.path("eligibility_status").asText()) {
                case "ELIGIBLE" -> new Event(type, "정산 대상 확정", "서비스 이용 완료가 확인되었습니다.", "DONE", row.at());
                case "WAITING_USAGE" -> new Event(type, "서비스 이용 대기", reason(after.path("eligibility_reason").asText()), "INFO", row.at());
                case "HELD" -> new Event(type, "정산 대상 보류", reason(after.path("eligibility_reason").asText()), "HOLD", row.at());
                default -> new Event(type, "정산 대상 판정", after.path("eligibility_status").asText(), "INFO", row.at());
            };
            case "AMOUNT_CALCULATED" -> new Event(type, "정산 금액 계산",
                "판매자 정산액 " + won(after.path("seller_settlement_amount")), "DONE", row.at());
            case "PAYOUT_SCHEDULED" -> new Event(type, "지급일 확정", after.path("scheduled_payout_date").asText(), "DONE", row.at());
            case "APPROVAL_CHANGED" -> "APPROVED".equals(after.path("approval_status").asText())
                ? new Event(type, "AUTO".equals(after.path("approval_mode").asText()) ? "자동 승인" : "승인", "지급 대상으로 승인되었습니다.", "DONE", row.at())
                : new Event(type, "승인 보류", reason(after.path("reason").asText()), "HOLD", row.at());
            case "PAYOUT_CHECK_CHANGED" -> check(type, after, row);
            case "PAYOUT_INSTRUCTED" -> new Event(type, "송금 지시", "계정계에 " + won(after.path("amount")) + " 송금을 요청했습니다.", "DONE", row.at());
            case "PAYOUT_SUCCEEDED" -> new Event(type, "지급 완료", won(after.path("amount")) + "이 입점사 계좌로 들어갔습니다.", "DONE", row.at());
            default -> new Event(type, type, "", "INFO", row.at());
        };
    }

    private static Event check(String type, JsonNode after, SettlementItemHistoryRepository.Row row) {
        String reasons = StreamSupport.stream(after.path("reason_codes").spliterator(), false)
            .map(JsonNode::asText).map(SettlementItemHistoryService::reason).collect(Collectors.joining(" · "));
        return switch (after.path("payout_status").asText()) {
            case "HELD" -> new Event(type, "지급 점검 보류", reasons, "HOLD", row.at());
            case "WAITING" -> new Event(type, "지급 점검 · 대기", reasons, "INFO", row.at());
            case "PAYABLE" -> new Event(type, "지급 점검 통과", "송금할 수 있습니다.", "DONE", row.at());
            case "EXCLUDED" -> new Event(type, "지급 점검 종료", "이미 처리된 지급입니다.", "DONE", row.at());
            default -> new Event(type, "지급 점검", reasons, "INFO", row.at());
        };
    }

    private static String reason(String code) {
        if (code == null || code.isBlank() || "null".equals(code)) return "";
        return REASONS.entrySet().stream().filter(e -> code.startsWith(e.getKey())).map(Map.Entry::getValue)
            .findFirst().orElse(code);
    }

    private static String won(JsonNode amount) {
        if (amount.isMissingNode() || amount.isNull()) return "-";
        return String.format("%,d원", new BigDecimal(amount.asText()).longValue());
    }

    private static JsonNode parse(String json) {
        try {
            return JSON.readTree(json == null ? "{}" : json);
        } catch (RuntimeException e) {
            return JSON.createObjectNode();
        }
    }
}
