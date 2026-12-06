/**
 * 담당자: 최종관
 * 날짜: 2026-11-26
 * 기능: 명시적으로 실행할 때만 실제 로컬 MySQL에 가상 입금 결과를 남겨 DB 관찰을 돕습니다.
 */
package com.woori.wooriduri.corebank;

// 담당자: 최종관 / 날짜: 2026-12-01
// 테스트용 계좌는 최종 스키마의 필수 검색값에 서로 다른 임의 바이트를 넣는다.

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import com.woori.wooriduri.corebank.dto.CoreDepositCreateRequest;
import com.woori.wooriduri.corebank.service.CoreDepositService;
import static org.junit.jupiter.api.Assertions.*;

// 일반 ./gradlew test에서는 실행하지 않는다. 관찰용 데이터가 자동 생성되는 것을 막는다.
// COREBANK_DEPOSIT_DEMO=true를 지정한 경우에만 실행한다. 이 테스트는 데이터를 의도적으로 보존한다.
@SpringBootTest
@EnabledIfEnvironmentVariable(named = "COREBANK_DEPOSIT_DEMO", matches = "true")
class CoreDepositDemoTest {
    // 기본값은 기존 관찰 데이터다. 영상 재시연 시 안전한 접미사로 별도 가상 데이터를 만든다.
    private String suffix;
    private String reference;
    @Autowired CoreDepositService service;
    @Autowired @Qualifier("bankJdbcTemplate") JdbcTemplate jdbc;

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-26
     * 기능: 가상 계좌에 합산 입금을 반영하고 동일 요청 재시도 후 잔액·원장이 그대로인지 검증합니다.
     */
    @Test
    void depositAndReplayForDatabaseInspection() {
        suffix = System.getenv().getOrDefault("COREBANK_DEPOSIT_DEMO_SUFFIX", "001");
        assertTrue(suffix.matches("[A-Z0-9-]{1,30}"));
        reference = "DEMO-BANK-TRANSFER-" + suffix;
        long fund = demoAccount("SIM-DEMO-FUND-" + suffix, "FUND", "관찰용 공용 재원");
        long clearing = demoAccount("SIM-DEMO-CLEARING-" + suffix, "EXTERNAL_CLEARING", "관찰용 외부자금 상대계정");
        BigDecimal before = balance(fund);
        BigDecimal clearingBefore = balance(clearing);
        int existing = jdbc.queryForObject("SELECT COUNT(*) FROM bank_core_db.core_deposit WHERE bank_transaction_ref=?",
            Integer.class, reference);
        var request = new CoreDepositCreateRequest(reference, "DEMO-PG-BATCH-" + suffix, "DEMO-PG",
            Long.toString(fund), Long.toString(clearing), "6000000", "KRW");
        // HTTP 인증 우회 API를 만들지 않고, 테스트에서 실제 서비스를 직접 호출한다.
        capture("before", fund, clearing);
        var first = service.receive("local-observation-adapter", "DEMO-DEPOSIT-KEY-" + suffix, request);
        BigDecimal after = balance(fund);
        capture("after", fund, clearing);
        assertEquals(before.add(existing == 0 ? new BigDecimal("6000000") : BigDecimal.ZERO), after);
        assertEquals(clearingBefore.subtract(existing == 0 ? new BigDecimal("6000000") : BigDecimal.ZERO), balance(clearing));
        // 같은 서비스 입력을 재실행해도 잔액은 늘지 않고 같은 입금 ID가 반환되는지 확인한다.
        var repeated = service.receive("local-observation-adapter", "DEMO-DEPOSIT-KEY-" + suffix, request);
        capture("replay", fund, clearing);
        assertEquals(first.depositId(), repeated.depositId());
        assertEquals(after, balance(fund));
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM bank_core_db.core_ledger_entry WHERE deposit_id=?",
            Integer.class, first.depositId()));
        assertEquals("PENDING", first.reconciliationStatus());
        // 실제 인증 정보가 아닌 관찰용 가상 데이터의 ID·금액만 출력한다.
        System.out.printf("DEMO fund_id=%d clearing_id=%d deposit_id=%s before=%s after=%s replay_after=%s%n",
            fund, clearing, first.depositId(), before.toPlainString(), after.toPlainString(), balance(fund).toPlainString());
    }

    // 고정된 관찰용 계좌번호만 찾는다. 기존 다른 계좌를 사용하거나 변경하지 않는다.
    private long demoAccount(String number, String type, String holder) {
        var ids = jdbc.queryForList("SELECT account_id FROM bank_core_db.core_account WHERE account_number=?", Long.class, number);
        if (ids.isEmpty()) {
            jdbc.update("""
                INSERT INTO bank_core_db.core_account
                  (owner_type, owner_ref, account_number, balance, held_balance, status, updated_at, holder_name, account_number_hmac)
                VALUES (?, 'LOCAL-DEMO', ?, 0, 0, 'ACTIVE', UTC_TIMESTAMP(3), ?, RANDOM_BYTES(32))
                """, type, number, holder);
        }
        var row = jdbc.queryForMap("SELECT account_id, owner_type, owner_ref FROM bank_core_db.core_account WHERE account_number=?", number);
        assertEquals(type, row.get("owner_type"));
        assertEquals("LOCAL-DEMO", row.get("owner_ref"));
        return ((Number) row.get("account_id")).longValue();
    }
    private BigDecimal balance(long id) {
        return jdbc.queryForObject("SELECT balance FROM bank_core_db.core_account WHERE account_id=?", BigDecimal.class, id);
    }
    /**
     * 담당자: 최종관
     * 날짜: 2026-11-26
     * 기능: 영상용 출력 경로가 지정된 경우에만 해당 가상 계좌의 실제 DB 조회 결과를 JSON으로 저장합니다.
     */
    private void capture(String stage, long fund, long clearing) {
        String directory = System.getenv("COREBANK_DEPOSIT_EVIDENCE");
        if (directory == null || directory.isBlank()) return;
        var evidence = new java.util.LinkedHashMap<String, Object>();
        evidence.put("stage", stage);
        evidence.put("captured_at_utc", java.time.Instant.now().toString());
        evidence.put("bank_transaction_ref", reference);
        evidence.put("fund_id", fund);
        evidence.put("clearing_id", clearing);
        evidence.put("accounts", rows("SELECT account_id, owner_type, balance, held_balance FROM bank_core_db.core_account WHERE account_id IN (?, ?) ORDER BY account_id", fund, clearing));
        evidence.put("deposits", rows("SELECT deposit_id, bank_transaction_ref, amount, deposit_status, reconciliation_status, deposited_at FROM bank_core_db.core_deposit WHERE bank_transaction_ref=?", reference));
        evidence.put("ledger", rows("""
            SELECT l.entry_id, l.deposit_id, l.account_id, l.entry_side, l.amount, l.balance_after
            FROM bank_core_db.core_ledger_entry l JOIN bank_core_db.core_deposit d ON l.deposit_id=d.deposit_id
            WHERE d.bank_transaction_ref=? ORDER BY l.entry_id
            """, reference));
        try {
            var path = java.nio.file.Path.of(directory);
            java.nio.file.Files.createDirectories(path);
            String json = tools.jackson.databind.json.JsonMapper.builder().build().writeValueAsString(evidence);
            java.nio.file.Files.writeString(path.resolve(stage + ".json"), json);
        } catch (Exception exception) { throw new IllegalStateException("시연 결과 저장에 실패했습니다.", exception); }
    }

    // 숫자·시간을 문자열로 보존하여 영상에서 DB 실제 값을 정밀도 손실 없이 표시한다.
    // 쿼리는 위에서 생성한 가상 계좌와 그 은행 거래번호만 대상으로 한다.
    private java.util.List<java.util.Map<String, String>> rows(String sql, Object... args) {
        return jdbc.queryForList(sql, args).stream().map(row -> {
            java.util.Map<String, String> values = new java.util.LinkedHashMap<>();
            row.forEach((key, value) -> values.put(key, value == null ? "" : value.toString()));
            return values;
        }).toList();
    }

}
