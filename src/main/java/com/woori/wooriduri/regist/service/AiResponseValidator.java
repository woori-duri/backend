/**
 * 담당자: kimsua
 * 날짜: 2026-11-29
 * 기능: AI 초안의 확정 근거와 미확정 사유 및 JSON 구조를 검증합니다.
 */
package com.woori.wooriduri.regist.service;

import com.woori.wooriduri.regist.config.GeminiProperties;
import com.woori.wooriduri.regist.dto.AiTemplateResponse;
import com.woori.wooriduri.regist.exception.GenerationException;
import com.woori.wooriduri.regist.entity.Law;
import org.springframework.stereotype.Component;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import java.time.LocalDate;
import java.time.MonthDay;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Component
public class AiResponseValidator {
    private final ObjectMapper mapper = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final TemplateSchema schema;
    private final GeminiProperties properties;
    public AiResponseValidator(TemplateSchema schema, GeminiProperties properties) {
        this.schema = schema; this.properties = properties;
    }
    /**
     * 담당자: kimsua
     * 날짜: 2026-11-29
     * 기능: 미확정 초안을 허용하고 근거 없는 정산값과 잘못된 법령 참조를 차단합니다.
     */
    public AiTemplateResponse validate(String json, List<Law> laws, String industryCode) {
        try {
            JsonNode root = mapper.readTree(json);
            check(root != null);
            structure(root, schema.get());
            Map<Long, Law> allowed = laws.stream().collect(Collectors.toMap(Law::getLawId, Function.identity()));
            Map<Long, Set<String>> used = new LinkedHashMap<>();
            bases(root, "", allowed, used);
            var recipients = root.get("recipients");
            Set<String> options = strings(recipients.get("options"));
            check(Set.of("MERCHANT", "PLATFORM").containsAll(options));
            check(options.containsAll(strings(recipients.get("selected"))));
            if (recipients.get("selected").isEmpty()) pending(recipients);
            else legalValue(recipients);
            if (recipients.has("option_details")) {
                Set<String> detailed = new HashSet<>();
                for (var detail : recipients.get("option_details")) {
                    check(options.contains(detail.path("code").asText()));
                    check(detailed.add(detail.path("code").asText()));
                    check(detail.path("code").asText().equals(detail.path("execution_owner_type").asText()));
                }
            }
            var fee = root.get("fee_policy");
            boolean pendingFee = fee.get("rate").isNull() || fee.get("min").isNull() || fee.get("max").isNull();
            if (pendingFee) {
                check(fee.get("rate").isNull() && fee.get("min").isNull() && fee.get("max").isNull());
                pending(fee);
            } else {
                legalValue(fee);
                check(fee.get("min").decimalValue().compareTo(fee.get("rate").decimalValue()) <= 0);
                check(fee.get("rate").decimalValue().compareTo(fee.get("max").decimalValue()) <= 0);
            }
            var confirm = root.get("confirm_rule");
            boolean pendingConfirm = confirm.get("source").isNull() || confirm.get("event").isNull()
                    || confirm.get("delay_days").isNull();
            if (pendingConfirm) {
                check(confirm.get("source").isNull() && confirm.get("event").isNull()
                        && confirm.get("delay_days").isNull());
                pending(confirm);
            } else {
                legalValue(confirm);
                String event = confirm.get("event").asText();
                if ("PG".equals(confirm.get("source").asText())) check("PAYMENT_APPROVED".equals(event));
                else check(properties.getPlatformEvents().getOrDefault(industryCode, List.of()).contains(event));
                days(confirm.get("delay_days"));
            }
            var cycle = root.get("settlement_cycle");
            check(cycle.get("payout_days").isNull() == cycle.get("day_type").isNull());
            if (cycle.get("payout_days").isNull()) pending(cycle);
            else {
                legalValue(cycle);
                days(cycle.get("payout_days"));
            }
            var refund = root.get("refund_policy");
            check(refund.get("refund_deadline_days").isNull() == refund.get("day_type").isNull());
            if (refund.get("refund_deadline_days").isNull()) pending(refund);
            else {
                legalValue(refund);
                days(refund.get("refund_deadline_days"));
            }
            if (refund.get("groups").isEmpty()) pending(refund);
            Set<String> groupKeys = new HashSet<>(), ruleIds = new HashSet<>();
            for (var group : refund.get("groups")) {
                check(groupKeys.add(group.get("group_key").asText()));
                check(!group.get("conditions").isEmpty());
                for (var rule : group.get("conditions")) {
                    legalValue(rule);
                    check(ruleIds.add(rule.get("rule_id").asText()));
                    // All refund conditions, including partial refund standards, require review.
                    check(rule.get("basis").get("needs_review").asBoolean());
                }
            }
            Set<String> keys = new HashSet<>();
            for (var field : root.get("custom_fields")) {
                check(keys.add(field.get("key").asText()));
                custom(field);
            }
            Set<Long> referenced = new HashSet<>();
            var canonical = mapper.createArrayNode();
            for (var ref : root.get("law_refs")) {
                check(ref.get("law_id").canConvertToLong());
                long id = ref.get("law_id").longValue();
                Law law = allowed.get(id);
                check(law != null && referenced.add(id) && used.containsKey(id));
                check(law.getProvision().equals(ref.get("provision").asText()));
                check(law.getVersionLabel().equals(ref.get("version_label").asText()));
                ObjectNode actual = mapper.createObjectNode();
                actual.put("law_id", id).put("provision", law.getProvision()).put("version_label", law.getVersionLabel());
                var paths = actual.putArray("field_paths");
                used.get(id).forEach(paths::add);
                canonical.add(actual);
            }
            check(referenced.equals(used.keySet()));
            return new AiTemplateResponse(root.get("recipients"), fee, confirm, root.get("settlement_cycle"),
                    refund, root.get("custom_fields"), canonical);
        } catch (GenerationException e) { throw e;
        } catch (RuntimeException e) { throw GenerationException.invalid(); }
    }
    /**
     * 담당자: kimsua
     * 날짜: 2026-11-26
     * 기능: 템플릿의 근거 유형과 법령 식별자를 검사하고 참조 위치를 수집합니다.
     */
    private void bases(JsonNode node, String path, Map<Long, Law> allowed, Map<Long, Set<String>> used) {
        if (node.isObject()) {
            if (node.has("basis")) {
                var basis = node.get("basis");
                String origin = basis.get("origin").asText();
                boolean legal = Set.of("LAW_REQUIREMENT", "DISPUTE_STANDARD").contains(origin);
                if (legal) check(!basis.get("law_ids").isEmpty());
                else check(basis.get("needs_review").asBoolean());
                for (var id : basis.get("law_ids")) {
                    check(id.canConvertToLong() && allowed.containsKey(id.longValue()));
                    used.computeIfAbsent(id.longValue(), key -> new LinkedHashSet<>()).add(path);
                }
            }
            for (var entry : node.properties()) {
                if (!Set.of("basis", "law_refs").contains(entry.getKey()))
                    bases(entry.getValue(), path.isEmpty() ? entry.getKey() : path + "." + entry.getKey(), allowed, used);
            }
        } else if (node.isArray()) {
            for (int i = 0; i < node.size(); i++) bases(node.get(i), path + "." + i, allowed, used);
        }
    }
    /**
     * 담당자: kimsua
     * 날짜: 2026-11-26
     * 기능: 사용자 정의 필드의 자료형과 선택 항목 및 날짜 범위를 검증합니다.
     */
    private void custom(JsonNode field) {
        var value = field.get("value");
        String format = field.get("format").asText();
        check(Set.of("text", "number", "boolean", "date", "date_range", "select").contains(format));
        if (value.isNull()) { pending(field); return; }
        switch (format) {
            case "text" -> check(value.isString());
            case "number" -> check(value.isNumber());
            case "boolean" -> check(value.isBoolean());
            case "date" -> { check(value.isString()); LocalDate.parse(value.asText()); }
            case "date_range" -> {
                check(value.isObject() && value.size() == 2);
                check(value.path("start").isString() && value.path("end").isString());
                String start = value.get("start").asText(), end = value.get("end").asText();
                if (start.length() == 5 && end.length() == 5) {
                    MonthDay.parse("--" + start); MonthDay.parse("--" + end);
                } else check(!LocalDate.parse(start).isAfter(LocalDate.parse(end)));
            }
            case "select" -> {
                check(value.isString() && field.path("options").isArray());
                check(strings(field.get("options")).contains(value.asText()));
            }
            default -> throw GenerationException.invalid();
        }
        if (field.get("required").asBoolean() && value.isString()) check(!value.asText().isBlank());
    }
    /**
     * 담당자: kimsua
     * 날짜: 2026-11-29
     * 기능: 미확정 항목의 확인 사유와 검토 표시 및 법령 미참조 상태를 검사합니다.
     */
    private void pending(JsonNode node) {
        check(node.get("basis").get("needs_review").asBoolean());
        var basis = node.get("basis");
        check("UNVERIFIED".equals(basis.get("origin").asText()));
        check(basis.get("law_ids").isEmpty());
        String reason = basis.get("reason").asText();
        check(reason.contains("계약 정보 필요") || reason.contains("법령 근거 확인 필요"));
    }
    /**
     * 담당자: kimsua
     * 날짜: 2026-11-29
     * 기능: 확정된 정산값에 법령 또는 분쟁기준의 참조 근거가 있는지 검사합니다.
     */
    private void legalValue(JsonNode node) {
        var basis = node.get("basis");
        check(Set.of("LAW_REQUIREMENT", "DISPUTE_STANDARD").contains(basis.get("origin").asText()));
        check(!basis.get("law_ids").isEmpty());
    }
    private void days(JsonNode node) { check(node.isIntegralNumber() && node.canConvertToInt()
            && node.intValue() >= 0 && node.intValue() <= properties.getMaxDays()); }
    private Set<String> strings(JsonNode array) {
        Set<String> values = new HashSet<>();
        for (var value : array) { check(value.isString()); check(values.add(value.asText())); }
        return values;
    }
    /** Validates the closed, resolved schema subset shipped with this application. */
    /**
     * 담당자: kimsua
     * 날짜: 2026-11-26
     * 기능: 응답의 필수 필드와 허용 속성 및 JSON 스키마 제약을 검증합니다.
     */
    private void structure(JsonNode value, JsonNode spec) {
        var types = spec.path("type");
        if (types.isString()) check(type(value, types.asText()));
        else if (types.isArray()) { boolean match = false; for (var t : types) match |= type(value, t.asText()); check(match); }
        if (spec.has("enum")) { boolean match = false; for (var item : spec.get("enum")) match |= item.equals(value); check(match); }
        if (value.isNull()) return;
        if (value.isObject() && spec.has("properties")) {
            var props = spec.get("properties");
            for (var required : spec.path("required")) check(value.has(required.asText()));
            for (var entry : value.properties()) {
                check(props.has(entry.getKey()));
                structure(entry.getValue(), props.get(entry.getKey()));
            }
        }
        if (value.isArray() && spec.has("items")) {
            Set<JsonNode> distinct = new HashSet<>();
            for (var item : value) {
                structure(item, spec.get("items"));
                if (spec.path("uniqueItems").asBoolean(false)) check(distinct.add(item));
            }
        }
        if (value.isNumber()) {
            if (spec.has("minimum")) check(value.decimalValue().compareTo(spec.get("minimum").decimalValue()) >= 0);
            if (spec.has("maximum")) check(value.decimalValue().compareTo(spec.get("maximum").decimalValue()) <= 0);
        }
        if (value.isString()) {
            check(!value.asText().isBlank());
            if (spec.has("minLength")) check(value.asText().length() >= spec.get("minLength").intValue());
            if (spec.has("maxLength")) check(value.asText().length() <= spec.get("maxLength").intValue());
        }
    }
    private boolean type(JsonNode n, String t) {
        return switch (t) {
            case "object" -> n.isObject(); case "array" -> n.isArray(); case "string" -> n.isString();
            case "number" -> n.isNumber(); case "integer" -> n.isIntegralNumber();
            case "boolean" -> n.isBoolean(); case "null" -> n.isNull(); default -> false;
        };
    }
    private void check(boolean valid) { if (!valid) throw GenerationException.invalid(); }
}
