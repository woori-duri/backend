/**
 * 담당자: 최종관
 * 날짜: 2026-12-07
 * 기능: 보관 원문의 계좌번호만 암호문으로 바뀌고 키로 되돌릴 수 있으며, 키가 없으면 원문을 그대로 두는지 검증합니다.
 */
package com.woori.wooriduri.external.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.security.SecureRandom;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class StoredPayloadCipherTest {
    private static final String PAYLOAD =
        "{\"pg_id\":\"PG-001\",\"account_ref\":\"SIM-FUND-1001\",\"declared_amount\":\"330000\"}";
    private final ObjectMapper json = new ObjectMapper();
    private final StoredPayloadCipher cipher = new StoredPayloadCipher(randomKey(), json);

    @Test
    void encryptsOnlyAccountAndCanRevealIt() {
        JsonNode stored = json.readTree(cipher.protect(PAYLOAD));
        String account = stored.path("account_ref").asText();

        assertTrue(account.startsWith(StoredPayloadCipher.PREFIX));
        assertEquals("SIM-FUND-1001", cipher.decrypt(account));
        assertEquals("330000", stored.path("declared_amount").asText());
        // 같은 계좌번호도 매번 다른 암호문이 나와 원문끼리 비교해 계좌를 추측할 수 없다.
        assertNotEquals(account, json.readTree(cipher.protect(PAYLOAD)).path("account_ref").asText());
        // 이미 암호화한 원문은 다시 암호화하지 않는다.
        String once = cipher.protect(PAYLOAD);
        assertEquals(once, cipher.protect(once));
    }

    @Test
    void otherKeyCannotReveal() {
        String account = json.readTree(cipher.protect(PAYLOAD)).path("account_ref").asText();
        var other = new StoredPayloadCipher(randomKey(), json);
        assertThrows(IllegalStateException.class, () -> other.decrypt(account));
    }

    @Test
    void withoutKeyKeepsPayload() {
        assertEquals(PAYLOAD, new StoredPayloadCipher("", json).protect(PAYLOAD));
    }

    private static String randomKey() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }
}
