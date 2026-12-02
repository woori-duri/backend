/**
 * 담당자: 김다윤
 * 날짜: 2026-12-03
 * 기능: 실제 은행 DB에서 아이템의 승인 계약 연결과 계약 미확인 보류 및 판본 보존을 검증합니다.
 */
package com.woori.wooriduri.settlement.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@Transactional
class SettlementRequestContractIntegrationTest {
    @Autowired @Qualifier("bankJdbcTemplate") JdbcTemplate bank;
    @Autowired SettlementRequestRepository repository;
    @Autowired SettlementEligibilityRepository eligibility;
    private long platform;
    private long merchant;
    private long template;
    private long reviewer;
    private long request;
    private long trade;

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-03
     * 기능: 기존 목데이터와 분리된 플랫폼·입점사·완료 대사 거래를 준비하고 종료 시 롤백합니다.
     */
    @BeforeEach
    void prepareMatchedTrade() {
        String code = "CT-" + UUID.randomUUID().toString().replace("-", "").substring(0, 24);
        long industry = insert("""
            INSERT INTO bank_settlement_db.industry (industry_code,industry_name,is_active)
            VALUES (?, '계약 연결 테스트', 1)
            """, code);
        platform = insert("""
            INSERT INTO bank_settlement_db.platform (platform_code,platform_name,industry_id,status,created_at)
            VALUES (?, '계약 연결 테스트', ?, 'ACTIVE', UTC_TIMESTAMP(3))
            """, code, industry);
        merchant = insert("""
            INSERT INTO bank_settlement_db.merchant
            (platform_id,external_merchant_id,merchant_code,merchant_name,status,created_at)
            VALUES (?, 'TEST', 'TEST', '테스트 입점사', 'ACTIVE', UTC_TIMESTAMP(3))
            """, platform);
        reviewer = insert("""
            INSERT INTO bank_settlement_db.user_account (username,password_hash,role,is_active,created_at)
            VALUES (?, 'test-only-not-a-login-hash', 'BANK_ADMIN', 1, UTC_TIMESTAMP(3))
            """, code);
        long industryTemplate = insert("""
            INSERT INTO bank_settlement_db.industry_template
            (industry_id,version,status,approved_by,approved_at,recipients,fee_policy,confirm_rule,settlement_cycle,custom_fields,law_refs)
            VALUES (?, 'V1', 'APPROVED', ?, UTC_TIMESTAMP(3), '[]', '{}', '{}', '{}', '[]', '[]')
            """, industry, reviewer);
        template = insert("""
            INSERT INTO bank_settlement_db.platform_template
            (platform_id,industry_template_id,version,status,override_fields,final_fields,approved_by,approved_at,created_at)
            VALUES (?, ?, 'V1', 'APPROVED', '{}', '{}', ?, UTC_TIMESTAMP(3), UTC_TIMESTAMP(3))
            """, platform, industryTemplate, reviewer);
        long message = insert("""
            INSERT INTO bank_interface_db.interface_message
            (direction,peer_type,peer_id,message_type,external_id,payload,payload_hash,status,created_at)
            VALUES ('IN','PLATFORM',?,'PLATFORM_ORDER',?,'{}',REPEAT('a',64),'APPLIED',UTC_TIMESTAMP(3))
            """, code, code);
        long order = insert("""
            INSERT INTO bank_interface_db.interface_platform_order
            (source_message_id,platform_id,order_id,merchant_id,pg_id,pg_payment_id,order_amount_krw,
             canceled_amount_krw,currency,order_status,service_completed_at,account_snapshot,source_revision,ordered_at)
            VALUES (?, ?, ?, 'TEST', 'TEST-PG', ?, 10000, 0, 'KRW', 'COMPLETED',
                    UTC_TIMESTAMP(3)-INTERVAL 1 DAY, '{}', 1, UTC_TIMESTAMP(3)-INTERVAL 2 DAY)
            """, message, code, code, code);
        long payment = insert("""
            INSERT INTO bank_interface_db.interface_pg_payment
            (source_message_id,pg_id,payment_id,platform_id,merchant_id,order_id,pg_merchant_id,
             amount_krw,cancel_amount_krw,pg_fee_krw,currency,payment_status,approved_at,source_revision)
            VALUES (?, 'TEST-PG', ?, ?, 'TEST', ?, 'TEST-MID', 10000, 0, 0, 'KRW',
                    'APPROVED', UTC_TIMESTAMP(3)-INTERVAL 2 DAY, 1)
            """, message, code, code, code);
        trade = insert("""
            INSERT INTO bank_settlement_db.trade_reconciliations
            (platform_order_id,pg_payment_id,trade_status,platform_pg_expected_amount,pg_approved_amount,
             platform_pg_cancelled_amount,pg_cancelled_amount,input_snapshot,checked_at)
            VALUES (?, ?, 'MATCHED', 10000, 10000, 0, 0,
                    JSON_OBJECT('order_revision',1,'payment_revision',1), UTC_TIMESTAMP(3))
            """, order, payment);
        request = insert("""
            INSERT INTO bank_settlement_db.settlement_request (platform_id,external_request_id,received_at,status)
            VALUES (?, ?, UTC_TIMESTAMP(3), 'PROCESSING')
            """, platform, code);
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-03
     * 기능: 다른 입점사의 승인본을 제외하고 같은 플랫폼·입점사의 승인 계약을 생성 시 연결합니다.
     */
    @Test
    void linksOnlyTheMatchingApprovedContract() {
        long other = insert("""
            INSERT INTO bank_settlement_db.merchant
            (platform_id,external_merchant_id,merchant_code,merchant_name,status,created_at)
            VALUES (?, 'OTHER', 'OTHER', '다른 입점사', 'ACTIVE', UTC_TIMESTAMP(3))
            """, platform);
        contract(other, "APPROVED", "OTHER");
        contract(merchant, "DRAFT", "DRAFT");
        long approved = contract(merchant, "APPROVED", "V1");
        assertEquals(1, repository.insertPendingItems(platform, request));
        var row = item();
        assertEquals(approved, ((Number) row.get("contract_id")).longValue());
        assertEquals(merchant, ((Number) row.get("merchant_id")).longValue());
        assertEquals("PENDING", row.get("eligibility_status"));
        assertEquals("PENDING", row.get("calculation_status"));
        assertNull(row.get("eligibility_reason"));
        assertEquals("PENDING", row.get("approval_status"));
        assertNull(row.get("qualified_at"));
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-03
     * 기능: 초안·검토·반려·종료 계약만 있으면 승인 계약 미확인 사유와 함께 보류합니다.
     */
    @Test
    void holdsItemWhenThereIsNoApprovedContract() {
        for (String status : new String[]{"DRAFT", "IN_REVIEW", "REJECTED", "RETIRED"}) {
            contract(merchant, status, status);
        }
        assertEquals(1, repository.insertPendingItems(platform, request));
        var row = item();
        assertNull(row.get("contract_id"));
        assertEquals("HELD", row.get("eligibility_status"));
        assertEquals("BLOCKED", row.get("calculation_status"));
        assertTrue(row.get("eligibility_reason").toString().startsWith("APPROVED_CONTRACT_NOT_FOUND"));
        assertTrue(row.get("calculation_reason").toString().contains("승인 계약"));
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-03
     * 기능: 승인 계약이 중복된 잘못된 데이터에서는 임의의 계약을 선택하지 않고 보류합니다.
     */
    @Test
    void holdsAmbiguousApprovedContractsInsteadOfDuplicatingItems() {
        contract(merchant, "APPROVED", "V1");
        contract(merchant, "APPROVED", "V2");
        assertEquals(1, repository.insertPendingItems(platform, request));
        var row = item();
        assertNull(row.get("contract_id"));
        assertEquals("HELD", row.get("eligibility_status"));
        assertTrue(row.get("eligibility_reason").toString().startsWith("APPROVED_CONTRACT_AMBIGUOUS"));
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-03
     * 기능: 생성 뒤 승인 계약이 교체되어도 기존 아이템의 계약을 자동 교체하거나 중복 생성하지 않습니다.
     */
    @Test
    void keepsTheContractSelectedAtCreation() {
        long first = contract(merchant, "APPROVED", "V1");
        assertEquals(1, repository.insertPendingItems(platform, request));
        bank.update("UPDATE bank_settlement_db.platform_merchant_contract SET status='RETIRED' WHERE contract_id=?", first);
        contract(merchant, "APPROVED", "V2");
        assertEquals(0, repository.insertPendingItems(platform, request));
        assertEquals(first, ((Number) item().get("contract_id")).longValue());
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-03
     * 기능: 미이용 결제를 항목으로 만들고 잠금 근거·자격 저장과 계산 완료 항목 보호를 검증합니다.
     */
    @Test
    void readsAndPersistsEligibilityForPaidOrder() {
        long linked=contract(merchant,"APPROVED","ELIGIBILITY");
        bank.update("""
            UPDATE bank_settlement_db.platform_merchant_contract
            SET confirm_rule=JSON_OBJECT('trigger_source','PG','event','PAYMENT_APPROVED','days',1)
            WHERE contract_id=?
            """,linked);
        bank.update("""
            UPDATE bank_interface_db.interface_platform_order o
            JOIN bank_settlement_db.trade_reconciliations tr ON tr.platform_order_id=o.order_record_id
            SET o.order_status='PAID',o.service_completed_at=NULL WHERE tr.trade_reconciliation_id=?
            """,trade);
        assertEquals(1,repository.insertPendingItems(platform,request));
        long id=((Number)item().get("seller_settlement_item_id")).longValue();
        var facts=eligibility.findLocked(id).orElseThrow();
        assertTrue(facts.identityValid());
        assertTrue(facts.revisionCurrent());
        assertTrue(facts.contractValid());
        assertEquals("PG",facts.source());
        assertEquals("1",facts.days());
        assertNull(facts.completedAt());
        var now=java.time.LocalDateTime.now(java.time.ZoneOffset.UTC);
        eligibility.save(facts,"ELIGIBLE",null,facts.approvedAt().plusDays(1),now);
        assertEquals("ELIGIBLE",item().get("eligibility_status"));
        assertEquals("PENDING",item().get("calculation_status"));
        assertEquals(linked,((Number)item().get("contract_id")).longValue());
        assertTrue(bank.queryForObject("""
            SELECT JSON_CONTAINS_PATH(input_snapshot,'all','$.contract_id','$.eligibility')
            FROM bank_settlement_db.seller_settlement_items WHERE seller_settlement_item_id=?
            """,Boolean.class,id));
        bank.update("UPDATE bank_settlement_db.seller_settlement_items SET calculation_status='CALCULATED' WHERE seller_settlement_item_id=?",id);
        assertTrue(eligibility.findLocked(id).isEmpty());
        eligibility.save(facts,"HELD","TEST",null,now);
        assertEquals("ELIGIBLE",item().get("eligibility_status"));
    }

    private Map<String, Object> item() {
        return bank.queryForMap("SELECT * FROM bank_settlement_db.seller_settlement_items WHERE trade_reconciliation_id=?", trade);
    }

    private long contract(long merchantId, String status, String version) {
        return insert("""
            INSERT INTO bank_settlement_db.platform_merchant_contract
            (platform_id,platform_template_id,contract_version,fee_bps,recipients,confirm_rule,settlement_cycle,
             custom_fields,reviewed_by,reviewed_at,created_at,merchant_id,status)
            VALUES (?, ?, ?, 300, '[]', '{}', '{}', '[]', ?, UTC_TIMESTAMP(3), UTC_TIMESTAMP(3), ?, ?)
            """, platform, template, version, reviewer, merchantId, status);
    }

    private long insert(String sql, Object... arguments) {
        bank.update(sql, arguments);
        return bank.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }
}
