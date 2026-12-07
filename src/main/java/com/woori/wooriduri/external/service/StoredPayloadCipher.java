/**
 * 담당자: 최종관
 * 날짜: 2026-12-07
 * 기능: 대외계가 보관하는 PG 전문 원문의 재원 계좌번호를 계좌 테이블과 같은 AES-256-GCM 키로 암호화하고, 분쟁 확인 때 되돌립니다.
 */
package com.woori.wooriduri.external.service;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@Component
class StoredPayloadCipher {
    /** 암호문 앞에 붙여 평문 계좌번호와 구분한다. 형식은 Base64(nonce|ciphertext|tag)다. */
    static final String PREFIX = "ENC:v1:";
    private static final String FIELD = "account_ref";
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final SecretKeySpec key;
    private final ObjectMapper json;

    StoredPayloadCipher(@Value("${ACCOUNT_AES_KEY_B64:}") String encodedKey, ObjectMapper json) {
        // 키가 없는 환경은 지금처럼 원문 그대로 보관한다.
        this.key = encodedKey.isBlank() ? null : decodeKey(encodedKey.trim());
        this.json = json;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-07
     * 기능: 보관할 전문의 계좌번호 항목만 암호문으로 바꾼 JSON을 돌려줍니다. 업무 검증과 중복 판단은 바꾸기 전 원문으로 합니다.
     */
    String protect(String payload) {
        if (key == null) {
            return payload;
        }
        JsonNode body = json.readTree(payload);
        JsonNode account = body.path(FIELD);
        if (!body.isObject() || !account.isTextual() || account.asText().startsWith(PREFIX)) {
            return payload;
        }
        ((ObjectNode) body).put(FIELD, encrypt(account.asText()));
        return json.writeValueAsString(body);
    }

    String encrypt(String plain) {
        try {
            byte[] nonce = new byte[NONCE_BYTES];
            RANDOM.nextBytes(nonce);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
            byte[] sealed = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            return PREFIX + Base64.getEncoder().encodeToString(
                ByteBuffer.allocate(nonce.length + sealed.length).put(nonce).put(sealed).array());
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("전문 계좌번호를 암호화할 수 없습니다.", exception);
        }
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-07
     * 기능: 보관된 암호문을 키로 되돌립니다. 키가 다르거나 암호문이 바뀌었으면 GCM 검증에서 실패합니다.
     */
    String decrypt(String stored) {
        if (!stored.startsWith(PREFIX)) {
            return stored;
        }
        try {
            byte[] packed = Base64.getDecoder().decode(stored.substring(PREFIX.length()));
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, packed, 0, NONCE_BYTES));
            return new String(cipher.doFinal(packed, NONCE_BYTES, packed.length - NONCE_BYTES), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("전문 계좌번호를 복호화할 수 없습니다.", exception);
        }
    }

    private static SecretKeySpec decodeKey(String encodedKey) {
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(encodedKey);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("계좌 암호화 키는 표준 Base64여야 합니다.");
        }
        if (bytes.length != 32) {
            throw new IllegalArgumentException("계좌 암호화 키는 디코딩 후 32바이트여야 합니다.");
        }
        return new SecretKeySpec(bytes, "AES");
    }
}
