/**
 * 담당자: 최종관
 * 날짜: 2026-11-26
 * 기능: 입금 처리 도중 고의 장애를 발생시키고 MySQL 전체 롤백 결과를 보존하여 관찰합니다.
 */
package com.woori.wooriduri.corebank;

// 담당자: 최종관 / 날짜: 2026-12-01
// 테스트용 계좌는 최종 스키마의 필수 검색값에 서로 다른 임의 바이트를 넣는다.

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.HexFormat;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import com.woori.wooriduri.corebank.dto.CoreDepositCreateRequest;
import com.woori.wooriduri.corebank.repository.CoreDepositRepository;
import com.woori.wooriduri.corebank.service.CoreDepositService;
import static org.junit.jupiter.api.Assertions.*;

// 테스트 전체에 @Transactional을 붙이지 않는다. 실제 서비스가 롤백하는지 확인하기 위해서다.
// 일반 테스트 때 자동 실행하지 않는다. 관찰용 가상 계좌는 DB에 보존한다.
@SpringBootTest
@EnabledIfEnvironmentVariable(named = "COREBANK_ROLLBACK_DEMO", matches = "true")
class CoreDepositRollbackDemoTest {
    @Autowired @Qualifier("bankJdbcTemplate") JdbcTemplate jdbc;
    @Autowired @Qualifier("bankDataSource") DataSource bankDataSource;
    private static final String REF = "DEMO-TRX-BANK-001";
    private static final String ACTOR = "local-transaction-observer";
    private static final String KEY = "DEMO-TRX-KEY-001";

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-26
     * 기능: 첫 원장 저장 후 두 번째 원장에서 실패시켜 입금·잔액·원장·요청 키의 롤백을 검증합니다.
     */
    @Test
    void rollsBackAfterBalancesAndFirstLedgerWereWritten() throws Exception {
        long fund = account("SIM-TRX-FUND-001", "FUND");
        long counter = account("SIM-TRX-CLEARING-001", "EXTERNAL_CLEARING");
        assertEquals(BigDecimal.ZERO, balance(fund));
        assertEquals(BigDecimal.ZERO, balance(counter));
        assertEquals(0, deposits());
        assertEquals(0, requestKeys());
        // 실제 Repository를 상속하고, 원장 저장 중 한 지점에서만 테스트용 장애를 주입한다.
        // 그 전에 수행하는 INSERT·UPDATE는 가짜 처리가 아니라 실제 MySQL 쓰기다.
        var failingRepository = new CoreDepositRepository(jdbc) {
            @Override
            public void insertLedger(long deposit, long account, String side, BigDecimal amount,
                                     BigDecimal after, LocalDateTime now) {
                if ("CREDIT".equals(side)) {
                    // 이 조회는 서비스의 동일 트랜잭션 안이므로 아직 커밋되지 않은 변경을 볼 수 있다.
                    // 외부 DB 연결에서는 이 중간 값이 확정된 잔액처럼 보이지 않는다.
                    assertEquals(new BigDecimal("6000000"), balance(fund));
                    assertEquals(new BigDecimal("-6000000"), balance(counter));
                    assertEquals(1, deposits());
                    assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM bank_core_db.core_ledger_entry WHERE deposit_id=?", Integer.class, deposit));
                    System.out.println("TRX STEP 1 | transaction running: deposit=1, ledger=1 (NOT COMMITTED)");
                    System.out.println("TRX STEP 2 | inside transaction: fund=6000000, counter=-6000000 (NOT COMMITTED)");
                    System.out.println("TRX STEP 3 | inject failure BEFORE second ledger insert");
                    throw new DataAccessResourceFailureException("deliberate test-only second-ledger failure");
                }
                super.insertLedger(deposit, account, side, amount, after, now);
            }
        };
        var service = new CoreDepositService(failingRepository, bankDataSource);
        var body = new CoreDepositCreateRequest(REF, "DEMO-TRX-BATCH-001", "DEMO-TRX-PG",
            Long.toString(fund), Long.toString(counter), "6000000", "KRW");
        // 예외 발생이 이번 테스트의 기대 결과다. 예외가 없으면 테스트가 실패한다.
        assertThrows(DataAccessResourceFailureException.class, () -> service.receive(ACTOR, KEY, body));
        // service.receive에서 예외가 전달되기 전에 트랜잭션 롤백이 끝난다.
        // 새 DB 조회로 원래 잔액과 행 개수로 돌아왔는지 검사한다.
        assertEquals(BigDecimal.ZERO, balance(fund));
        assertEquals(BigDecimal.ZERO, balance(counter));
        assertEquals(0, deposits());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM bank_core_db.core_ledger_entry WHERE account_id IN (?, ?)", Integer.class, fund, counter));
        assertEquals(0, requestKeys());
        System.out.println("TRX STEP 4 | after rollback: fund=0, counter=0");
        System.out.println("TRX STEP 5 | after rollback: deposit=0, ledger=0, request_key=0");
        System.out.println("TRX RESULT | PASS: every write was rolled back; no manual DELETE or balance reset");
    }

    // 관찰용 계좌만 준비한다. 기존 계좌는 초기화하거나 삭제하지 않는다.
    private long account(String number, String type) {
        var ids = jdbc.queryForList("SELECT account_id FROM bank_core_db.core_account WHERE account_number=?", Long.class, number);
        if (ids.isEmpty()) jdbc.update("""
            INSERT INTO bank_core_db.core_account
              (owner_type,owner_ref,account_number,balance,held_balance,status,updated_at,holder_name, account_number_hmac)
            VALUES (?, 'LOCAL-TRX-DEMO', ?, 0, 0, 'ACTIVE', UTC_TIMESTAMP(3), 'Transaction demo', RANDOM_BYTES(32))
            """, type, number);
        var row = jdbc.queryForMap("SELECT account_id,owner_type,owner_ref FROM bank_core_db.core_account WHERE account_number=?", number);
        assertEquals(type, row.get("owner_type"));
        assertEquals("LOCAL-TRX-DEMO", row.get("owner_ref"));
        return ((Number) row.get("account_id")).longValue();
    }
    private BigDecimal balance(long account) {
        return jdbc.queryForObject("SELECT balance FROM bank_core_db.core_account WHERE account_id=?", BigDecimal.class, account);
    }
    private int deposits() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM bank_core_db.core_deposit WHERE bank_transaction_ref=?", Integer.class, REF);
    }
    private int requestKeys() throws Exception {
        return jdbc.queryForObject("SELECT COUNT(*) FROM bank_core_db.core_deposit_request WHERE actor_hash=? AND key_hash=?",
            Integer.class, hash(ACTOR), hash(KEY));
    }
    // 본체와 같은 길이 포함 SHA-256으로 이번 테스트의 요청 키만 조회한다.
    private String hash(String value) throws Exception {
        var digest = MessageDigest.getInstance("SHA-256");
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        digest.update(ByteBuffer.allocate(4).putInt(bytes.length).array());
        return HexFormat.of().formatHex(digest.digest(bytes));
    }
}
