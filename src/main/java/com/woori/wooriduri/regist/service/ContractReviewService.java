/**
 * 담당자: 김수아
 * 날짜: 2026-12-03
 * 기능: 기존 계약서 원문을 정책과 AI 대조하고 계약서 한 건의 수정안을 저장합니다.
 */
/**
 * 담당자: 최종관
 * 날짜: 2026-12-07
 * 기능: AI 대조에서 불합이 나오면 담당자가 승인된 계약서도 직접 고칠 수 있도록, 종료(RETIRED) 판본을 뺀 모든 계약서의 원문·항목 수정을 허용하도록 바꿨습니다.
 */
package com.woori.wooriduri.regist.service;

import com.woori.wooriduri.regist.client.ClaudeClient;
import com.woori.wooriduri.regist.exception.GenerationException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
public class ContractReviewService {
    private static final Set<String> EDITABLE_STATUSES = Set.of("DRAFT", "REJECTED", "IN_REVIEW", "APPROVED");
    private static final List<String> FIELDS = List.of("recipients_text", "fee_policy_text", "confirm_rule_text",
            "settlement_cycle_text", "refund_policy_text", "hold_policy_text");
    private final JdbcTemplate bankJdbc;
    private final ClaudeClient claude;
    private final ObjectMapper mapper;

    public ContractReviewService(@Qualifier("bankJdbcTemplate") JdbcTemplate bankJdbc,
                                 ClaudeClient claude, ObjectMapper mapper) {
        this.bankJdbc = bankJdbc;
        this.claude = claude;
        this.mapper = mapper;
    }

    /**
     * 담당자: 김수아
     * 날짜: 2026-12-03
     * 기능: 계약서 원문과 현재 정책을 AI로 대조하고 검증된 여섯 항목 결과를 저장합니다.
     */
    public Map<String, Object> review(long contractId, Map<String, Object> request) {
        Map<String, Object> contract = contract(contractId);
        if (!(request.get("final_fields") instanceof Map<?, ?>) || !(request.get("hold_policy") instanceof Map<?, ?>))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "정산 정책과 지급보류 정책이 필요합니다.");
        String source = String.valueOf(contract.get("source_text"));
        String policyJson = mapper.writeValueAsString(Map.of("final_fields", request.get("final_fields"),
                "hold_policy", request.get("hold_policy")));
        JsonNode root = mapper.readTree(claude.reviewContract(source, policyJson));
        JsonNode items = root.path("items");
        if (!items.isArray() || items.size() != FIELDS.size()) throw GenerationException.invalid();
        for (int i = 0; i < FIELDS.size(); i++) {
            JsonNode item = items.get(i);
            if (!FIELDS.get(i).equals(item.path("field").asText())
                    || !Set.of("MATCH", "MISMATCH", "REVIEW").contains(item.path("status").asText()))
                throw GenerationException.invalid();
            for (String key : List.of("reason", "suggestion", "contract_value", "policy_value", "evidence"))
                if (!item.path(key).isString()) throw GenerationException.invalid();
            String evidence = item.path("evidence").asText();
            if (!evidence.isEmpty() && !source.contains(evidence)) throw GenerationException.invalid();
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("items", items);
        result.put("policy_snapshot", mapper.readTree(policyJson));
        result.put("source_snapshot", source);
        int saved = bankJdbc.update("UPDATE bank_settlement_db.platform_merchant_contract SET comparison_result = ? WHERE contract_id = ? AND source_text = ?",
                mapper.writeValueAsString(result), contractId, source);
        if (saved != 1) throw new ResponseStatusException(HttpStatus.CONFLICT, "대조 중 계약서가 변경되었습니다. 다시 조회해 주세요.");
        return result;
    }

    /**
     * 담당자: 김수아
     * 날짜: 2026-12-03
     * 기능: 초안 계약서 한 건의 원문과 여섯 항목 수정안을 함께 저장하고 기존 대조 결과를 무효화합니다.
     */
    // 최종관 2026-12-07: 승인·심사 중 계약서도 담당자가 대조 결과를 보고 고칠 수 있게 하고, 종료 판본만 막는다. 고치면 대조 결과는 지워져 다시 대조해야 한다.
    @Transactional
    public Map<String, Object> update(long contractId, Map<String, Object> draft) {
        Map<String, Object> previous = contract(contractId);
        if (!EDITABLE_STATUSES.contains(String.valueOf(previous.get("status"))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "종료된 이전 판본 계약서는 수정할 수 없습니다.");
        if (!draft.keySet().stream().allMatch(key -> key.equals("source_text") || FIELDS.contains(key)))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "수정 가능한 계약 항목만 입력해 주세요.");
        String source = String.valueOf(draft.getOrDefault("source_text", previous.get("source_text")));
        if (source.isBlank() || source.length() > 200000)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "계약 원문 길이를 확인해 주세요.");
        String[] values = new String[FIELDS.size()];
        for (int i = 0; i < FIELDS.size(); i++) {
            String field = FIELDS.get(i);
            values[i] = String.valueOf(draft.getOrDefault(field, previous.get(field) == null ? "" : previous.get(field))).trim();
            if (values[i].length() > 10000) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "계약 항목이 너무 깁니다.");
            String prefix = "제" + (i + 1) + "조 ";
            int start = source.indexOf(prefix);
            if (start >= 0 && !values[i].isBlank()) {
                int end = source.indexOf('\n', start);
                if (end < 0) end = source.length();
                String heading = source.substring(start, end);
                int colon = heading.indexOf(':');
                if (colon >= 0) source = source.substring(0, start) + heading.substring(0, colon + 1)
                        + " " + values[i] + source.substring(end);
            }
        }
        int changed = bankJdbc.update("UPDATE bank_settlement_db.platform_merchant_contract SET source_text = ?, " +
                "recipients_text = ?, fee_policy_text = ?, confirm_rule_text = ?, settlement_cycle_text = ?, " +
                "refund_policy_text = ?, hold_policy_text = ?, comparison_result = NULL " +
                "WHERE contract_id = ? AND status IN ('DRAFT','REJECTED','IN_REVIEW','APPROVED')",
                source, values[0], values[1], values[2], values[3], values[4], values[5], contractId);
        if (changed != 1) throw new ResponseStatusException(HttpStatus.CONFLICT, "계약서 상태가 변경되었습니다. 다시 조회해 주세요.");
        return contract(contractId);
    }

    private Map<String, Object> contract(long contractId) {
        var rows = bankJdbc.queryForList("SELECT contract_id, platform_id, merchant_id, contract_version, status, " +
                "source_text, recipients_text, fee_policy_text, confirm_rule_text, settlement_cycle_text, " +
                "refund_policy_text, hold_policy_text, comparison_result " +
                "FROM bank_settlement_db.platform_merchant_contract WHERE contract_id = ?", contractId);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "계약서를 찾을 수 없습니다.");
        return rows.get(0);
    }
}
