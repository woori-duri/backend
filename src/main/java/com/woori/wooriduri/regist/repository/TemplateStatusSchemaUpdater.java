/**
 * 담당자: 최종관
 * 날짜: 2026-12-05
 * 기능: 서버가 켜질 때 업종·플랫폼 템플릿 상태 규칙에 DELETED가 없으면 추가해, 이미 만들어진 DB(공용·팀원 로컬)도 별도 작업 없이 삭제 기록 방식을 쓰게 합니다.
 */
package com.woori.wooriduri.regist.repository;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class TemplateStatusSchemaUpdater implements InitializingBean {
    private static final Logger log = LoggerFactory.getLogger(TemplateStatusSchemaUpdater.class);
    private static final String STATUSES = "'DRAFT','IN_REVIEW','APPROVED','REJECTED','DELETED'";
    private static final List<String[]> RULES = List.of(
            new String[]{"industry_template", "chk_industry_template_01"},
            new String[]{"platform_template", "chk_platform_template_01"});

    private final JdbcTemplate bankJdbc;

    public TemplateStatusSchemaUpdater(@Qualifier("bankJdbcTemplate") JdbcTemplate bankJdbc) {
        this.bankJdbc = bankJdbc;
    }

    @Override
    public void afterPropertiesSet() {
        for (String[] rule : RULES) ensureDeletedAllowed(rule[0], rule[1]);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-05
     * 기능: 상태 규칙에 DELETED가 이미 있으면 아무것도 하지 않고, 없으면 규칙만 바꿉니다(데이터는 건드리지 않음). 실패해도 서버는 계속 켜집니다.
     */
    void ensureDeletedAllowed(String table, String constraint) {
        try {
            if (allowsDeleted(table, constraint)) return;
            bankJdbc.execute("ALTER TABLE bank_settlement_db." + table
                    + " DROP CHECK " + constraint
                    + ", ADD CONSTRAINT " + constraint + " CHECK (status IN (" + STATUSES + "))");
            log.info("{} 상태 규칙에 DELETED를 추가했습니다.", table);
        } catch (RuntimeException error) {
            // 서버 두 대가 동시에 바꾼 경우처럼 이미 반영됐으면 정상으로 봅니다.
            if (allowsDeletedQuietly(table, constraint)) return;
            log.error("{} 상태 규칙에 DELETED를 추가하지 못했습니다. 템플릿 삭제가 실패할 수 있습니다. 원인: {}",
                    table, error.getClass().getSimpleName());
        }
    }

    private boolean allowsDeleted(String table, String constraint) {
        List<String> clauses = bankJdbc.queryForList("""
                SELECT c.check_clause FROM information_schema.check_constraints c
                JOIN information_schema.table_constraints t
                  ON t.constraint_schema = c.constraint_schema AND t.constraint_name = c.constraint_name
                WHERE c.constraint_schema = 'bank_settlement_db' AND t.table_name = ? AND c.constraint_name = ?
                """, String.class, table, constraint);
        return !clauses.isEmpty() && clauses.get(0).contains("DELETED");
    }

    private boolean allowsDeletedQuietly(String table, String constraint) {
        try {
            return allowsDeleted(table, constraint);
        } catch (RuntimeException ignored) {
            return false;
        }
    }
}
