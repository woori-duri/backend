/**
 * 담당자: 김수아
 * 날짜: 2026-12-01
 * 기능: 여섯 업종의 수수료와 정산 기본값 및 법령 근거값 우선 적용을 검증합니다.
 */
package com.woori.wooriduri.regist.ai;

import com.woori.wooriduri.regist.dto.AiTemplateResponse;
import com.woori.wooriduri.regist.service.IndustryDraftDefaults;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import static org.junit.jupiter.api.Assertions.*;

class IndustryDraftDefaultsTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void appliesAgreedDefaultsIncludingRefundDeadline() {
        var industries = java.util.List.of("ACC", "DLV", "TRV", "PRF", "AIR", "PHM");
        var defaults = new IndustryDraftDefaults();

        industries.forEach((industryCode) -> {
            var draft = draft();
            defaults.apply(draft, industryCode);
            var fee = (ObjectNode) draft.fee_policy();
            assertTrue(fee.path("rate").isNumber(), industryCode);
            assertTrue(fee.path("min").isNumber(), industryCode);
            assertTrue(fee.path("max").isNumber(), industryCode);
            assertEquals("AI_RECOMMENDATION", fee.path("basis").path("origin").asText(), industryCode);
            assertEquals(true, fee.path("basis").path("needs_review").asBoolean(), industryCode);
            assertEquals(3, draft.refund_policy().path("refund_deadline_days").intValue(), industryCode);
            assertEquals("BUSINESS_DAY", draft.refund_policy().path("day_type").asText(), industryCode);
            assertEquals("AI_RECOMMENDATION", draft.refund_policy().path("basis").path("origin").asText(), industryCode);
            assertEquals("PG", draft.confirm_rule().path("source").asText(), industryCode);
            assertEquals("PAYMENT_APPROVED", draft.confirm_rule().path("event").asText(), industryCode);
            assertEquals("AI_RECOMMENDATION", draft.settlement_cycle().path("basis").path("origin").asText(), industryCode);
        });
    }

    @Test
    void usesExactSettlementDefaultsFromAgreedTable() {
        var expected = java.util.Map.of(
                "ACC", new String[]{"WEEKLY", "WEDNESDAY", "", "", "", ""},
                "AIR", new String[]{"AFTER_EVENT", "", "", "", "3", "BUSINESS_DAY"},
                "PHM", new String[]{"MONTHLY", "", "", "10", "", ""},
                "PRF", new String[]{"AFTER_EVENT", "", "", "", "4", "BUSINESS_DAY"},
                "TRV", new String[]{"AFTER_EVENT", "", "", "", "7", "BUSINESS_DAY"},
                "DLV", new String[]{"DAILY", "", "", "", "3", "BUSINESS_DAY"});
        expected.forEach((code, values) -> {
            var draft = draft();
            new IndustryDraftDefaults().apply(draft, code);
            var cycle = draft.settlement_cycle();
            assertEquals(values[0], cycle.path("frequency").asText(""), code);
            assertEquals(values[1], cycle.path("payout_weekday").asText(""), code);
            assertEquals(values[2], cycle.path("payout_week_offset").asText(""), code);
            assertEquals(values[3], cycle.path("payout_day_of_month").asText(""), code);
            assertEquals(values[4], cycle.path("payout_days").asText(""), code);
            assertEquals(values[5], cycle.path("day_type").asText(""), code);
        });
    }

    @Test
    void usesExactRecipientCandidatesAndLeavesRefundRowsEmpty() {
        var labels = java.util.Map.of(
                "ACC", "숙박업자", "AIR", "항공사", "PHM", "의약품 공급사",
                "PRF", "공연 주최사", "TRV", "여행사", "DLV", "음식점");
        labels.forEach((code, label) -> {
            var draft = draft();
            new IndustryDraftDefaults().apply(draft, code);
            var details = draft.recipients().path("option_details");
            assertEquals(2, details.size(), code);
            assertEquals("플랫폼", details.get(0).path("label").asText(), code);
            assertEquals(label, details.get(1).path("label").asText(), code);
            assertTrue(draft.refund_policy().path("groups").isMissingNode()
                    || draft.refund_policy().path("groups").isEmpty(), code);
        });
    }

    @Test
    void preservesLawBackedConfirmAndSettlement() {
        var draft = draft();
        ObjectNode confirm = (ObjectNode) draft.confirm_rule();
        confirm.put("source", "PLATFORM").put("event", "CHECKOUT");
        ((ObjectNode) confirm.path("basis")).put("origin", "LAW_REQUIREMENT").putArray("law_ids").add(1);
        ObjectNode cycle = (ObjectNode) draft.settlement_cycle();
        ((ObjectNode) cycle.path("basis")).put("origin", "LAW_REQUIREMENT").putArray("law_ids").add(1);
        new IndustryDraftDefaults().apply(draft, "ACC");
        assertEquals("PLATFORM", confirm.path("source").asText());
        assertEquals("CHECKOUT", confirm.path("event").asText());
        assertEquals("DAILY", cycle.path("frequency").asText());
    }

    @Test
    void usesExactFeeDefaultsFromAgreedTable() {
        var expected = java.util.Map.of(
                "DLV", new double[]{7.8, 2, 7.8},
                "ACC", new double[]{10, 9, 15.5},
                "TRV", new double[]{8, 2, 10},
                "PRF", new double[]{6.6, 5, 8.3},
                "AIR", new double[]{7, 0, 7},
                "PHM", new double[]{8, 2.2, 11});
        expected.forEach((industryCode, values) -> {
            var draft = draft();
            new IndustryDraftDefaults().apply(draft, industryCode);
            assertEquals(values[0], draft.fee_policy().path("rate").doubleValue(), industryCode);
            assertEquals(values[1], draft.fee_policy().path("min").doubleValue(), industryCode);
            assertEquals(values[2], draft.fee_policy().path("max").doubleValue(), industryCode);
        });
    }

    @Test
    void preservesLawBackedFee() {
        var draft = draft();
        ObjectNode fee = (ObjectNode) draft.fee_policy();
        fee.put("rate", 4).put("min", 1).put("max", 6);
        ((ObjectNode) fee.path("basis")).put("origin", "LAW_REQUIREMENT")
                .putArray("law_ids").add(1);
        new IndustryDraftDefaults().apply(draft, "ACC");
        assertEquals(4, fee.path("rate").doubleValue());
        assertEquals("LAW_REQUIREMENT", fee.path("basis").path("origin").asText());
    }

    @Test
    void preservesLawBackedRefundDeadline() {
        var draft = draft();
        ObjectNode refund = (ObjectNode) draft.refund_policy();
        refund.put("refund_deadline_days", 7).put("day_type", "CALENDAR_DAY");
        refund.putObject("basis").put("origin", "LAW_REQUIREMENT").putArray("law_ids").add(1);
        new IndustryDraftDefaults().apply(draft, "ACC");
        assertEquals(7, refund.path("refund_deadline_days").intValue());
        assertEquals("CALENDAR_DAY", refund.path("day_type").asText());
    }

    private AiTemplateResponse draft() {
        var recipients = mapper.createObjectNode();
        recipients.putArray("option_details");
        var fee = mapper.createObjectNode();
        fee.putNull("rate").putNull("min").putNull("max");
        fee.putObject("basis").putArray("law_ids");
        var confirm = mapper.createObjectNode();
        confirm.putNull("source").putNull("event");
        confirm.putObject("basis").putArray("law_ids");
        var cycle = mapper.createObjectNode();
        cycle.put("frequency", "DAILY").put("payout_days", 2).put("day_type", "BUSINESS_DAY");
        cycle.putObject("basis").putArray("law_ids");
        var refund = mapper.createObjectNode();
        refund.put("refund_deadline_days", 3).put("day_type", "BUSINESS_DAY");
        return new AiTemplateResponse(recipients, fee, confirm, cycle, refund,
                mapper.createArrayNode(), mapper.createArrayNode());
    }
}
