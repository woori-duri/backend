/**
 * 담당자: 최종관
 * 날짜: 2026-12-05
 * 기능: 은행 DB에서 로그인 계정과 연결된 플랫폼·입점사 이름을 조회합니다.
 */
package com.woori.wooriduri.login.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import com.woori.wooriduri.login.entity.UserAccount;

@Repository
public class UserAccountRepository {
    private static final String SELECT = """
            SELECT u.user_id, u.username, u.password_hash, u.role, u.is_active,
                   u.platform_id, p.platform_name, u.merchant_id, m.merchant_name
            FROM bank_settlement_db.user_account u
            LEFT JOIN bank_settlement_db.platform p ON p.platform_id = u.platform_id
            LEFT JOIN bank_settlement_db.merchant m ON m.merchant_id = u.merchant_id
            """;

    private final JdbcTemplate bank;

    // 계정은 은행 DB에만 있으므로 bank DataSource를 명시해서 사용합니다.
    public UserAccountRepository(@Qualifier("bankJdbcTemplate") JdbcTemplate bank) {
        this.bank = bank;
    }

    public Optional<UserAccount> findByUsername(String username) {
        return bank.query(SELECT + " WHERE u.username = ?", this::map, username).stream().findFirst();
    }

    public Optional<UserAccount> findById(long userId) {
        return bank.query(SELECT + " WHERE u.user_id = ?", this::map, userId).stream().findFirst();
    }

    private UserAccount map(ResultSet rs, int row) throws SQLException {
        return new UserAccount(
                rs.getLong("user_id"),
                rs.getString("username"),
                rs.getString("password_hash"),
                rs.getString("role"),
                rs.getBoolean("is_active"),
                rs.getObject("platform_id", Long.class),
                rs.getString("platform_name"),
                rs.getObject("merchant_id", Long.class),
                rs.getString("merchant_name"));
    }
}
