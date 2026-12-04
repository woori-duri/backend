/**
 * 담당자: 김수아
 * 날짜: 2026-12-01
 * 기능: 법령에 값이 없는 필수 항목에 업종별 검토용 기본값을 적용하고 환불 조건은 비워 둡니다.
 */
package com.woori.wooriduri.regist.service;

import com.woori.wooriduri.regist.dto.AiTemplateResponse;
import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;
import tools.jackson.databind.node.ObjectNode;
import java.util.Map;
import java.util.Set;

/** Review-only starting values. They are never presented as a legal or contracted rate. */
@Component
public class IndustryDraftDefaults {
    private record Fee(double rate, double min, double max, String source) { }
    private static final Map<String, Fee> FEE_DEFAULTS = Map.of(
            "DLV", new Fee(7.8, 2, 7.8, "배달앱 상생 중개이용료 공개 사례"),
            "ACC", new Fee(10, 9, 15.5, "국내 숙박앱 및 에어비앤비 공개 수수료 사례"),
            "TRV", new Fee(8, 2, 10, "여행 판매수수료 및 유통 채널 공개 사례"),
            "PRF", new Fee(6.6, 5, 8.3, "공연 예매처 및 위탁판매 공개 사례"),
            "AIR", new Fee(7, 0, 7, "항공권 판매수수료 및 여행사 커미션 공개 사례"),
            "PHM", new Fee(8, 2.2, 11, "의료 B2B몰 및 약국 판매 연계 공개 사례"));
    private record Schedule(String event, String frequency, String weekday, Integer weekOffset,
                            Integer dayOfMonth, Integer payoutDays, String dayType) { }
    private static final Map<String, Schedule> SCHEDULE_DEFAULTS = Map.of(
            "ACC", new Schedule("CHECKOUT", "WEEKLY", "WEDNESDAY", null, null, null, null),
            "AIR", new Schedule("FLIGHT_USED", "AFTER_EVENT", null, null, null, 3, "BUSINESS_DAY"),
            "PHM", new Schedule("DELIVERY_ACCEPTED", "MONTHLY", null, null, 10, null, null),
            "PRF", new Schedule("PERFORMANCE_END", "AFTER_EVENT", null, null, null, 4, "BUSINESS_DAY"),
            "TRV", new Schedule("TOUR_END", "AFTER_EVENT", null, null, null, 7, "BUSINESS_DAY"),
            "DLV", new Schedule("DELIVERED", "DAILY", null, null, null, 3, "BUSINESS_DAY"));

    /**
     * 담당자: 김수아
     * 날짜: 2026-12-01
     * 기능: 법령 근거가 없는 거래 확정 시점과 지급 일정에 업종별 검토용 기본값을 적용합니다.
     */
    public void applySettlement(AiTemplateResponse draft, String industryCode) {
        ObjectNode cycle = (ObjectNode) draft.settlement_cycle();
        ObjectNode confirm = (ObjectNode) draft.confirm_rule();
        Schedule fallback = SCHEDULE_DEFAULTS.get(industryCode);
        if (!hasLegalBasis(confirm)) {
            confirm.put("source", "PG").put("event", "PAYMENT_APPROVED").putNull("delay_days");
            markSuggestion(confirm, "프로젝트 기본값: PG 결제 승인. 플랫폼 거래완료 선택 시 "
                    + (fallback == null ? "거래완료 이벤트" : fallback.event()) + "를 검토합니다.");
        }
        if (hasLegalBasis(cycle)) return;
        if (fallback == null) return;
        cycle.put("frequency", fallback.frequency());
        putNullable(cycle, "payout_weekday", fallback.weekday());
        putNullable(cycle, "payout_week_offset", fallback.weekOffset());
        putNullable(cycle, "payout_day_of_month", fallback.dayOfMonth());
        cycle.putNull("settlement_event");
        putNullable(cycle, "payout_days", fallback.payoutDays());
        putNullable(cycle, "day_type", fallback.dayType());
        markSuggestion(cycle, "프로젝트 기본 지급 일정입니다. 계약과 영업일 기준을 확인해야 합니다.");
    }
    /**
     * 담당자: 김수아
     * 날짜: 2026-12-01
     * 기능: 법령 수수료율이 없으면 합의된 업종별 공개 사례 값을 검토용 제안으로 채웁니다.
     */
    public void apply(AiTemplateResponse draft, String industryCode) {
        ObjectNode recipients = (ObjectNode) draft.recipients();
        if (!Set.of("LAW_REQUIREMENT", "DISPUTE_STANDARD").contains(recipients.path("basis").path("origin").asText()) || recipients.path("basis").path("law_ids").isEmpty()) {
            String label = switch (industryCode) {
                case "ACC" -> "숙박업자";
                case "AIR" -> "항공사";
                case "PHM" -> "의약품 공급사";
                case "PRF" -> "공연 주최사";
                case "TRV" -> "여행사";
                case "DLV" -> "음식점";
                default -> "공급사";
            };
            var details = recipients.putArray("option_details");
            details.addObject().put("code", "PLATFORM").put("label", "플랫폼")
                    .put("execution_owner_type", "PLATFORM");
            details.addObject().put("code", "MERCHANT").put("label", label)
                    .put("execution_owner_type", "MERCHANT");
            markSuggestion(recipients, "프로젝트 기본값: 업종별 공급자 후보입니다.");
        }
        ObjectNode fee = (ObjectNode) draft.fee_policy();
        if (!hasLegalBasis(fee)) {
            Fee fallback = FEE_DEFAULTS.get(industryCode);
            if (fallback != null) {
                fee.put("rate", fallback.rate()).put("min", fallback.min()).put("max", fallback.max());
                markSuggestion(fee, "공개 사례 기반 검토값: " + fallback.source()
                        + ". 법정 요율이 아니며 플랫폼·품목·계약 조건을 확인해야 합니다.");
            }
        }

        applySettlement(draft, industryCode);

        ObjectNode refund = (ObjectNode) draft.refund_policy();
        if (!hasLegalBasis(refund)) {
            refund.put("refund_deadline_days", 3).put("day_type", "BUSINESS_DAY");
            markSuggestion(refund, "프로젝트 기본값: 소비자 환급 기한 3영업일. 거래 유형에 적용되는 법정 환급기한과 기산점을 확인해야 합니다.");
        }
    }

    private boolean hasLegalBasis(ObjectNode section) {
        JsonNode basis = section.path("basis");
        String origin = basis.path("origin").asText("");
        return ("LAW_REQUIREMENT".equals(origin) || "DISPUTE_STANDARD".equals(origin) || "LAW".equals(origin))
                && basis.path("law_ids").isArray() && !basis.path("law_ids").isEmpty();
    }

    private void markUnverified(ObjectNode section, String reason) {
        ObjectNode basis = section.withObject("basis");
        basis.put("origin", "UNVERIFIED").put("reason", reason).putArray("law_ids").removeAll();
        basis.put("needs_review", true);
    }

    private void markSuggestion(ObjectNode section, String reason) {
        ObjectNode basis = section.withObject("basis");
        basis.put("origin", "AI_RECOMMENDATION").put("reason", reason).put("needs_review", true);
        basis.putArray("law_ids");
    }

    private void putNullable(ObjectNode node, String field, String value) {
        if (value == null) node.putNull(field);
        else node.put(field, value);
    }

    private void putNullable(ObjectNode node, String field, Integer value) {
        if (value == null) node.putNull(field);
        else node.put(field, value);
    }

}
