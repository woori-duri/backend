/**
 * 담당자: 최종관
 * 날짜: 2026-12-03
 * 기능: 시연 시작 시점의 은행·PG·플랫폼 데이터를 별도 스키마에 복사해 두고 초기화할 때 그대로 되돌립니다.
 */
package com.woori.wooriduri.external.service;

import java.util.List;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** 팀 스키마의 테이블 구조는 바꾸지 않는다. 테이블 이름은 DB 목록에서 읽으므로 새 테이블도 자동으로 포함된다. */
@Service
public class DemoSnapshotService {
    private static final String PREFIX = "wooriduri_demo_";
    private final List<Source> sources;

    public DemoSnapshotService(@Qualifier("bankJdbcTemplate") JdbcTemplate bank,
            @Qualifier("pgJdbcTemplate") JdbcTemplate pg, @Qualifier("platformJdbcTemplate") JdbcTemplate platform) {
        // 은행을 마지막에 되돌린다. 앞에서 실패하면 은행의 진행 기록이 남아 초기화를 다시 실행할 수 있다.
        sources = List.of(new Source(pg, List.of("pg_db")), new Source(platform, List.of("platform_db")),
            new Source(bank, List.of("bank_core_db", "bank_interface_db", "bank_settlement_db", "bank_analytics_db")));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-03
     * 기능: 현재 데이터를 시작 상태로 복사하며 이전에 저장한 시작 상태는 교체합니다.
     */
    public void save() {
        for (Source source : sources) {
            for (String schema : source.schemas()) {
                source.jdbc().execute("DROP DATABASE IF EXISTS `" + PREFIX + schema + "`");
                source.jdbc().execute("CREATE DATABASE `" + PREFIX + schema + "`");
                for (String table : tables(source.jdbc(), schema)) {
                    String copy = "`" + PREFIX + schema + "`.`" + table + "`";
                    String original = "`" + schema + "`.`" + table + "`";
                    source.jdbc().execute("CREATE TABLE " + copy + " LIKE " + original);
                    source.jdbc().update("INSERT INTO " + copy + " SELECT * FROM " + original);
                }
            }
        }
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-03
     * 기능: 저장한 시작 상태로 DB별 한 트랜잭션 안에서 되돌리고, 테이블 구성이 달라졌으면 아무것도 지우지 않고 거절합니다.
     */
    public void restore() {
        for (Source source : sources) {
            for (String schema : source.schemas()) {
                if (!tables(source.jdbc(), schema).equals(tables(source.jdbc(), PREFIX + schema))) {
                    throw new DemoRuleException("SNAPSHOT_OUTDATED", "시작 상태를 저장한 뒤 DB 테이블이 바뀌어 초기화할 수 없습니다.");
                }
            }
        }
        for (Source source : sources) {
            var transaction = new TransactionTemplate(new JdbcTransactionManager(source.jdbc().getDataSource()));
            transaction.executeWithoutResult(status -> restore(source));
        }
    }

    private static void restore(Source source) {
        // 테이블 사이의 참조 순서와 관계없이 같은 시점의 데이터로 바꾼다. 설정은 이 연결에만 적용된다.
        source.jdbc().execute("SET FOREIGN_KEY_CHECKS = 0");
        try {
            for (String schema : source.schemas()) {
                for (String table : tables(source.jdbc(), schema)) {
                    String original = "`" + schema + "`.`" + table + "`";
                    // TRUNCATE는 롤백할 수 없으므로 DELETE를 쓴다.
                    source.jdbc().update("DELETE FROM " + original);
                    source.jdbc().update("INSERT INTO " + original + " SELECT * FROM `" + PREFIX + schema + "`.`" + table + "`");
                }
            }
        } finally {
            source.jdbc().execute("SET FOREIGN_KEY_CHECKS = 1");
        }
    }

    private static List<String> tables(JdbcTemplate jdbc, String schema) {
        return jdbc.queryForList("""
            SELECT table_name FROM information_schema.tables
            WHERE table_schema = ? AND table_type = 'BASE TABLE' ORDER BY table_name
            """, String.class, schema);
    }

    private record Source(JdbcTemplate jdbc, List<String> schemas) {}
}
