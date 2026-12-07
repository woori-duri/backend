/**
 * 담당자: 최종관
 * 날짜: 2026-12-07
 * 기능: PG와 은행이 나눠 가진 키로 PG 전문에 HMAC-SHA256 서명을 붙이고, 받은 전문의 서명이 맞는지 확인합니다.
 */
package com.woori.wooriduri.external.service;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
public class PgMessageSigner {
    /** 전문 본문에 함께 담는 서명 항목 이름. 서명 계산에서는 이 항목을 뺀다. */
    static final String FIELD = "signature";

    public enum Result { VALID, UNSIGNED, INVALID, DISABLED }

    private final SecretKeySpec key;
    private final boolean required;
    private final ObjectMapper json;

    PgMessageSigner(@Value("${PG_MESSAGE_SIGNING_KEY_B64:}") String encodedKey,
            @Value("${PG_MESSAGE_SIGNATURE_REQUIRED:false}") boolean required, ObjectMapper json) {
        // 키가 없는 환경(팀원 로컬·젠킨스)은 서명 없이 지금처럼 동작한다.
        this.key = encodedKey.isBlank() ? null : decodeKey(encodedKey.trim());
        if (required && key == null) {
            throw new IllegalArgumentException("PG 전문 서명을 필수로 하려면 PG_MESSAGE_SIGNING_KEY_B64가 필요합니다.");
        }
        this.required = required;
        this.json = json;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-07
     * 기능: 모의 PG가 보낼 전문 본문에 서명 항목을 더한 사본을 돌려줍니다. 키가 없으면 본문을 그대로 돌려줍니다.
     */
    Map<String, Object> sign(Map<String, Object> payload) {
        if (key == null) {
            return payload;
        }
        Map<String, Object> signed = new LinkedHashMap<>(payload);
        signed.remove(FIELD);
        signed.put(FIELD, signature(json.valueToTree(signed)));
        return signed;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-07
     * 기능: 받은 전문의 서명을 같은 키로 다시 계산해 비교하고, 서명이 없거나 다르면 그 결과를 알려 줍니다.
     */
    public Result verify(JsonNode body) {
        if (key == null) {
            return Result.DISABLED;
        }
        JsonNode given = body.path(FIELD);
        if (given.isMissingNode() || given.isNull()) {
            return Result.UNSIGNED;
        }
        if (!given.isTextual()) {
            return Result.INVALID;
        }
        // 시간 차이로 정보가 새지 않게 고정 시간 비교를 쓴다.
        byte[] expected = signature(body).getBytes(StandardCharsets.US_ASCII);
        return MessageDigest.isEqual(expected, given.asText().getBytes(StandardCharsets.US_ASCII))
            ? Result.VALID : Result.INVALID;
    }

    /** 서명이 맞거나, 서명 기능이 꺼졌거나, 필수가 아닐 때의 서명 없는 예전 전문만 받는다. */
    public boolean accepts(Result result) {
        return result == Result.VALID || result == Result.DISABLED || (result == Result.UNSIGNED && !required);
    }

    private String signature(JsonNode body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            return Base64.getEncoder().encodeToString(mac.doFinal(canonical(body, true).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("PG 전문 서명을 계산할 수 없습니다.", exception);
        }
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-07
     * 기능: MySQL JSON 칸이 키 순서와 띄어쓰기를 바꿔 저장해도 같은 값이 나오도록 키를 정렬한 한 줄 JSON으로 바꿉니다.
     */
    static String canonical(JsonNode node, boolean top) {
        if (node.isObject()) {
            List<String> names = node.properties().stream().map(Map.Entry::getKey)
                .filter(name -> !(top && FIELD.equals(name))).sorted().toList();
            StringBuilder out = new StringBuilder("{");
            for (String name : names) {
                if (out.length() > 1) out.append(',');
                out.append(quote(name)).append(':').append(canonical(node.get(name), false));
            }
            return out.append('}').toString();
        }
        if (node.isArray()) {
            StringBuilder out = new StringBuilder("[");
            for (JsonNode item : node) {
                if (out.length() > 1) out.append(',');
                out.append(canonical(item, false));
            }
            return out.append(']').toString();
        }
        return node.isTextual() ? quote(node.asText()) : node.toString();
    }

    private static String quote(String text) {
        StringBuilder out = new StringBuilder("\"");
        for (char c : text.toCharArray()) {
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                default -> {
                    if (c < 0x20) out.append(String.format("\\u%04x", (int) c));
                    else out.append(c);
                }
            }
        }
        return out.append('"').toString();
    }

    private static SecretKeySpec decodeKey(String encodedKey) {
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(encodedKey);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("PG 전문 서명 키는 표준 Base64여야 합니다.");
        }
        if (bytes.length != 32) {
            throw new IllegalArgumentException("PG 전문 서명 키는 디코딩 후 32바이트여야 합니다.");
        }
        return new SecretKeySpec(bytes, "HmacSHA256");
    }
}
