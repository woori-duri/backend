/**
 * 담당자: kimsua
 * 날짜: 2026-11-26
 * 기능: 등록 기능의 IndustryTemplateSchemaTest 시나리오를 검증합니다.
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
        assertEquals(7, jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE()
                AND table_name='industry_template' AND data_type='json' AND is_nullable='NO'
                """, Integer.class));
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
