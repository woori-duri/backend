/**
 * 담당자: 김다윤
 * 날짜: 2026-12-04
 * 기능: 정산 항목의 고정 갱신 SQL을 값 바인딩 기반 묶음 갱신으로 실행합니다.
 */
package com.woori.wooriduri.settlement.repository;

import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.springframework.jdbc.core.JdbcTemplate;

final class SettlementBatch {
    static final int SIZE = 100;
    private SettlementBatch() {}

    static String placeholders(List<Long> ids) {
        if (ids.isEmpty() || ids.size() > SIZE) throw new IllegalArgumentException("정산 묶음 크기 오류");
        return String.join(",", Collections.nCopies(ids.size(), "?"));
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 마지막 인자가 항목 ID인 고정 SQL의 상태 보호 조건을 유지하며 최대 백 건을 한 번에 갱신합니다.
     */
    static int update(JdbcTemplate bank, String sql, List<Object[]> rows) {
        if (rows.isEmpty()) return 0;
        int width = rows.getFirst().length;
        if (rows.size() > SIZE || width == 0 || !sql.stripLeading().startsWith(
                "UPDATE bank_settlement_db.seller_settlement_items i"))
            throw new IllegalArgumentException("정산 묶음 갱신 형식 오류");
        int[] parameter = {0};
        String assignments = java.util.regex.Pattern.compile("\\?").matcher(sql)
            .replaceAll(match -> "batch.v" + parameter[0]++);
        if (parameter[0] != width || rows.stream().anyMatch(row -> row.length != width))
            throw new IllegalArgumentException("정산 묶음 갱신 인자 오류");
        String first = "SELECT " + IntStream.range(0, width).mapToObj(i -> "? AS v" + i)
            .collect(Collectors.joining(","));
        String next = " UNION ALL SELECT " + String.join(",", Collections.nCopies(width, "?"));
        String source = first + next.repeat(rows.size() - 1);
        // SQL과 컬럼은 저장소의 고정 문자열이며 거래 값은 모두 PreparedStatement로 바인딩합니다.
        String statement = assignments.replaceFirst("\\bSET\\b", java.util.regex.Matcher.quoteReplacement(
            "JOIN (" + source + ") batch ON i.seller_settlement_item_id=batch.v" + (width - 1) + " SET"));
        return bank.update(statement, rows.stream().flatMap(java.util.Arrays::stream).toArray());
    }
}
