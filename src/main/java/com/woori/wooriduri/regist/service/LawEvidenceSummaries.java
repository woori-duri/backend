/**
 * 담당자: 최윤하
 * 날짜: 2026-12-08
 * 기능: 생성 또는 저장된 정책의 근거 요약을 법령 ID별로 모읍니다.
 */
package com.woori.wooriduri.regist.service;

import java.util.LinkedHashMap;
import java.util.Map;
import tools.jackson.databind.JsonNode;

final class LawEvidenceSummaries {
    private LawEvidenceSummaries() {
    }

    static Map<Long, String> collect(JsonNode... sections) {
        Map<Long, String> summaries = new LinkedHashMap<>();
        for (var section : sections) collectEvidenceSummaries(section, summaries);
        return summaries;
    }

    /**
     * 담당자: 김수아
     * 날짜: 2026-12-01
     * 기능: 각 항목의 최소 근거 요약을 법령 ID별 화면 표시 데이터로 모읍니다.
     */
    private static void collectEvidenceSummaries(JsonNode node, Map<Long, String> summaries) {
        if (node == null) return;
        if (node.isObject()) {
            var basis = node.path("basis");
            String summary = basis.path("summary").asText("").trim();
            if (!summary.isBlank() && basis.path("law_ids").isArray()) {
                for (var id : basis.path("law_ids")) {
                    if (id.canConvertToLong()) summaries.putIfAbsent(id.longValue(), summary);
                }
            }
            node.properties().forEach(entry -> collectEvidenceSummaries(entry.getValue(), summaries));
        } else if (node.isArray()) {
            node.forEach(item -> collectEvidenceSummaries(item, summaries));
        }
    }
}
