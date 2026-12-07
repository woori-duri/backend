/**
 * 담당자: 최종관
 * 날짜: 2026-12-07
 * 기능: PG 전문 서명이 저장 형태가 바뀌어도 통과하고, 금액 변조·다른 키·서명 없는 전문을 설정에 맞게 거부하는지 검증합니다.
 */
package com.woori.wooriduri.external.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.woori.wooriduri.external.service.PgMessageSigner.Result;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class PgMessageSignerTest {
    private final ObjectMapper json = new ObjectMapper();
    // 테스트마다 새로 만드는 임의 키. 실제 키가 아니다.
    private final String key = randomKey();
    private final PgMessageSigner signer = new PgMessageSigner(key, false, json);

    @Test
    void acceptsSignedMessageEvenWhenStoredWithDifferentKeyOrderAndSpacing() {
        String sent = json.writeValueAsString(signer.sign(remittance("330000")));
        // MySQL JSON 칸처럼 키 순서와 띄어쓰기가 바뀐 형태를 흉내 낸다.
        ObjectNode original = (ObjectNode) json.readTree(sent);
        ObjectNode reordered = json.createObjectNode();
        List<String> names = original.properties().stream().map(Map.Entry::getKey).toList();
        for (int i = names.size() - 1; i >= 0; i--) {
            reordered.set(names.get(i), original.get(names.get(i)));
        }
        String stored = reordered.toPrettyString();

        assertEquals(Result.VALID, signer.verify(json.readTree(stored)));
    }

    @Test
    void rejectsTamperedAmountAndForeignKey() {
        ObjectNode body = json.valueToTree(signer.sign(remittance("330000")));
        body.put("amount", "3300000");
        assertEquals(Result.INVALID, signer.verify(body));
        assertFalse(signer.accepts(Result.INVALID));

        // 공유 키를 모르는 쪽이 만든 서명도 맞지 않는다.
        var forger = new PgMessageSigner(randomKey(), false, json);
        assertEquals(Result.INVALID, signer.verify(json.valueToTree(forger.sign(remittance("330000")))));
    }

    @Test
    void unsignedOldMessagePassesOnlyWhenSignatureIsOptional() {
        var unsigned = json.valueToTree(remittance("330000"));
        assertEquals(Result.UNSIGNED, signer.verify(unsigned));
        assertTrue(signer.accepts(Result.UNSIGNED));
        assertFalse(new PgMessageSigner(key, true, json).accepts(Result.UNSIGNED));
    }

    @Test
    void withoutKeyBehavesAsBefore() {
        var off = new PgMessageSigner("", false, json);
        Map<String, Object> payload = remittance("330000");
        assertSame(payload, off.sign(payload));
        assertEquals(Result.DISABLED, off.verify(json.valueToTree(payload)));
        assertTrue(off.accepts(Result.DISABLED));
        assertThrows(IllegalArgumentException.class, () -> new PgMessageSigner("", true, json));
        assertThrows(IllegalArgumentException.class, () -> new PgMessageSigner("c2hvcnQ=", false, json));
    }

    private static Map<String, Object> remittance(String amount) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("pg_id", "PG-001");
        body.put("account_ref", "SIM-FUND-1001");
        body.put("batch_id", "B-1203-01");
        body.put("bank_transaction_ref", "BT-1");
        body.put("amount", amount);
        body.put("currency", "KRW");
        body.put("items", List.of(Map.of("payment_id", "PAY-A", "statement_amount", "56000")));
        return body;
    }

    private static String randomKey() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }
}
