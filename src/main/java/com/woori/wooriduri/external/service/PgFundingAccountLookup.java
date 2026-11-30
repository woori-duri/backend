/**
 * 담당자: 최종관
 * 날짜: 2026-11-30
 * 기능: PG 전문의 계좌번호로 등록된 은행 재원 계좌와 외부자금 상대계정을 찾습니다.
 */
package com.woori.wooriduri.external.service;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import java.util.List;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
class PgFundingAccountLookup {
    private final JdbcTemplate bank;
    private final String lookupColumn;
    private final SecretKeySpec lookupKey;

    PgFundingAccountLookup(@Qualifier("bankJdbcTemplate") JdbcTemplate bank,
            @Value("${ACCOUNT_LOOKUP_KEY_B64:}") String encodedKey) {
        this.bank = bank;
        // 기존 평문 목데이터로 실행하는 환경도 유지한다. 암호화 환경에는 검색 키를 주입한다.
        lookupKey = encodedKey.isEmpty() ? null : decodeKey(encodedKey);
        lookupColumn = lookupKey == null ? "account_number" : "account_number_hmac";
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 플랫폼·PG·MID와 전문의 계좌번호가 모두 맞는 재원 계좌만 찾습니다.
     */
    List<String> findFund(String platform, String pgId, String mid, String account, boolean lock) {
        // 등록 행의 fund_account_id를 따라가고 계좌번호 검색값은 해당 계좌와 대조한다.
        String sql = """
            SELECT a.account_id FROM bank_interface_db.interface_platform i
            JOIN bank_settlement_db.platform p ON p.platform_id = i.platform_id
            JOIN bank_core_db.core_account a ON a.account_id = i.fund_account_id
            WHERE p.platform_code = ? AND i.pg_id = ? AND i.pg_merchant_id = ?
              AND a.owner_type = 'FUND' AND a.%s = ?
            """.formatted(lookupColumn);
        return bank.queryForList(lock ? sql + " FOR UPDATE" : sql, String.class,
            platform, pgId, mid, lookupValue(account));
    }

    List<String> findClearing() {
        return bank.queryForList("""
            SELECT account_id FROM bank_core_db.core_account
            WHERE owner_type = 'EXTERNAL_CLEARING' AND %s = ?
            """.formatted(lookupColumn), String.class, lookupValue("SIM-CLEARING-001"));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 목데이터 규격에 맞춰 원본 문자열의 UTF-8 바이트로 검색용 HMAC을 계산합니다.
     */
    private Object lookupValue(String accountNumber) {
        if (lookupKey == null) {
            return accountNumber;
        }
        try {
            // Mac은 공유하지 않는다. 입력의 공백·하이픈은 팀 규격대로 그대로 사용한다.
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(lookupKey);
            return mac.doFinal(accountNumber.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("계좌 검색값을 계산할 수 없습니다.", exception);
        }
    }

    private static SecretKeySpec decodeKey(String encodedKey) {
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(encodedKey);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("계좌 검색 키는 표준 Base64여야 합니다.");
        }
        if (bytes.length != 32) {
            throw new IllegalArgumentException("계좌 검색 키는 디코딩 후 32바이트여야 합니다.");
        }
        return new SecretKeySpec(bytes, "HmacSHA256");
    }
}
