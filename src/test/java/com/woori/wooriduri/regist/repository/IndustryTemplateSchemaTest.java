/**
 * 담당자: 김수아
 * 날짜: 2026-11-26
 * 기능: 등록 기능의 IndustryTemplateSchemaTest 시나리오를 검증합니다.
 */
/**
 * 담당자: 최종관
 * 날짜: 2026-12-05
 * 기능: 환불 정책(refund_policy)이 비워도 되는 칸으로 바뀐 현재 스키마에 맞춰 필수 JSON 칸 수를 6개로 고치고, 그 칸이 비워도 되는지와 두 템플릿 상태 규칙이 DELETED를 허용하는지 확인합니다.
 */
package com.woori.wooriduri.regist.repository;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;

/** Read-only assertions against the existing MySQL schema. No DDL or fixture insertion. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class IndustryTemplateSchemaTest {
    @Autowired JdbcTemplate jdbc;
    @Test void existingColumnsUniqueAndForeignKeyMatch() {
        assertEquals(14, jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.columns
                WHERE table_schema=DATABASE() AND table_name='industry_template'
                """, Integer.class));
        assertEquals(6, jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE()
                AND table_name='industry_template' AND data_type='json' AND is_nullable='NO'
                """, Integer.class));
        assertEquals("YES", jdbc.queryForObject("""
                SELECT is_nullable FROM information_schema.columns WHERE table_schema=DATABASE()
                AND table_name='industry_template' AND column_name='refund_policy'
                """, String.class));
        for (String rule : java.util.List.of("chk_industry_template_01", "chk_platform_template_01"))
            assertTrue(jdbc.queryForObject("""
                    SELECT check_clause FROM information_schema.check_constraints
                    WHERE constraint_schema=DATABASE() AND constraint_name=?
                    """, String.class, rule).contains("DELETED"), rule + " 규칙이 DELETED를 허용해야 합니다.");
        var unique = jdbc.queryForList("""
                SELECT GROUP_CONCAT(column_name ORDER BY seq_in_index) AS cols
                FROM information_schema.statistics WHERE table_schema=DATABASE()
                AND table_name='industry_template' AND non_unique=0 GROUP BY index_name
                """, String.class);
        assertTrue(unique.contains("industry_id,version"));
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.key_column_usage WHERE table_schema=DATABASE()
                AND table_name='industry_template' AND column_name='industry_id'
                AND referenced_table_name='industry' AND referenced_column_name='industry_id'
                """, Integer.class));
    }
}
