/**
 * 담당자: 최종관
 * 날짜: 2026-12-05
 * 기능: 은행 DB에서 계좌 상세·목록과 종류별 잔액 합계를 조회하고 응답의 계좌번호를 가립니다.
 */
package com.woori.wooriduri.corebank.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.woori.wooriduri.corebank.dto.CoreAccountListResponse;
import com.woori.wooriduri.corebank.dto.CoreAccountResponse;

// Spring이 DB 접근 객체로 등록한다. SQL 실행 책임은 이 클래스에 모은다.
@Repository
public class CoreAccountQueryRepository {
    // 계좌는 응답의 account_id로 구분하므로 일반 조회에는 번호의 일부분도 보내지 않는다.
    private static final String MASKED_ACCOUNT_NUMBER = "********";

    // JdbcTemplate은 연결 획득, SQL 실행, 결과 읽기, 자원 정리를 도와주는 Spring 도구다.
    private final JdbcTemplate bankJdbcTemplate;

    // @Qualifier는 여러 JdbcTemplate 중 이름이 bankJdbcTemplate인 객체를 지정한다.
    public CoreAccountQueryRepository(@Qualifier("bankJdbcTemplate") JdbcTemplate bankJdbcTemplate) {
        // 세 DB 중 은행 연결을 명시적으로 선택한다. PG·플랫폼 연결을 사용하면 안 된다.
        this.bankJdbcTemplate = bankJdbcTemplate;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 내부 계좌 ID로 계좌를 찾아 번호 전체를 가린 응답을 만듭니다.
     */
    // Optional<CoreAccountResponse>: 계좌가 있으면 응답 객체를 담고, 없으면 비어 있는 결과를 반환한다.
    public Optional<CoreAccountResponse> findById(long accountId) {
        // 기본 연결 스키마가 정산 DB이므로 계정계 스키마를 SQL에 명시한다.
        // ?에 값을 바인딩한다. 사용자 입력을 SQL 문자열에 이어 붙이지 않는다.
        // SELECT는 읽을 컬럼, FROM은 대상 테이블, WHERE는 조회 조건이다.
        // account_id는 PK이므로 한 계좌만 조회된다. 잔액을 변경하는 UPDATE는 실행하지 않는다.
        // var는 오른쪽 식으로 변수 타입을 추론한다. rows에는 변환한 조회 결과 목록이 들어간다.
        // 세 개의 큰따옴표는 여러 줄 SQL을 쓰는 Java 텍스트 블록 문법이다.
        // (rs, rowNum) -> 는 조회된 각 행을 응답 객체로 바꾸는 함수다.
        // rs는 현재 행의 값, rowNum은 결과 목록에서의 행 번호다(계좌 ID가 아니다).
        var rows = bankJdbcTemplate.query("""
            SELECT account_id, owner_type, owner_ref,
                   balance, held_balance, status, updated_at, holder_name
            FROM bank_core_db.core_account
            WHERE account_id = ?
            """, (rs, rowNum) -> new CoreAccountResponse(
                // DB의 정수 ID를 문자열로 변환한다. 큰 ID도 프론트에서 정밀도를 잃지 않게 한다.
                Long.toString(rs.getLong("account_id")),
                rs.getString("owner_type"), rs.getString("owner_ref"),
                // 암호문과 평문 모두 읽지 않아 조회 경로에 복호화 키가 필요 없다.
                MASKED_ACCOUNT_NUMBER,
                // DECIMAL은 BigDecimal로 정확히 읽고 지수 표기가 없는 문자열로 반환한다.
                // double로 변환하지 않으므로 큰 원화 금액도 소수점 오차 없이 전달한다.
                rs.getBigDecimal("balance").toPlainString(),
                rs.getBigDecimal("held_balance").toPlainString(), rs.getString("status"),
                // DATETIME은 시간대가 없으므로 프로젝트의 UTC 저장 규칙에 따라 해석한다.
                rs.getObject("updated_at", java.time.LocalDateTime.class)
                    .toInstant(ZoneOffset.UTC).toString(),
                rs.getString("holder_name")), accountId);
        // 목록을 순회 가능한 흐름(stream)으로 바꾼 뒤 첫 결과를 Optional로 반환한다.
        // 결과가 없으면 Optional.empty가 되고, 서비스가 이를 404로 변환한다.
        return rows.stream().findFirst();
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-05
     * 기능: 종류(owner_type)로 거른 계좌 목록을 종류·번호 순으로 한 페이지씩 조회합니다. 계좌번호는 가립니다.
     */
    public CoreAccountListResponse findPage(String ownerType, int page, int size) {
        String where = ownerType == null ? "" : " WHERE owner_type = ?";
        List<Object> args = new ArrayList<>();
        if (ownerType != null) args.add(ownerType);
        long total = bankJdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM bank_core_db.core_account" + where, Long.class, args.toArray());
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(size);
        pageArgs.add((long) page * size);
        var items = bankJdbcTemplate.query("""
            SELECT account_id, owner_type, owner_ref,
                   balance, held_balance, status, updated_at, holder_name
            FROM bank_core_db.core_account""" + where + " ORDER BY owner_type, account_id LIMIT ? OFFSET ?",
            (rs, rowNum) -> toResponse(rs), pageArgs.toArray());
        var summary = bankJdbcTemplate.query("""
            SELECT owner_type, COUNT(*) accounts, SUM(balance) balance, SUM(held_balance) held_balance
            FROM bank_core_db.core_account GROUP BY owner_type ORDER BY owner_type
            """, (rs, rowNum) -> new CoreAccountListResponse.TypeSummary(rs.getString("owner_type"),
                rs.getLong("accounts"), rs.getBigDecimal("balance").toPlainString(),
                rs.getBigDecimal("held_balance").toPlainString()));
        return new CoreAccountListResponse(items, page, size, total, summary);
    }

    private static CoreAccountResponse toResponse(ResultSet rs) throws SQLException {
        return new CoreAccountResponse(
            Long.toString(rs.getLong("account_id")),
            rs.getString("owner_type"), rs.getString("owner_ref"),
            MASKED_ACCOUNT_NUMBER,
            rs.getBigDecimal("balance").toPlainString(),
            rs.getBigDecimal("held_balance").toPlainString(), rs.getString("status"),
            rs.getObject("updated_at", java.time.LocalDateTime.class).toInstant(ZoneOffset.UTC).toString(),
            rs.getString("holder_name"));
    }
}
