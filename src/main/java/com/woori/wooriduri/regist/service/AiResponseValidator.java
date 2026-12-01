/**
 * 담당자: 김수아
 * 날짜: 2026-12-01
 * 기능: AI 응답을 검증하고 필수 기본값 적용 전 값과 근거 있는 환불 조건을 정규화합니다.
 */
package com.woori.wooriduri.regist.service;

import com.woori.wooriduri.regist.config.ClaudeProperties;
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
    private final ClaudeProperties properties;
    public AiResponseValidator(TemplateSchema schema, ClaudeProperties properties) {
        this.schema = schema; this.properties = properties;
    }
    /**
     * 담당자: 김수아
     * 날짜: 2026-12-01
     * 기능: 간결한 AI 초안의 법령 참조를 검증하고 필수 기본값 적용 전 값을 보존합니다.
     */
    public AiTemplateResponse validate(String json, List<Law> laws, String industryCode) {
        return validate(json, laws, industryCode, false);
    }
    public AiTemplateResponse validate(String json, List<Law> laws, String industryCode, boolean flexible) {
        if (flexible) return draftWithoutBusinessValidation(json, laws, industryCode);
        String phase = "parse";
        try {
            JsonNode root = mapper.readTree(json);
            check(root != null);
            phase = "structure";
            structure(root, schema.get());
            if (flexible) {
                normalizeUnconfirmedFee(root);
                normalizeSettlementCycle(root);
                normalizeRefund(root);
                normalizeCustomFields(root);
                normalizeRecipients(root);
                normalizeInvalidConfirm(root, industryCode);
            }
            phase = "bases";
            Map<Long, Law> allowed = laws.stream().collect(Collectors.toMap(Law::getLawId, Function.identity()));
            Map<Long, Set<String>> used = new LinkedHashMap<>();
            bases(root, "", allowed, used);
            phase = "recipients";
            var recipients = root.get("recipients");
            if (flexible) {
                recipients = sanitizeRecipients((ObjectNode) recipients);
            }
            Set<String> options = strings(recipients.get("options"));
            check(Set.of("MERCHANT", "PLATFORM").containsAll(options));
            check(options.containsAll(strings(recipients.get("selected"))));
            if (flexible) {
                check(options.containsAll(Set.of("MERCHANT", "PLATFORM")));
                check(strings(recipients.get("selected")).containsAll(Set.of("MERCHANT", "PLATFORM")));
            } else if (recipients.get("selected").isEmpty()) pending(recipients);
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
            phase = "fee";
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
            phase = "confirm";
            boolean pendingConfirm = confirm.get("source").isNull() || confirm.get("event").isNull();
            if (pendingConfirm) {
                check(confirm.get("source").isNull() && confirm.get("event").isNull());
                pending(confirm);
            } else {
                String event = confirm.get("event").asText();
                boolean validEvent = "PG".equals(confirm.get("source").asText())
                        ? "PAYMENT_APPROVED".equals(event)
                        : properties.getPlatformEvents().getOrDefault(industryCode, List.of()).contains(event);
                boolean legal = Set.of("LAW_REQUIREMENT", "DISPUTE_STANDARD").contains(
                        confirm.get("basis").get("origin").asText())
                        && !confirm.get("basis").get("law_ids").isEmpty();
                if (flexible && (!validEvent || !legal)) {
                    makePending((ObjectNode) confirm, "법령 근거 확인 필요: 거래 확정 이벤트를 확인해야 합니다.");
                } else {
                    legalValue(confirm);
                    check(validEvent);
                }
            }
            var cycle = root.get("settlement_cycle");
            phase = "cycle";
            check(cycle.get("payout_days").isNull() == cycle.get("day_type").isNull());
            if (cycle.get("payout_days").isNull()) pending(cycle);
            else {
                legalValue(cycle);
                days(cycle.get("payout_days"));
            }
            var refund = root.get("refund_policy");
            phase = "refund";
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
            phase = "custom";
            for (var field : root.get("custom_fields")) {
                check(keys.add(field.get("key").asText()));
                custom(field);
            }
            phase = "refs";
            var canonical = mapper.createArrayNode();
            Set<Long> referenced = new HashSet<>();
            for (var ref : root.get("law_refs")) {
                check(ref.get("law_id").canConvertToLong());
                long id = ref.get("law_id").longValue();
                Law law = allowed.get(id);
                check(law != null && referenced.add(id));
                if (!flexible) {
                    check(law.getProvision().equals(ref.get("provision").asText()));
                    check(law.getVersionLabel().equals(ref.get("version_label").asText()));
                }
                if (flexible && !used.containsKey(id)) continue;
                check(used.containsKey(id));
                ObjectNode actual = mapper.createObjectNode();
                actual.put("law_id", id).put("provision", law.getProvision()).put("version_label", law.getVersionLabel());
                var paths = actual.putArray("field_paths");
                used.get(id).forEach(paths::add);
                canonical.add(actual);
            }
            if (flexible) {
                for (var usedRef : used.entrySet()) {
                    if (referenced.contains(usedRef.getKey())) continue;
                    Law law = allowed.get(usedRef.getKey());
                    ObjectNode actual = mapper.createObjectNode();
                    actual.put("law_id", usedRef.getKey()).put("provision", law.getProvision())
                            .put("version_label", law.getVersionLabel());
                    var paths = actual.putArray("field_paths");
                    usedRef.getValue().forEach(paths::add);
                    canonical.add(actual);
                }
            } else check(referenced.equals(used.keySet()));
            if (flexible) canonical = canonicalRefs(used, allowed);
            return new AiTemplateResponse(root.get("recipients"), fee, confirm, root.get("settlement_cycle"),
                    refund, root.get("custom_fields"), canonical);
        } catch (GenerationException e) {
            throw new GenerationException("AI_RESPONSE_INVALID_" + phase.toUpperCase(),
                    org.springframework.http.HttpStatus.BAD_GATEWAY,
                    "AI 응답의 " + phase + " 검증에 실패했습니다.");
        } catch (RuntimeException e) { throw GenerationException.invalid(); }
    }
    /**
     * 간결 응답 모드: 여섯 항목을 검증하고 저장·표시 구조로 정규화합니다.
     */
    private AiTemplateResponse draftWithoutBusinessValidation(String json, List<Law> laws, String industryCode) {
        try {
            JsonNode parsed = mapper.readTree(json);
            check(parsed != null && parsed.isObject());
            ObjectNode root = (ObjectNode) parsed;
            validateCompactShape(root);
            Map<Long, Law> allowed = laws.stream().collect(Collectors.toMap(Law::getLawId, Function.identity()));
            ObjectNode recipients = objectOrEmpty(root, "recipients");
            if (!recipients.path("options").isArray()) recipients.set("options", mapper.createArrayNode());
            if (!recipients.path("selected").isArray()) recipients.set("selected", mapper.createArrayNode());
            if (!recipients.path("option_details").isArray()) recipients.set("option_details", mapper.createArrayNode());
            ensureBasis(recipients);

            ObjectNode fee = objectOrEmpty(root, "fee_policy");
            if (!fee.has("rate")) fee.putNull("rate");
            if (!fee.has("min")) fee.putNull("min");
            if (!fee.has("max")) fee.putNull("max");
            ensureBasis(fee);

            ObjectNode confirm = objectOrEmpty(root, "confirm_rule");
            if (!confirm.has("source")) confirm.putNull("source");
            if (!confirm.has("event")) confirm.putNull("event");
            if (!confirm.has("delay_days")) confirm.putNull("delay_days");
            ensureBasis(confirm);

            ObjectNode cycle = objectOrEmpty(root, "settlement_cycle");
            if (!cycle.has("frequency")) cycle.putNull("frequency");
            if (!cycle.has("payout_weekday")) cycle.putNull("payout_weekday");
            if (!cycle.has("payout_day_of_month")) cycle.putNull("payout_day_of_month");
            if (!cycle.has("settlement_event")) cycle.putNull("settlement_event");
            if (!cycle.has("payout_days")) cycle.putNull("payout_days");
            if (!cycle.has("day_type")) cycle.putNull("day_type");
            ensureBasis(cycle);

            ObjectNode refund = objectOrEmpty(root, "refund_policy");
            if (!refund.has("refund_deadline_days")) refund.putNull("refund_deadline_days");
            if (!refund.has("day_type")) refund.putNull("day_type");
            if (!refund.path("groups").isArray()) refund.set("groups", mapper.createArrayNode());
            ensureBasis(refund);
            normalizeDraftRefundGroups(refund);

            normalizeCompactCustomFields(root);
            sanitizeDraftBasisRefs(root, allowed.keySet());
            normalizeUnconfirmedFee(root);
            normalizeSettlementCycle(root);
            normalizeRefund(root);
            normalizeCustomFields(root);
            sanitizeRecipients(recipients, allowed.keySet());
            normalizeInvalidConfirm(root, industryCode);
            Map<Long, Set<String>> used = new LinkedHashMap<>();
            collectDraftRefs(root, "", allowed, used);
            root.set("law_refs", canonicalRefs(used, allowed));
            return new AiTemplateResponse(recipients, fee, confirm, cycle, refund,
                    root.get("custom_fields"), root.get("law_refs"));
        } catch (RuntimeException e) {
            throw GenerationException.invalid();
        }
    }
    /**
     * 담당자: 김수아
     * 날짜: 2026-12-01
     * 기능: LLM 응답에 여섯 필수 항목과 올바른 JSON 자료형이 있는지 확인합니다.
     */
    private void validateCompactShape(ObjectNode root) {
        Set<String> required = Set.of("recipients", "fee_policy", "confirm_rule", "settlement_cycle",
                "refund_policy", "custom_fields");
        check(root.properties().stream().allMatch(entry -> required.contains(entry.getKey()) || "law_refs".equals(entry.getKey())));
        required.forEach(key -> check(root.has(key)));
        for (String key : List.of("recipients", "fee_policy", "confirm_rule", "settlement_cycle", "refund_policy"))
            check(root.path(key).isObject());
        check(root.path("custom_fields").isArray());
        check(!root.path("refund_policy").has("groups") || root.path("refund_policy").path("groups").isArray());
        JsonNode recipients = root.path("recipients");
        check(!recipients.has("option_details") || recipients.path("option_details").isArray());
        JsonNode groups = root.path("refund_policy").path("groups");
        for (JsonNode group : groups) {
            check(group.isObject());
            check(!group.has("conditions") || group.path("conditions").isArray());
            for (JsonNode condition : group.path("conditions")) check(condition.isObject());
        }
        for (JsonNode field : root.path("custom_fields")) check(field.isObject());
        validateCompactBases(root);
        JsonNode fee = root.path("fee_policy");
        for (String key : List.of("rate", "min", "max")) check(!fee.has(key) || fee.get(key).isNull() || fee.get(key).isNumber());
        JsonNode confirm = root.path("confirm_rule");
        check(!confirm.has("source") || confirm.get("source").isNull() || confirm.get("source").isTextual());
        check(!confirm.has("event") || confirm.get("event").isNull() || confirm.get("event").isTextual());
        check(!confirm.has("delay_days") || confirm.get("delay_days").isNull() || confirm.get("delay_days").isIntegralNumber());
        JsonNode cycle = root.path("settlement_cycle");
        check(!cycle.has("frequency") || cycle.get("frequency").isNull()
                || (cycle.get("frequency").isTextual() && Set.of("DAILY", "WEEKLY", "TWICE_MONTHLY", "MONTHLY", "AFTER_EVENT", "CONTRACTUAL").contains(cycle.get("frequency").asText())));
        check(!cycle.has("payout_weekday") || cycle.get("payout_weekday").isNull()
                || (cycle.get("payout_weekday").isTextual() && Set.of("MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY", "SUNDAY").contains(cycle.get("payout_weekday").asText())));
        check(!cycle.has("payout_day_of_month") || cycle.get("payout_day_of_month").isNull()
                || (cycle.get("payout_day_of_month").isIntegralNumber() && cycle.get("payout_day_of_month").intValue() >= 1 && cycle.get("payout_day_of_month").intValue() <= 31));
        check(!cycle.has("settlement_event") || cycle.get("settlement_event").isNull()
                || (cycle.get("settlement_event").isTextual() && cycle.get("settlement_event").asText().length() <= 100));
        check(!cycle.has("payout_days") || cycle.get("payout_days").isNull() || cycle.get("payout_days").isIntegralNumber());
        JsonNode refund = root.path("refund_policy");
        check(!refund.has("refund_deadline_days") || refund.get("refund_deadline_days").isNull()
                || refund.get("refund_deadline_days").isIntegralNumber());
    }
    /**
     * 담당자: 김수아
     * 날짜: 2026-12-01
     * 기능: 간결한 사용자 정의 항목을 저장 구조로 보정하고 미확정 값은 비웁니다.
     */
    private void normalizeCompactCustomFields(ObjectNode root) {
        var fields = mapper.createArrayNode();
        int index = 0;
        for (var fieldNode : root.path("custom_fields")) {
            if (!fieldNode.isObject()) continue;
            ObjectNode field = (ObjectNode) fieldNode.deepCopy();
            if (!field.path("key").isTextual() || field.path("key").asText().isBlank()) field.put("key", "custom_" + index);
            if (!field.path("name").isTextual() || field.path("name").asText().isBlank()) field.put("name", "");
            if (!Set.of("text", "number", "boolean", "date", "date_range", "select").contains(field.path("format").asText()))
                field.put("format", "text");
            if (!field.path("required").isBoolean()) field.put("required", false);
            field.putNull("value");
            if (!field.path("options").isArray()) field.set("options", mapper.createArrayNode());
            ensureBasis(field);
            fields.add(field);
            index++;
        }
        root.set("custom_fields", fields);
    }
    /**
     * 담당자: 김수아
     * 날짜: 2026-12-01
     * 기능: 근거 객체의 요약과 법령 ID 자료형을 확인합니다.
     */
    private void validateCompactBases(JsonNode node) {
        if (node.isObject()) {
            if (node.has("basis")) {
                JsonNode basis = node.get("basis");
                check(basis.isObject());
                check(!basis.has("origin") || basis.get("origin").isTextual());
                check(!basis.has("law_ids") || basis.get("law_ids").isArray());
                check(!basis.has("summary") || basis.get("summary").isTextual());
                if (basis.path("summary").isTextual() && basis.path("summary").asText().length() > 120)
                    ((ObjectNode) basis).put("summary", basis.path("summary").asText().substring(0, 120));
            }
            node.properties().forEach(entry -> validateCompactBases(entry.getValue()));
        } else if (node.isArray()) node.forEach(this::validateCompactBases);
    }
    /**
     * 담당자: 김수아
     * 날짜: 2026-12-01
     * 기능: 모든 업종의 같은 취소 시점을 하나로 묶고 충돌하는 공제율은 검토 대상으로 돌립니다.
     */
    private void normalizeDraftRefundGroups(ObjectNode refund) {
        var groups = mapper.createArrayNode();
        Set<String> groupKeys = new HashSet<>();
        for (var groupNode : refund.path("groups")) {
            if (!groupNode.isObject()) continue;
            ObjectNode group = (ObjectNode) groupNode.deepCopy();
            String groupKey = group.path("group_key").asText("").trim();
            if (groupKey.isBlank()) groupKey = "refund_group_" + groups.size();
            if (!groupKeys.add(groupKey)) continue;
            group.put("group_key", groupKey);
            if (!group.path("group_name").isTextual()) group.put("group_name", "환불 조건");
            var conditions = mapper.createArrayNode();
            Map<String, ObjectNode> conditionsByTiming = new LinkedHashMap<>();
            for (var conditionNode : group.path("conditions")) {
                if (!conditionNode.isObject()) continue;
                ObjectNode condition = (ObjectNode) conditionNode.deepCopy();
                if (condition.path("deduction_rate").isNumber()
                        && (condition.path("deduction_rate").doubleValue() < 0 || condition.path("deduction_rate").doubleValue() > 100))
                    condition.putNull("deduction_rate");
                String timing = condition.path("cancel_timing").asText("").trim();
                String rate = condition.path("deduction_rate").isNumber()
                        ? condition.path("deduction_rate").asText() : "?";
                String party = condition.path("responsible_party").asText("OTHER");
                String criteria = condition.path("condition").asText("").trim();
                if (!condition.path("rule_id").isTextual() || condition.path("rule_id").asText().isBlank())
                    condition.put("rule_id", groupKey + "_" + conditions.size());
                if (!condition.path("condition").isTextual()) condition.put("condition", "");
                if (!condition.has("cancel_timing")) condition.putNull("cancel_timing");
                if (!condition.has("deduction_rate")) condition.putNull("deduction_rate");
                if (!Set.of("CONSUMER", "BUSINESS", "OTHER").contains(party)) condition.put("responsible_party", "OTHER");
                if (!condition.path("legal_standard").isTextual()) condition.put("legal_standard", "");
                if (!condition.path("exceptions").isArray()) condition.set("exceptions", mapper.createArrayNode());
                ensureBasis(condition);
                String key = timing.replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
                if (key.isBlank()) key = "condition:" + criteria.replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
                ObjectNode previous = conditionsByTiming.get(key);
                if (previous != null) {
                    String previousRate = previous.path("deduction_rate").isNumber()
                            ? previous.path("deduction_rate").asText() : "?";
                    boolean sameRule = previous.path("condition").asText("").trim().equalsIgnoreCase(criteria)
                            && previousRate.equals(rate)
                            && previous.path("responsible_party").asText("OTHER").equals(party);
                    if (sameRule) {
                        Set<Long> lawIds = new LinkedHashSet<>();
                        previous.path("basis").path("law_ids").forEach(id -> {
                            if (id.canConvertToLong()) lawIds.add(id.longValue());
                        });
                        condition.path("basis").path("law_ids").forEach(id -> {
                            if (id.canConvertToLong()) lawIds.add(id.longValue());
                        });
                        var mergedIds = mapper.createArrayNode();
                        lawIds.forEach(mergedIds::add);
                        ((ObjectNode) previous.get("basis")).set("law_ids", mergedIds);
                    }
                    if (!sameRule) {
                        String priorCriteria = previous.path("condition").asText("").trim();
                        if (!criteria.isBlank() && !priorCriteria.contains(criteria))
                            previous.put("condition", priorCriteria.isBlank() ? criteria : priorCriteria + " / " + criteria);
                        previous.putNull("deduction_rate");
                        previous.put("legal_standard", "같은 취소 시점에 서로 다른 환불 기준이 있어 검토가 필요합니다.");
                        ObjectNode basis = (ObjectNode) previous.path("basis");
                        basis.put("origin", "UNVERIFIED");
                        basis.put("needs_review", true);
                        basis.put("reason", "동일 취소 시점의 조건 또는 공제율이 충돌합니다.");
                        basis.set("law_ids", mapper.createArrayNode());
                    }
                    continue;
                }
                conditionsByTiming.put(key, condition);
                conditions.add(condition);
            }
            group.set("conditions", conditions);
            if (!conditions.isEmpty()) groups.add(group);
        }
        refund.set("groups", groups);
    }
    /**
     * 담당자: 김수아
     * 날짜: 2026-12-01
     * 기능: 모델이 반환한 법령 식별자 중 현재 업종에서 허용된 값만 남깁니다.
     */
    private void sanitizeDraftBasisRefs(JsonNode node, Set<Long> allowed) {
        if (node.isObject()) {
            for (var entry : node.properties()) {
                if ("basis".equals(entry.getKey()) && entry.getValue().isObject()) {
                    ObjectNode basis = (ObjectNode) entry.getValue();
                    var ids = mapper.createArrayNode();
                    Set<Long> unique = new LinkedHashSet<>();
                    for (var id : basis.path("law_ids")) {
                        check(id.canConvertToLong() && allowed.contains(id.longValue()));
                        if (unique.add(id.longValue())) ids.add(id.longValue());
                    }
                    basis.set("law_ids", ids);
                    if (ids.isEmpty() && Set.of("LAW_REQUIREMENT", "DISPUTE_STANDARD").contains(basis.path("origin").asText()))
                        basis.put("origin", "UNVERIFIED");
                } else sanitizeDraftBasisRefs(entry.getValue(), allowed);
            }
        } else if (node.isArray()) {
            for (var item : node) sanitizeDraftBasisRefs(item, allowed);
        }
    }
    private void collectDraftRefs(JsonNode node, String path, Map<Long, Law> allowed,
                                  Map<Long, Set<String>> used) {
        if (node.isObject()) {
            for (var entry : node.properties()) {
                if ("law_refs".equals(entry.getKey())) continue;
                if ("basis".equals(entry.getKey())) {
                    for (var id : entry.getValue().path("law_ids")) {
                        if (id.canConvertToLong() && allowed.containsKey(id.longValue()))
                            used.computeIfAbsent(id.longValue(), ignored -> new LinkedHashSet<>()).add(path);
                    }
                } else collectDraftRefs(entry.getValue(), path.isEmpty() ? entry.getKey()
                        : path + "." + entry.getKey(), allowed, used);
            }
        } else if (node.isArray()) {
            for (int i = 0; i < node.size(); i++) collectDraftRefs(node.get(i), path + "." + i, allowed, used);
        }
    }
    private ObjectNode objectOrEmpty(ObjectNode root, String key) {
        return root.path(key).isObject() ? (ObjectNode) root.get(key) : root.putObject(key);
    }
    private String supplierLabel(JsonNode recipients) {
        for (var detail : recipients.path("option_details")) {
            if ("MERCHANT".equals(detail.path("code").asText()) && !detail.path("label").asText().isBlank())
                return detail.path("label").asText();
        }
        for (var option : recipients.path("options")) {
            if (option.isObject() && "MERCHANT".equals(option.path("code").asText())
                    && !option.path("label").asText().isBlank()) return option.path("label").asText();
        }
        return "업종별 제휴공급사";
    }
    private void ensureBasis(ObjectNode node) {
        if (!node.path("basis").isObject()) node.set("basis", mapper.createObjectNode());
        ObjectNode basis = (ObjectNode) node.get("basis");
        if (!basis.path("origin").isTextual()) basis.put("origin", "UNVERIFIED");
        if (!basis.path("reason").isTextual()) basis.put("reason", "담당자 검토가 필요합니다.");
        if (!basis.path("law_ids").isArray()) basis.set("law_ids", mapper.createArrayNode());
        if (!basis.path("needs_review").isBoolean()) basis.put("needs_review", true);
    }
    private void pendingBasis(ObjectNode node, String reason) {
        ObjectNode basis = (ObjectNode) node.get("basis");
        basis.put("origin", "UNVERIFIED").put("reason", reason).putArray("law_ids").removeAll();
        basis.put("needs_review", true);
    }
    private tools.jackson.databind.node.ArrayNode canonicalRefsFromResponse(JsonNode refs) {
        var result = mapper.createArrayNode();
        if (refs.isArray()) for (var ref : refs) {
            if (!ref.path("law_id").canConvertToLong()) continue;
            ObjectNode safe = mapper.createObjectNode();
            safe.put("law_id", ref.path("law_id").longValue());
            safe.put("provision", ref.path("provision").asText("확인 필요"));
            safe.put("version_label", ref.path("version_label").asText("확인 필요"));
            if (ref.path("field_paths").isArray()) safe.set("field_paths", ref.get("field_paths").deepCopy());
            result.add(safe);
        }
        return result;
    }
    private void normalizeRecipients(JsonNode root) {
        sanitizeRecipients((ObjectNode) root.get("recipients"));
    }
    private JsonNode sanitizeRecipients(ObjectNode recipients) {
        return sanitizeRecipients(recipients, Set.of());
    }
    private JsonNode sanitizeRecipients(ObjectNode recipients, Set<Long> allowedLawIds) {
        if (!supportedProposal(recipients.path("basis")) && !"UNVERIFIED".equals(recipients.path("basis").path("origin").asText())) recipients.putArray("option_details");
        var options = mapper.createArrayNode().add("PLATFORM").add("MERCHANT");
        recipients.set("options", options);
        recipients.set("selected", mapper.createArrayNode().add("PLATFORM"));
        var details = mapper.createArrayNode();
        details.add(mapper.createObjectNode().put("code", "PLATFORM").put("label", "플랫폼").put("execution_owner_type", "PLATFORM"));
        Set<String> labels = new LinkedHashSet<>();
        for (var detail : recipients.path("option_details")) {
            String label = detail.path("label").asText().trim();
            if ("MERCHANT".equals(detail.path("code").asText()) && !label.isBlank()
                    && labels.size() < 2 && labels.add(label))
                details.add(mapper.createObjectNode().put("code", "MERCHANT").put("label", label).put("execution_owner_type", "MERCHANT"));
        }
        recipients.set("option_details", details);
        var basis = (ObjectNode) recipients.get("basis");
        var cited = mapper.createArrayNode();
        for (var id : basis.path("law_ids")) {
            if (id.canConvertToLong() && allowedLawIds.contains(id.longValue())) cited.add(id.longValue());
        }
        basis.put("origin", "AI_RECOMMENDATION")
                .put("reason", cited.isEmpty() ? "법령에서 수취 역할을 확인하지 못했습니다. 담당자 검토가 필요합니다."
                        : "제공된 법령의 업종별 공급자 역할을 참고한 수취대상 후보입니다. 담당자가 선택해야 합니다.");
        basis.set("law_ids", cited);
        basis.put("needs_review", true);
        return recipients;
    }
    private void normalizeInvalidConfirm(JsonNode root, String industryCode) {
        var confirm = (ObjectNode) root.get("confirm_rule");
        String source = confirm.path("source").asText("");
        String event = confirm.path("event").asText("").trim();
        var basis = confirm.path("basis");
        boolean legal = Set.of("LAW_REQUIREMENT", "DISPUTE_STANDARD").contains(basis.path("origin").asText())
                && basis.path("law_ids").isArray() && !basis.path("law_ids").isEmpty();
        boolean recommendation = "AI_RECOMMENDATION".equals(basis.path("origin").asText())
                && (!basis.path("summary").asText("").isBlank() || !basis.path("reason").asText("").isBlank());
        boolean validEvent = "PG".equals(source) ? "PAYMENT_APPROVED".equals(event)
                : "PLATFORM".equals(source) && !event.isBlank() && event.length() <= 100;
        if (!validEvent || (!legal && !recommendation))
            makePending(confirm, "거래 확정 시점을 제안할 근거가 부족합니다.");
        else confirm.put("event", event);
    }

    private void makePending(ObjectNode node, String reason) {
        node.putNull("source").putNull("event");
        if (node.has("delay_days")) node.putNull("delay_days");
        var basis = (ObjectNode) node.get("basis");
        basis.put("origin", "UNVERIFIED").put("reason", reason).putArray("law_ids").removeAll();
        basis.put("needs_review", true);
    }
    private tools.jackson.databind.node.ArrayNode canonicalRefs(Map<Long, Set<String>> used, Map<Long, Law> allowed) {
        var refs = mapper.createArrayNode();
        for (var entry : used.entrySet()) {
            Law law = allowed.get(entry.getKey());
            if (law == null) continue;
            ObjectNode ref = mapper.createObjectNode();
            ref.put("law_id", entry.getKey()).put("provision", law.getProvision())
                    .put("version_label", law.getVersionLabel());
            var paths = ref.putArray("field_paths");
            entry.getValue().forEach(paths::add);
            refs.add(ref);
        }
        return refs;
    }
    /**
     * 담당자: 김수아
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
     * 담당자: 김수아
     * 날짜: 2026-12-01
     * 기능: 법령 근거 없는 수수료 수치를 업종 기본값 적용 전까지 보존합니다.
     */
    private boolean supportedProposal(JsonNode basis) {
        return Set.of("LAW_REQUIREMENT", "DISPUTE_STANDARD").contains(basis.path("origin").asText(""))
                && basis.path("law_ids").isArray() && !basis.path("law_ids").isEmpty();
    }
    private void normalizeUnconfirmedFee(JsonNode root) {
        var fee = (ObjectNode) root.get("fee_policy");
        var basis = (ObjectNode) fee.get("basis");
        boolean legal = supportedProposal(basis);
        for (String key : List.of("rate", "min", "max")) {
            var value = fee.path(key);
            if (!value.isNull() && (!value.isNumber() || value.doubleValue() < 0 || value.doubleValue() > 100))
                fee.putNull(key);
        }
        if (!legal) {
            basis.put("origin", "UNVERIFIED");
            basis.put("reason", "법령에서 수수료 수치를 확인하지 못한 항목은 기본값으로 보충합니다.");
            basis.putArray("law_ids");
        }
        basis.put("needs_review", true);
    }
    /**
     * 담당자: 김수아
     * 날짜: 2026-12-01
     * 기능: 지급 일정 값을 업종 기본값 적용 전까지 보존하고 자료형과 범위를 검증합니다.
     */
    private void normalizeSettlementCycle(JsonNode root) {
        var cycle = (ObjectNode) root.get("settlement_cycle");
        var basis = (ObjectNode) cycle.get("basis");
        boolean legal = supportedProposal(basis);
        boolean complete = cycle.get("payout_days").isIntegralNumber() && !cycle.get("day_type").isNull()
                && Set.of("BUSINESS_DAY", "CALENDAR_DAY").contains(cycle.path("day_type").asText())
                && cycle.get("payout_days").intValue() >= 0 && cycle.get("payout_days").intValue() <= properties.getMaxDays();
        if (!cycle.path("payout_days").isNull() && !complete) cycle.putNull("payout_days").putNull("day_type");
        if (!cycle.path("frequency").isNull() && (!cycle.path("frequency").isTextual()
                || !Set.of("DAILY", "WEEKLY", "TWICE_MONTHLY", "MONTHLY", "AFTER_EVENT", "CONTRACTUAL")
                        .contains(cycle.path("frequency").asText()))) cycle.putNull("frequency");
        if (!cycle.path("payout_weekday").isNull() && (!cycle.path("payout_weekday").isTextual()
                || !Set.of("MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY", "SUNDAY")
                        .contains(cycle.path("payout_weekday").asText()))) cycle.putNull("payout_weekday");
        if (!cycle.path("payout_day_of_month").isNull() && (!cycle.path("payout_day_of_month").isIntegralNumber()
                || cycle.path("payout_day_of_month").intValue() < 1
                || cycle.path("payout_day_of_month").intValue() > 31)) cycle.putNull("payout_day_of_month");
        if (!cycle.path("settlement_event").isNull() && !cycle.path("settlement_event").isTextual())
            cycle.putNull("settlement_event");
        if (!legal) {
            basis.put("origin", "UNVERIFIED");
            basis.put("reason", "법령 근거가 없어 업종 기본 제안값을 적용합니다. 계약 확인이 필요합니다.");
            basis.putArray("law_ids");
        }
        basis.put("needs_review", true);
    }    /**
     * 담당자: 김수아
     * 날짜: 2026-12-01
     * 기능: 법령 참조가 없는 환불 제안을 제외하고 확인된 조건만 초안에 남깁니다.
     */
    private void normalizeRefund(JsonNode root) {
        var refund = (ObjectNode) root.get("refund_policy");
        var basis = (ObjectNode) refund.get("basis");
        boolean legal = Set.of("LAW_REQUIREMENT", "DISPUTE_STANDARD").contains(basis.get("origin").asText())
                && !basis.get("law_ids").isEmpty();
        boolean validDeadline = refund.get("refund_deadline_days").isIntegralNumber()
                && refund.get("refund_deadline_days").intValue() >= 0
                && refund.get("refund_deadline_days").intValue() <= properties.getMaxDays()
                && Set.of("BUSINESS_DAY", "CALENDAR_DAY").contains(refund.path("day_type").asText());
        if (!supportedProposal(basis) || !validDeadline) {
            refund.putNull("refund_deadline_days").putNull("day_type");
            basis.put("origin", "UNVERIFIED");
            basis.put("reason", "계약 정보 필요: 실제 환불 처리 기한과 적용 범위를 확인해야 합니다.");
            basis.putArray("law_ids");
            basis.put("needs_review", true);
        }
        var supported = mapper.createArrayNode();
        for (var group : refund.get("groups")) {
            var conditions = mapper.createArrayNode();
            for (var rule : group.get("conditions")) {
                var ruleBasis = rule.get("basis");
                if (supportedProposal(ruleBasis)
                        || "같은 취소 시점에 서로 다른 환불 기준이 있어 검토가 필요합니다."
                                .equals(rule.path("legal_standard").asText())) {
                    var copy = (ObjectNode) rule.deepCopy();
                    ((ObjectNode) copy.get("basis")).put("needs_review", true);
                    conditions.add(copy);
                }
            }
            if (!conditions.isEmpty()) {
                var copy = (ObjectNode) group.deepCopy();
                copy.set("conditions", conditions);
                supported.add(copy);
            }
        }
        refund.set("groups", supported);
    }
    /**
     * 담당자: 김수아
     * 날짜: 2026-12-01
     * 기능: 근거가 연결된 업종별 예외 입력을 남기고 식별자형 이름을 한국어로 바꿉니다.
     */
    private void normalizeCustomFields(JsonNode root) {
        var supported = mapper.createArrayNode();
        for (var field : root.get("custom_fields")) {
            var basis = field.get("basis");
            if (!supportedProposal(basis)) continue;
            String name = field.path("name").asText().trim();
            if (name.isBlank() || name.matches("(?i)custom_\\d+")
                    || Set.of("성수기", "성수기 기간", "유통 구분", "운항 구분", "여행 유형", "배송 방식", "공연 유형")
                    .contains(name)) continue;
            var item = (ObjectNode) field.deepCopy();
            ((ObjectNode) item).put("name", koreanCustomFieldName(name));
            item.putNull("value");
            ((ObjectNode) item.get("basis")).put("needs_review", true);
            supported.add(item);
        }
        ((ObjectNode) root).set("custom_fields", supported);
    }
    /**
     * 담당자: 김수아
     * 날짜: 2026-12-01
     * 기능: 영문 식별자형 업종 특화 항목명을 한국어 화면 문구로 바꿉니다.
     */
    private String koreanCustomFieldName(String name) {
        if (!name.matches("(?i)[a-z][a-z0-9]*(?:_[a-z0-9]+)+")) return name;
        String[] words = name.toLowerCase(Locale.ROOT).split("_");
        StringBuilder result = new StringBuilder();
        for (String word : words) {
            String translated = switch (word) {
                case "weather" -> "기상";
                case "disaster" -> "재난";
                case "use" -> "이용";
                case "impossible" -> "불가";
                case "infectious" -> "감염성";
                case "disease" -> "질병";
                case "contract" -> "계약";
                case "cancellation", "cancel" -> "취소";
                case "delivery" -> "배송";
                case "flight" -> "항공편";
                case "departure" -> "출발";
                case "event" -> "행사";
                case "performance" -> "공연";
                case "medicine", "pharmaceutical" -> "의약품";
                case "recall" -> "회수";
                case "return" -> "반품";
                case "status" -> "상태";
                case "check" -> "확인";
                case "required" -> "필요 여부";
                case "date" -> "일자";
                case "start" -> "시작";
                case "end" -> "종료";
                case "reason" -> "사유";
                case "type" -> "유형";
                case "or" -> "또는";
                case "and" -> "및";
                default -> word;
            };
            if (!result.isEmpty()) result.append(' ');
            result.append(translated);
        }
        return result.toString();
    }
    /**
     * 담당자: 김수아
     * 날짜: 2026-11-26
     * 기능: 사용자 정의 필드의 자료형과 선택 항목 및 날짜 범위를 검증합니다.
     */
    private void custom(JsonNode field) {
        var value = field.get("value");
        String format = field.get("format").asText();
        check(Set.of("text", "number", "boolean", "date", "date_range", "select").contains(format));
        if (value.isNull()) {
            var basis = field.get("basis");
            if (Set.of("LAW_REQUIREMENT", "DISPUTE_STANDARD").contains(basis.get("origin").asText())) {
                legalValue(field);
                check(basis.get("needs_review").asBoolean());
            } else pending(field);
            return;
        }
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
     * 담당자: 김수아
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
     * 담당자: 김수아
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
     * 담당자: 김수아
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
