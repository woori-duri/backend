/**
 * 담당자: 김다윤
 * 날짜: 2026-12-05
 * 기능: 실제 은행 DB에서 계약 연결·정산 처리와 이벤트 기록의 원자성·중복 방지를 검증합니다.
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
@Transactional(transactionManager="settlementBatchTestTransactionManager")
@org.springframework.context.annotation.Import(SettlementRequestContractIntegrationTest.BankTransactionTestConfiguration.class)
class SettlementRequestContractIntegrationTest {
    @org.springframework.boot.test.context.TestConfiguration(proxyBeanMethods=false)
    static class BankTransactionTestConfiguration {
        @org.springframework.context.annotation.Bean("settlementBatchTestTransactionManager")
        org.springframework.jdbc.support.JdbcTransactionManager testTransactions(
                @Qualifier("bankDataSource") javax.sql.DataSource source) {
            return new org.springframework.jdbc.support.JdbcTransactionManager(source);
        }
    }

    @Autowired @Qualifier("bankJdbcTemplate") JdbcTemplate bank;
    @Autowired SettlementRequestRepository repository;
    @Autowired SettlementEligibilityRepository eligibility;
    @Autowired SettlementCalculationRepository calculation;
    @Autowired SettlementScheduleRepository schedule;
    @Autowired SettlementApprovalRepository approval;
    @Autowired SettlementPayoutCheckRepository payoutCheck;
    @Autowired @Qualifier("bankDataSource") javax.sql.DataSource bankSource;
    @Autowired com.woori.wooriduri.corebank.service.CoreTransferService coreTransfers;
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
        // 담당자: 최종관 / 날짜: 2026-12-05 / 기능: 은행 역할이 등록·승인·정산으로 나뉘어 템플릿 승인자를 BANK_APPROVER 계정으로 만듭니다.
        reviewer = insert("""
            INSERT INTO bank_settlement_db.user_account (username,password_hash,role,is_active,created_at)
            VALUES (?, 'test-only-not-a-login-hash', 'BANK_APPROVER', 1, UTC_TIMESTAMP(3))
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
     * 날짜: 2026-12-05
     * 기능: 생성·자격 변경을 대상별로 기록하고 동일 상태 재검사와 상태 보호로 무시된 변경은 생략합니다.
     */
    @Test
    void recordsItemTransitionsWithoutDuplicateChecks() {
        contract(merchant,"APPROVED","EVENT-V1");
        assertEquals(1,repository.insertPendingItems(platform,request));
        long id=((Number)item().get("seller_settlement_item_id")).longValue();
        assertEquals(1,eventCount(id,"ITEM_CREATED"));
        assertEquals(0,repository.insertPendingItems(platform,request));
        assertEquals(1,eventCount(id,"ITEM_CREATED"));
        var facts=eligibility.findLocked(id).orElseThrow();
        var now=java.time.LocalDateTime.now(java.time.ZoneOffset.UTC);
        eligibility.save(facts,"WAITING_USAGE","SERVICE_NOT_COMPLETED",null,now);
        eligibility.save(facts,"WAITING_USAGE","SERVICE_NOT_COMPLETED",null,now.plusSeconds(1));
        assertEquals(1,eventCount(id,"ELIGIBILITY_CHANGED"));
        eligibility.save(facts,"ELIGIBLE",null,now,now.plusSeconds(2));
        eligibility.save(facts,"WAITING_USAGE","SERVICE_NOT_COMPLETED",null,now.plusSeconds(3));
        assertEquals(3,eventCount(id,"ELIGIBILITY_CHANGED"));
        var evidence=bank.queryForObject("SELECT evidence FROM bank_settlement_db.settlement_event WHERE entity_type='ITEM' AND entity_id=? AND event_type='ELIGIBILITY_CHANGED' ORDER BY event_id DESC LIMIT 1",String.class,id);
        var node=new tools.jackson.databind.ObjectMapper().readTree(evidence);
        assertEquals("ELIGIBLE",node.path("before").path("eligibility_status").asText());
        assertEquals("WAITING_USAGE",node.path("after").path("eligibility_status").asText());
        bank.update("UPDATE bank_settlement_db.seller_settlement_items SET approval_status='HELD' WHERE seller_settlement_item_id=?",id);
        eligibility.save(facts,"ELIGIBLE",null,now,now.plusSeconds(4));
        assertEquals(3,eventCount(id,"ELIGIBILITY_CHANGED"));
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-05
     * 기능: 업무 저장 후 예외가 발생하면 같은 저장점 안의 이벤트도 함께 롤백합니다.
     */
    @Test
    void rollsBackEventsWithItemChanges() {
        contract(merchant,"APPROVED","EVENT-ROLLBACK");
        repository.insertPendingItems(platform,request);
        long id=((Number)item().get("seller_settlement_item_id")).longValue();
        var tx=new org.springframework.transaction.support.TransactionTemplate(new org.springframework.jdbc.support.JdbcTransactionManager(bankSource));
        tx.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_NESTED);
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,()->tx.execute(status -> {
            var facts=eligibility.findLocked(id).orElseThrow();
            eligibility.save(facts,"WAITING_USAGE","SERVICE_NOT_COMPLETED",null,java.time.LocalDateTime.now(java.time.ZoneOffset.UTC));
            assertEquals(1,eventCount(id,"ELIGIBILITY_CHANGED"));
            throw new IllegalStateException("test rollback");
        }));
        assertEquals("PENDING",item().get("eligibility_status"));
        assertEquals(0,eventCount(id,"ELIGIBILITY_CHANGED"));
    }

    private int eventCount(long id,String type) {
        return bank.queryForObject("SELECT COUNT(*) FROM bank_settlement_db.settlement_event WHERE entity_type='ITEM' AND entity_id=? AND event_type=?",Integer.class,id,type);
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

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-03
     * 기능: 실제 DB에서 계약 요율 조회와 양측 금액·계산 근거 저장 및 중복 갱신 방지를 확인합니다.
     */
    @Test
    void savesCalculationOnceWithContractSnapshot() {
        long linked=contract(merchant,"APPROVED","CALCULATION");
        repository.insertPendingItems(platform,request);
        long id=((Number)item().get("seller_settlement_item_id")).longValue();
        var now=java.time.LocalDateTime.now(java.time.ZoneOffset.UTC);
        eligibility.save(eligibility.findLocked(id).orElseThrow(),"ELIGIBLE",null,now,now);
        var input=calculation.findLocked(id).orElseThrow();
        assertEquals(linked,input.contractId());
        assertEquals(300,input.feeBps());
        assertEquals(new java.math.BigDecimal("10000"),input.baseAmount());
        calculation.save(id,input,new java.math.BigDecimal("300"),new java.math.BigDecimal("9700"),now);
        assertEquals("CALCULATED",item().get("calculation_status"));
        assertEquals(new java.math.BigDecimal("300"),item().get("platform_payout_amount"));
        assertEquals(new java.math.BigDecimal("9700"),item().get("seller_settlement_amount"));
        assertEquals(new java.math.BigDecimal("0"),item().get("seller_discount_burden_amount"));
        assertTrue(bank.queryForObject("""
            SELECT JSON_CONTAINS_PATH(input_snapshot,'all','$.contract_id','$.eligibility','$.calculation')
            FROM bank_settlement_db.seller_settlement_items WHERE seller_settlement_item_id=?
            """,Boolean.class,id));
        assertTrue(calculation.findLocked(id).isEmpty());
        calculation.block(id,"MUST_NOT_OVERWRITE");
        assertEquals("CALCULATED",item().get("calculation_status"));
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-03
     * 기능: 지급 예정일·UTC 시각과 계약 스냅샷을 저장하고 재실행 및 지급 지시 항목의 변경을 방지합니다.
     */
    @Test
    void storesScheduleAndPreservesExistingSchedule() {
        long linked=contract(merchant,"APPROVED","SCHEDULE");
        bank.update("""
            UPDATE bank_settlement_db.platform_merchant_contract SET settlement_cycle=JSON_OBJECT(
              'payout_days',3,'day_basis','BUSINESS_DAY','payout_time','10:00:00',
              'timezone','Asia/Seoul','holiday_dates',JSON_ARRAY()) WHERE contract_id=?
            """,linked);
        repository.insertPendingItems(platform,request);
        long id=((Number)item().get("seller_settlement_item_id")).longValue();
        var now=java.time.LocalDateTime.of(2026,12,3,1,0);
        eligibility.save(eligibility.findLocked(id).orElseThrow(),"ELIGIBLE",null,now,now);
        calculation.save(id,calculation.findLocked(id).orElseThrow(),
            new java.math.BigDecimal("300"),new java.math.BigDecimal("9700"),now);
        // 이전 Timestamp 저장으로 발생한 시차도 판정 스냅샷의 UTC 시각으로 복구합니다.
        bank.update("UPDATE bank_settlement_db.seller_settlement_items SET qualified_at=qualified_at-INTERVAL 9 HOUR WHERE seller_settlement_item_id=?",id);
        var input=schedule.findLocked(id).orElseThrow();
        assertEquals(linked,input.contractId());
        assertEquals(now,input.qualifiedAt());
        var date=java.time.LocalDate.of(2026,12,8);
        var utc=java.time.LocalDateTime.of(2026,12,8,1,0);
        schedule.save(input,date,utc,now);
        assertEquals(date,bank.queryForObject("SELECT scheduled_payout_date FROM bank_settlement_db.seller_settlement_items WHERE seller_settlement_item_id=?",java.time.LocalDate.class,id));
        assertEquals(utc,bank.queryForObject("SELECT scheduled_at FROM bank_settlement_db.seller_settlement_items WHERE seller_settlement_item_id=?",java.time.LocalDateTime.class,id));
        assertEquals("PENDING",item().get("approval_status"));
        assertEquals(now,bank.queryForObject("SELECT qualified_at FROM bank_settlement_db.seller_settlement_items WHERE seller_settlement_item_id=?",java.time.LocalDateTime.class,id));
        assertTrue(schedule.findLocked(id).isEmpty());
        schedule.save(input,date.plusDays(1),utc.plusDays(1),now);
        assertEquals(utc,bank.queryForObject("SELECT scheduled_at FROM bank_settlement_db.seller_settlement_items WHERE seller_settlement_item_id=?",java.time.LocalDateTime.class,id));
        assertTrue(bank.queryForObject("""
            SELECT JSON_CONTAINS_PATH(input_snapshot,'all','$.contract_id','$.eligibility','$.calculation','$.schedule')
            FROM bank_settlement_db.seller_settlement_items WHERE seller_settlement_item_id=?
            """,Boolean.class,id));
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-03
     * 기능: 실제 DB 제약 아래 자동 승인·근거 저장·중복 승인 방지와 보류 처리를 검증합니다.
     */
    @Test
    void approvesOnceAndHoldsInvalidItems() {
        contract(merchant,"APPROVED","APPROVAL");
        repository.insertPendingItems(platform,request);
        long id=((Number)item().get("seller_settlement_item_id")).longValue();
        var now=java.time.LocalDateTime.of(2026,12,3,1,0);
        eligibility.save(eligibility.findLocked(id).orElseThrow(),"ELIGIBLE",null,now,now);
        calculation.save(id,calculation.findLocked(id).orElseThrow(),
            new java.math.BigDecimal("300"),new java.math.BigDecimal("9700"),now);
        schedule.save(schedule.findLocked(id).orElseThrow(),now.toLocalDate(),now,now);
        assertTrue(eligibility.findLocked(id).isEmpty());
        assertTrue(eligibility.findForApproval(id).isPresent());
        assertTrue(approval.findLocked(id).orElseThrow().evidenceValid());
        assertEquals(1,approval.approve(id,now));
        assertEquals("APPROVED",item().get("approval_status"));
        assertEquals("AUTO",item().get("approval_mode"));
        assertEquals(now,bank.queryForObject("SELECT approved_at FROM bank_settlement_db.seller_settlement_items WHERE seller_settlement_item_id=?",java.time.LocalDateTime.class,id));
        assertEquals(0,approval.approve(id,now.plusDays(1)));
        assertTrue(eligibility.findForApproval(id).isEmpty());
        assertTrue(approval.findLocked(id).isEmpty());
        approval.hold(id,"MUST_NOT_OVERWRITE",now);
        assertEquals("APPROVED",item().get("approval_status"));
        // 같은 테스트 트랜잭션 안에서 독립된 보류 경로를 확인합니다.
        bank.update("UPDATE bank_settlement_db.seller_settlement_items SET approval_status='PENDING',approved_at=NULL,approval_mode=NULL WHERE seller_settlement_item_id=?",id);
        approval.hold(id,"APPROVAL_AMOUNT_MISMATCH",now);
        assertEquals("HELD",item().get("approval_status"));
        assertEquals("APPROVAL_AMOUNT_MISMATCH",bank.queryForObject("""
            SELECT JSON_UNQUOTE(JSON_EXTRACT(input_snapshot,'$.approval.reason'))
            FROM bank_settlement_db.seller_settlement_items WHERE seller_settlement_item_id=?
            """,String.class,id));
        assertEquals(0,approval.approve(id,now));
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 미래 지급일을 선택 시각과 비교하고 한국 날짜 마지막 밀리초 경계를 검증합니다.
     */
    @Test
    void payoutDueUsesSelectedUtcTimeAndKoreanDate() {
        long id=approvedPayoutItem();
        var asOf=java.time.LocalDateTime.parse("2026-12-05T14:59:59.999");
        bank.update("UPDATE bank_settlement_db.seller_settlement_items SET scheduled_at=?, scheduled_payout_date=? WHERE seller_settlement_item_id=?",
            asOf,java.time.LocalDate.of(2026,12,5),id);
        assertTrue(!payoutCheck.findLocked(id,asOf.minusNanos(1_000_000)).orElseThrow().due());
        assertTrue(payoutCheck.findLocked(id,asOf).orElseThrow().due());
        bank.update("UPDATE bank_settlement_db.seller_settlement_items SET scheduled_payout_date=? WHERE seller_settlement_item_id=?",
            java.time.LocalDate.of(2026,12,6),id);
        assertTrue(!payoutCheck.findLocked(id,asOf).orElseThrow().due());
        assertTrue(payoutCheck.findLocked(id,asOf.plusNanos(1_000_000)).orElseThrow().due());
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-03
     * 기능: 실제 DB에서 입금 미수신을 읽고 지급 검사 결과를 중복 없이 갱신하며 승인 변경도 재검사합니다.
     */
    @Test
    void upsertsPayoutChecksWithoutChangingFundsOrApproval() {
        long id=approvedPayoutItem();
        var facts=payoutCheck.findLocked(id,java.time.LocalDateTime.now(java.time.ZoneOffset.UTC)).orElseThrow();
        assertTrue(facts.approved());
        assertTrue(facts.due());
        assertTrue(facts.tradeClear());
        assertNull(facts.depositId());
        assertTrue(!facts.depositMatched());
        var now=java.time.LocalDateTime.now(java.time.ZoneOffset.UTC);
        payoutCheck.save(facts,"WAITING","WAITING_DATA","INVALID","CLEAR","CLEAR",null,
            "[\"FUND_WAITING_DATA\"]","{}",now);
        payoutCheck.save(facts,"HELD","WAITING_DATA","INVALID","CLEAR","CLEAR",null,
            "[\"RECIPIENT_ACCOUNT_INVALID\"]","{}",now);
        assertEquals(1,bank.queryForObject("SELECT COUNT(*) FROM bank_settlement_db.payout_checks WHERE seller_settlement_item_id=?",Integer.class,id));
        assertEquals("HELD",bank.queryForObject("SELECT payout_status FROM bank_settlement_db.payout_checks WHERE seller_settlement_item_id=?",String.class,id));
        assertEquals("APPROVED",item().get("approval_status"));
        bank.update("UPDATE bank_settlement_db.seller_settlement_items SET approval_status='HELD' WHERE seller_settlement_item_id=?",id);
        assertTrue(payoutCheck.findAfter(id-1).contains(id));
        assertTrue(!payoutCheck.findLocked(id,java.time.LocalDateTime.now(java.time.ZoneOffset.UTC)).orElseThrow().approved());
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-03
     * 기능: 완전한 합성 입금·명세·계좌로 지급 근거를 검증하고 잔액 변경 없이 가능 결과를 저장합니다.
     */
    @Test
    void readsMatchedFundsAndVerifiedRecipientsWithoutReservingMoney() {
        var fixture=matchedPayoutFixture();
        long id=fixture.id(),source=fixture.source(),merchantCore=fixture.merchantCore(),platformCore=fixture.platformCore(),
            merchantAccount=fixture.merchantAccount(),deposit=fixture.deposit(),batchItem=fixture.batchItem();
        var facts=payoutCheck.findLocked(id,java.time.LocalDateTime.now(java.time.ZoneOffset.UTC)).orElseThrow();
        assertTrue(facts.recipientValid());
        assertTrue(facts.sourceAccountValid());
        assertTrue(facts.depositMatched());
        assertTrue(facts.paymentLinked());
        assertEquals(new java.math.BigDecimal("10000"),facts.depositAvailable());
        payoutCheck.save(facts,"PAYABLE","SUFFICIENT","VALID","CLEAR","CLEAR",facts.allocated(),"[]","{}",java.time.LocalDateTime.now(java.time.ZoneOffset.UTC));
        assertEquals("PAYABLE",bank.queryForObject("SELECT payout_status FROM bank_settlement_db.payout_checks WHERE seller_settlement_item_id=?",String.class,id));
        assertEquals(new java.math.BigDecimal("0"),bank.queryForObject("SELECT reserved_amount FROM bank_core_db.core_deposit WHERE deposit_id=?",java.math.BigDecimal.class,deposit));
        assertEquals(new java.math.BigDecimal("10000"),bank.queryForObject("SELECT balance FROM bank_core_db.core_account WHERE account_id=?",java.math.BigDecimal.class,source));
        assertEquals(0,bank.queryForObject("SELECT COUNT(*) FROM bank_settlement_db.settlement_payout_instruction WHERE seller_settlement_item_id=?",Integer.class,id));
        bank.update("UPDATE bank_core_db.core_account SET status='FROZEN' WHERE account_id=?",merchantCore);
        assertTrue(!payoutCheck.findLocked(id,java.time.LocalDateTime.now(java.time.ZoneOffset.UTC)).orElseThrow().recipientValid());
        bank.update("UPDATE bank_settlement_db.pg_settlement_reconciliations SET status='MISMATCHED' WHERE batch_item_id=?",batchItem);
        assertTrue(payoutCheck.findLocked(id,java.time.LocalDateTime.now(java.time.ZoneOffset.UTC)).orElseThrow().reconciliationMismatch());
        insert("""
            INSERT INTO bank_settlement_db.settlement_payout_instruction
            (seller_settlement_item_id,deposit_id,settlement_account_id,from_account_id,to_account_id,
             recipient_type,amount,scheduled_at,status,created_at)
            VALUES (?,?,?,?,?,'MERCHANT',9700,UTC_TIMESTAMP(3),'SCHEDULED',UTC_TIMESTAMP(3))
            """,id,deposit,merchantAccount,source,merchantCore);
        assertTrue(payoutCheck.findLocked(id,java.time.LocalDateTime.now(java.time.ZoneOffset.UTC)).orElseThrow().duplicate());
    }

    private record MatchedPayoutFixture(long id,long source,long merchantCore,long platformCore,
                                        long merchantAccount,long deposit,long batchItem) {}

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 실제 사용자 계좌와 분리한 합성 입금·명세·수취 계좌를 구성하고 테스트 종료 시 롤백합니다.
     */
    private MatchedPayoutFixture matchedPayoutFixture() {
        long id=approvedPayoutItem();
        long source=syntheticCoreAccount("FUND",10000);
        long counter=syntheticCoreAccount("EXTERNAL_CLEARING",0);
        long merchantCore=syntheticCoreAccount("MERCHANT",0);
        long platformCore=syntheticCoreAccount("PLATFORM",0);
        long merchantAccount=syntheticSettlementAccount("MERCHANT",merchantCore);
        long platformAccount=syntheticSettlementAccount("PLATFORM",platformCore);
        bank.update("UPDATE bank_settlement_db.merchant SET settlement_account_id=? WHERE merchant_id=?",merchantAccount,merchant);
        bank.update("UPDATE bank_settlement_db.platform SET settlement_account_id=? WHERE platform_id=?",platformAccount,platform);
        String batchRef="PAYOUT-"+UUID.randomUUID();
        long message=insert("""
            INSERT INTO bank_interface_db.interface_message
            (direction,peer_type,peer_id,message_type,external_id,payload,payload_hash,status,created_at)
            VALUES ('IN','PG','TEST-PG','PG_BATCH',?,'{}',REPEAT('b',64),'APPLIED',UTC_TIMESTAMP(3))
            """,batchRef);
        String platformCode=bank.queryForObject("SELECT platform_code FROM bank_settlement_db.platform WHERE platform_id=?",String.class,platform);
        long batch=insert("""
            INSERT INTO bank_interface_db.interface_pg_batch
            (message_id,pg_id,batch_id,platform_code,mid,account_ref,currency,declared_count,declared_amount)
            VALUES (?,'TEST-PG',?,?,'TEST-MID','SYNTHETIC','KRW',1,10000)
            """,message,batchRef,platformCode);
        long deposit=insert("""
            INSERT INTO bank_core_db.core_deposit
            (external_deposit_id,pg_id,account_id,counter_account_id,amount,payload_hash,deposit_status,
             deposited_at,bank_transaction_ref,manifest_message_id,reconciliation_status)
            VALUES (?,'TEST-PG',?,?,10000,REPEAT('b',64),'SUCCEEDED',UTC_TIMESTAMP(3),?,?,'MATCHED')
            """,batchRef,source,counter,batchRef,message);
        long payment=bank.queryForObject("SELECT pg_payment_id FROM bank_settlement_db.trade_reconciliations WHERE trade_reconciliation_id=?",Long.class,trade);
        bank.update("UPDATE bank_interface_db.interface_pg_payment SET deposit_id=?,allocated_amount=10000 WHERE payment_record_id=?",deposit,payment);
        String paymentRef=bank.queryForObject("SELECT payment_id FROM bank_interface_db.interface_pg_payment WHERE payment_record_id=?",String.class,payment);
        long batchItem=insert("""
            INSERT INTO bank_interface_db.interface_pg_batch_item (batch_record_id,payment_id,statement_amount,statement_fee)
            VALUES (?,?,10000,0)
            """,batch,paymentRef);
        insert("""
            INSERT INTO bank_settlement_db.pg_deposit_reconciliations
            (batch_record_id,statement_pg_payout_amount,verified_bank_deposit_amount,core_posted_amount,
             deposit_status,source_evidence,checked_at,deposit_id)
            VALUES (?,10000,10000,10000,'MATCHED','{}',UTC_TIMESTAMP(3),?)
            """,batch,deposit);
        insert("""
            INSERT INTO bank_settlement_db.pg_settlement_reconciliations
            (batch_item_id,calculated_pg_expected_amount,statement_pg_settlement_amount,calculated_pg_fee_amount,
             statement_pg_fee_amount,status,input_snapshot,checked_at,payment_record_id)
            VALUES (?,10000,10000,0,0,'MATCHED','{}',UTC_TIMESTAMP(3),?)
            """,batchItem,payment);
        return new MatchedPayoutFixture(id,source,merchantCore,platformCore,merchantAccount,deposit,batchItem);
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-05
     * 기능: 판매자·플랫폼 이체와 성공 이벤트가 재호출에도 각각 한 번만 남는지 검증합니다.
     */
    @Test
    void dispatchesBothRecipientsThroughCoreAndDoesNotPayTwice() {
        var fixture=matchedPayoutFixture();
        long id=fixture.id();
        var facts=payoutCheck.findLocked(id,java.time.LocalDateTime.now(java.time.ZoneOffset.UTC)).orElseThrow();
        payoutCheck.save(facts,"PAYABLE","SUFFICIENT","VALID","CLEAR","CLEAR",facts.allocated(),"[]","{}",java.time.LocalDateTime.now(java.time.ZoneOffset.UTC));
        var instructions=org.mockito.Mockito.spy(new SettlementPayoutInstructionRepository(bank));
        // 이 테스트가 만든 항목과 지시만 전달한다. 기존 DB의 실제 지급 지시는 호출하지 않는다.
        org.mockito.Mockito.doAnswer(call -> ((Long)call.getArgument(0))<id?java.util.List.of(id):java.util.List.of())
            .when(instructions).findPayableAfter(org.mockito.ArgumentMatchers.anyLong());
        // 최종관 2026-12-07: 지급은 같은 계좌끼리 묶어 보내므로, 이 테스트가 만든 지시만 수취 계좌별 묶음으로 돌려준다.
        org.mockito.Mockito.doAnswer(call -> bank.query("SELECT to_account_id, GROUP_CONCAT(payout_id ORDER BY payout_id) FROM bank_settlement_db.settlement_payout_instruction WHERE seller_settlement_item_id=? AND status IN ('SCHEDULED','RESERVED') GROUP BY from_account_id, to_account_id ORDER BY to_account_id",
                (rs, n) -> java.util.Arrays.stream(rs.getString(2).split(",")).map(Long::valueOf).toList(),id))
            .when(instructions).findPendingGroups();
        var service=new com.woori.wooriduri.settlement.service.SettlementPayoutDispatchService(
            instructions,payoutCheck,coreTransfers,bankSource,new tools.jackson.databind.ObjectMapper());
        var first=service.dispatchPayable();
        assertEquals(2,first.createdInstructions());assertEquals(2,first.paidInstructions());assertEquals(0,first.failedInstructions());
        assertEquals(new java.math.BigDecimal("0"),bank.queryForObject("SELECT balance FROM bank_core_db.core_account WHERE account_id=?",java.math.BigDecimal.class,fixture.source()));
        assertEquals(new java.math.BigDecimal("9700"),bank.queryForObject("SELECT balance FROM bank_core_db.core_account WHERE account_id=?",java.math.BigDecimal.class,fixture.merchantCore()));
        assertEquals(new java.math.BigDecimal("300"),bank.queryForObject("SELECT balance FROM bank_core_db.core_account WHERE account_id=?",java.math.BigDecimal.class,fixture.platformCore()));
        assertEquals(2,bank.queryForObject("SELECT COUNT(*) FROM bank_settlement_db.settlement_payout_instruction WHERE seller_settlement_item_id=? AND status='PAID' AND reserved_amount=0",Integer.class,id));
        assertEquals(2,bank.queryForObject("SELECT COUNT(*) FROM bank_core_db.core_transfer t JOIN bank_settlement_db.settlement_payout_instruction i ON i.payout_id=t.payout_id WHERE i.seller_settlement_item_id=? AND t.status='SUCCEEDED'",Integer.class,id));
        String eventSql="SELECT COUNT(*) FROM bank_settlement_db.settlement_event e JOIN bank_settlement_db.settlement_payout_instruction p ON e.entity_type='PAYOUT' AND e.entity_id=p.payout_id WHERE p.seller_settlement_item_id=? AND e.event_type='PAYOUT_SUCCEEDED'";
        assertEquals(2,bank.queryForObject(eventSql,Integer.class,id));
        long payout=bank.queryForObject("SELECT MIN(payout_id) FROM bank_settlement_db.settlement_payout_instruction WHERE seller_settlement_item_id=?",Long.class,id);
        coreTransfers.execute("settlement-batch","settlement-payout-"+payout,Long.toString(payout));
        assertEquals(2,bank.queryForObject(eventSql,Integer.class,id));
        var second=service.dispatchPayable();
        assertEquals(0,second.createdInstructions());assertEquals(0,second.paidInstructions());
        assertEquals(2,bank.queryForObject("SELECT COUNT(*) FROM bank_settlement_db.settlement_payout_instruction WHERE seller_settlement_item_id=?",Integer.class,id));
    }

    private long approvedPayoutItem() {
        contract(merchant,"APPROVED","PAYOUT-CHECK");
        repository.insertPendingItems(platform,request);
        long id=((Number)item().get("seller_settlement_item_id")).longValue();
        var now=java.time.LocalDateTime.now(java.time.ZoneOffset.UTC).minusDays(1);
        eligibility.save(eligibility.findLocked(id).orElseThrow(),"ELIGIBLE",null,now,now);
        calculation.save(id,calculation.findLocked(id).orElseThrow(),new java.math.BigDecimal("300"),new java.math.BigDecimal("9700"),now);
        schedule.save(schedule.findLocked(id).orElseThrow(),now.toLocalDate(),now,now);
        approval.approve(id,now);
        return id;
    }

    private long syntheticCoreAccount(String owner,int balance) {
        String ref="PAYOUT-TEST-"+UUID.randomUUID();
        return insert("""
            INSERT INTO bank_core_db.core_account
            (owner_type,owner_ref,account_number,account_number_hmac,balance,held_balance,status,updated_at,holder_name)
            VALUES (?,?,'SYNTHETIC',UNHEX(SHA2(?,256)),?,0,'ACTIVE',UTC_TIMESTAMP(3),'테스트 전용')
            """,owner,ref,ref,balance);
    }

    private long syntheticSettlementAccount(String owner,long core) {
        return insert("""
            INSERT INTO bank_settlement_db.settlement_account
            (owner_type,bank_code,bank_name,account_number,account_holder,is_verified,status,created_at,platform_id,merchant_id,core_account_id)
            VALUES (?,'TEST','합성','SYNTHETIC','테스트 전용',1,'ACTIVE',UTC_TIMESTAMP(3),?,?,?)
            """,owner,"PLATFORM".equals(owner)?platform:null,"MERCHANT".equals(owner)?merchant:null,core);
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 백 건을 넘는 정산 항목의 전체 단계를 묶음 처리하고 SQL 횟수·재실행 중복 방지를 검증합니다.
     */
    @Test
    void processesMultiplePagesWithBoundedDatabaseCalls() {
        long contractId=contract(merchant,"APPROVED","BATCH");
        bank.update("""
            UPDATE bank_settlement_db.platform_merchant_contract
            SET confirm_rule='{"trigger_source":"PG","event":"PAYMENT_APPROVED","days":0}',
                settlement_cycle='{"payout_days":1,"day_basis":"CALENDAR_DAY","payout_time":"10:00:00","timezone":"Asia/Seoul","holiday_dates":[]}'
            WHERE contract_id=?
            """,contractId);
        addBatchTrades(100);
        assertEquals(101,repository.insertPendingItems(platform,request));
        var ids=bank.queryForList("SELECT seller_settlement_item_id FROM bank_settlement_db.seller_settlement_items WHERE request_id=? ORDER BY seller_settlement_item_id",Long.class,request);
        var eligibilityBatch=org.mockito.Mockito.spy(new SettlementEligibilityRepository(bank));
        var calculationBatch=org.mockito.Mockito.spy(new SettlementCalculationRepository(bank));
        var scheduleBatch=org.mockito.Mockito.spy(new SettlementScheduleRepository(bank));
        var approvalBatch=org.mockito.Mockito.spy(new SettlementApprovalRepository(bank));
        var payoutBatch=org.mockito.Mockito.spy(new SettlementPayoutCheckRepository(bank));
        org.mockito.Mockito.doAnswer(call -> batchIds(ids,call.getArgument(0))).when(eligibilityBatch).findAfter(org.mockito.ArgumentMatchers.anyLong());
        org.mockito.Mockito.doAnswer(call -> batchIds(ids,call.getArgument(0))).when(calculationBatch).findAfter(org.mockito.ArgumentMatchers.anyLong());
        org.mockito.Mockito.doAnswer(call -> batchIds(ids,call.getArgument(0))).when(scheduleBatch).findAfter(org.mockito.ArgumentMatchers.anyLong());
        org.mockito.Mockito.doAnswer(call -> batchIds(ids,call.getArgument(0))).when(approvalBatch).findAfter(org.mockito.ArgumentMatchers.anyLong());
        org.mockito.Mockito.doAnswer(call -> batchIds(ids,call.getArgument(0))).when(payoutBatch).findAfter(org.mockito.ArgumentMatchers.anyLong());
        var eligibilityService=new com.woori.wooriduri.settlement.service.SettlementEligibilityService(eligibilityBatch,bankSource);
        var calculationService=new com.woori.wooriduri.settlement.service.SettlementCalculationService(calculationBatch,eligibilityBatch,bankSource);
        var scheduleService=new com.woori.wooriduri.settlement.service.SettlementScheduleService(scheduleBatch,bankSource);
        var approvalService=new com.woori.wooriduri.settlement.service.SettlementApprovalService(approvalBatch,eligibilityBatch,bankSource);
        var payoutService=new com.woori.wooriduri.settlement.service.SettlementPayoutCheckService(payoutBatch,bankSource,new tools.jackson.databind.ObjectMapper());
        long before=batchQuestions();
        assertEquals(101,eligibilityService.evaluatePending());
        assertEquals(101,calculationService.calculatePending());
        assertEquals(101,scheduleService.schedulePending());
        assertEquals(new com.woori.wooriduri.settlement.service.SettlementApprovalService.Result(101,0),approvalService.approvePending());
        // 계좌·입금은 없는 합성 거래이므로 지급 검사는 보류한다. 금액과 승인 처리는 정상 완료해야 한다.
        assertEquals(new com.woori.wooriduri.settlement.service.SettlementPayoutCheckService.Result(0,0,101,0),payoutService.checkPending());
        long used=batchQuestions()-before;
        assertTrue(used<100,"101건 전체 처리 SQL 수: "+used);
        assertEquals(101,bank.queryForObject("SELECT COUNT(*) FROM bank_settlement_db.seller_settlement_items WHERE request_id=? AND approval_status='APPROVED' AND seller_settlement_amount=9700 AND platform_payout_amount=300",Integer.class,request));
        assertEquals(101,bank.queryForObject("SELECT COUNT(*) FROM bank_settlement_db.payout_checks WHERE seller_settlement_item_id IN (SELECT seller_settlement_item_id FROM bank_settlement_db.seller_settlement_items WHERE request_id=?)",Integer.class,request));
        assertEquals(0,approvalService.approvePending().approved());
        assertEquals(101,payoutService.checkPending().held());
        assertEquals(101,bank.queryForObject("SELECT COUNT(*) FROM bank_settlement_db.payout_checks WHERE seller_settlement_item_id IN (SELECT seller_settlement_item_id FROM bank_settlement_db.seller_settlement_items WHERE request_id=?)",Integer.class,request));
        System.out.println("정산 101건의 5단계 묶음 SQL 수: "+used);
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 묶음의 두 번째 항목 저장이 실패하면 같은 묶음의 첫 항목 저장도 함께 롤백되는지 검증합니다.
     */
    @Test
    void rollsBackTheWholeBatchOnWriteFailure() {
        contract(merchant,"APPROVED","ROLLBACK-BATCH");
        addBatchTrades(1);
        repository.insertPendingItems(platform,request);
        var ids=bank.queryForList("SELECT seller_settlement_item_id FROM bank_settlement_db.seller_settlement_items WHERE request_id=? ORDER BY seller_settlement_item_id",Long.class,request);
        var tx=new org.springframework.transaction.support.TransactionTemplate(new org.springframework.jdbc.support.JdbcTransactionManager(bankSource));
        tx.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_NESTED);
        var now=java.time.LocalDateTime.now(java.time.ZoneOffset.UTC);
        var failure=org.junit.jupiter.api.Assertions.assertThrows(org.springframework.dao.DataAccessException.class,()->tx.execute(status -> {
            var facts=eligibility.findAllLocked(ids);
            eligibility.saveAll(java.util.List.of(
                new SettlementEligibilityRepository.Update(facts.get(0),"ELIGIBLE",null,now,now),
                new SettlementEligibilityRepository.Update(facts.get(1),"INVALID_STATUS",null,null,now)));
            return null;
        }));
        assertEquals(3819,((java.sql.SQLException)failure.getRootCause()).getErrorCode());
        assertEquals(2,bank.queryForObject("SELECT COUNT(*) FROM bank_settlement_db.seller_settlement_items WHERE request_id=? AND eligibility_status='PENDING'",Integer.class,request));
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 묶음으로 읽은 항목의 잠금이 트랜잭션 종료 전까지 다른 연결의 수정을 차단하는지 확인합니다.
     */
    @Test
    void batchLocksProtectItemsFromAnotherConnection() throws Exception {
        contract(merchant,"APPROVED","LOCK-BATCH");
        repository.insertPendingItems(platform,request);
        long id=((Number)item().get("seller_settlement_item_id")).longValue();
        assertEquals(1,eligibility.findAllLocked(java.util.List.of(id)).size());
        try (var executor=java.util.concurrent.Executors.newSingleThreadExecutor()) {
            var result=executor.submit(() -> {
                try (var connection=bankSource.getConnection();
                     var statement=connection.prepareStatement("SELECT seller_settlement_item_id FROM bank_settlement_db.seller_settlement_items WHERE seller_settlement_item_id=? FOR UPDATE NOWAIT")) {
                    statement.setLong(1,id);
                    statement.setQueryTimeout(5);
                    try (var ignored=statement.executeQuery()) { return 0; }
                    catch (java.sql.SQLException error) { return error.getErrorCode(); }
                }
            });
            // MySQL ER_LOCK_NOWAIT: 다른 연결이 잠긴 항목을 건드리지 못해야 합니다.
            assertEquals(3572,result.get(15,java.util.concurrent.TimeUnit.SECONDS));
        }
    }

    private java.util.List<Long> batchIds(java.util.List<Long> ids,long after) {
        return ids.stream().filter(id -> id>after).limit(SettlementBatch.SIZE).toList();
    }

    private long batchQuestions() {
        return Long.parseLong(bank.queryForMap("SHOW SESSION STATUS LIKE 'Questions'").get("Value").toString());
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 기존 원천과 분리한 합성 주문·결제·대사 자료를 한 트랜잭션에 묶음 구성합니다.
     */
    private void addBatchTrades(int count) {
        long orderId=bank.queryForObject("SELECT platform_order_id FROM bank_settlement_db.trade_reconciliations WHERE trade_reconciliation_id=?",Long.class,trade);
        String numbers=java.util.stream.IntStream.range(0,count).mapToObj(n -> "SELECT "+n+" AS n").collect(java.util.stream.Collectors.joining(" UNION ALL "));
        bank.update("""
            INSERT INTO bank_interface_db.interface_platform_order
            (source_message_id,platform_id,order_id,merchant_id,pg_id,pg_payment_id,order_amount_krw,
             canceled_amount_krw,currency,order_status,service_completed_at,account_snapshot,source_revision,ordered_at)
            SELECT o.source_message_id,o.platform_id,CONCAT(o.order_id,'-B',n.n),o.merchant_id,o.pg_id,
             CONCAT(o.pg_payment_id,'-B',n.n),10000,0,'KRW','COMPLETED',o.service_completed_at,'{}',1,o.ordered_at
            FROM bank_interface_db.interface_platform_order o JOIN (
            """+numbers+") n WHERE o.order_record_id=?",orderId);
        bank.update("""
            INSERT INTO bank_interface_db.interface_pg_payment
            (source_message_id,pg_id,payment_id,platform_id,merchant_id,order_id,pg_merchant_id,
             amount_krw,cancel_amount_krw,pg_fee_krw,currency,payment_status,approved_at,source_revision)
            SELECT o.source_message_id,o.pg_id,o.pg_payment_id,o.platform_id,o.merchant_id,o.order_id,
             'TEST-MID',10000,0,0,'KRW','APPROVED',o.ordered_at,1
            FROM bank_interface_db.interface_platform_order o
            WHERE o.platform_id=(SELECT platform_code FROM bank_settlement_db.platform WHERE platform_id=?) AND o.order_record_id<>?
            """,platform,orderId);
        bank.update("""
            INSERT INTO bank_settlement_db.trade_reconciliations
            (platform_order_id,pg_payment_id,trade_status,platform_pg_expected_amount,pg_approved_amount,
             platform_pg_cancelled_amount,pg_cancelled_amount,input_snapshot,checked_at)
            SELECT o.order_record_id,p.payment_record_id,'MATCHED',10000,10000,0,0,
             JSON_OBJECT('order_revision',1,'payment_revision',1),UTC_TIMESTAMP(3)
            FROM bank_interface_db.interface_platform_order o
            JOIN bank_interface_db.interface_pg_payment p ON p.pg_id=o.pg_id AND p.payment_id=o.pg_payment_id
            WHERE o.platform_id=(SELECT platform_code FROM bank_settlement_db.platform WHERE platform_id=?) AND o.order_record_id<>?
            """,platform,orderId);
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
    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 신규·예약·실패 재시도 지급에서 원천 금액·버전·승인 스냅샷·명세 변경을 차단하고 자금 보존을 검증합니다.
     */
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
        "ORDER_AMOUNT,SCHEDULED", "ORDER_REVISION,SCHEDULED", "PAYMENT_REVISION,SCHEDULED",
        "APPROVAL_SNAPSHOT,SCHEDULED", "MISSING_SNAPSHOT,SCHEDULED", "STATEMENT_AMOUNT,SCHEDULED",
        "STATEMENT_FEE,SCHEDULED", "ORDER_AMOUNT,RESERVED", "PAYMENT_REVISION,RESERVED",
        "ORDER_AMOUNT,FAILED", "PAYMENT_REVISION,FAILED"
    })
    void blocksChangedEvidenceImmediatelyBeforeTransfer(String change,String phase) {
        var fixture=matchedPayoutFixture();
        var facts=payoutCheck.findLocked(fixture.id(),java.time.LocalDateTime.now(java.time.ZoneOffset.UTC)).orElseThrow();
        payoutCheck.save(facts,"PAYABLE","SUFFICIENT","VALID","CLEAR","CLEAR",facts.allocated(),"[]","{}",java.time.LocalDateTime.now(java.time.ZoneOffset.UTC));
        assertEquals(2,new SettlementPayoutInstructionRepository(bank).insertInstructions(fixture.id(),java.time.LocalDateTime.now(java.time.ZoneOffset.UTC)));
        long payout=bank.queryForObject("SELECT MIN(payout_id) FROM bank_settlement_db.settlement_payout_instruction WHERE seller_settlement_item_id=?",Long.class,fixture.id());
        if ("RESERVED".equals(phase)) {
            new com.woori.wooriduri.corebank.service.CorePayoutReservationService(
                new com.woori.wooriduri.corebank.repository.CorePayoutReservationRepository(bank),
                new com.woori.wooriduri.corebank.repository.CorePayoutValidationRepository(bank),
                new com.woori.wooriduri.corebank.repository.CoreDepositRepository(bank),
                new com.woori.wooriduri.corebank.service.CorePayoutValidationService(
                    new com.woori.wooriduri.corebank.repository.CorePayoutValidationRepository(bank),
                    new com.woori.wooriduri.corebank.repository.CoreDepositAllocationRepository(bank))).reserve(payout);
        }
        if ("FAILED".equals(phase)) bank.update("""
            INSERT INTO bank_core_db.core_transfer
            (payout_id,deposit_id,from_account_id,to_account_id,amount,payload_hash,status,requested_at)
            SELECT payout_id,deposit_id,from_account_id,to_account_id,amount,REPEAT('a',64),'FAILED',UTC_TIMESTAMP(3)
            FROM bank_settlement_db.settlement_payout_instruction WHERE payout_id=?
            """,payout);
        switch (change) {
            case "ORDER_AMOUNT", "ORDER_REVISION" -> bank.update("""
                UPDATE bank_interface_db.interface_platform_order o
                JOIN bank_settlement_db.trade_reconciliations tr ON tr.platform_order_id=o.order_record_id
                SET o.order_amount_krw=o.order_amount_krw+?,o.source_revision=o.source_revision+?
                WHERE tr.trade_reconciliation_id=?
                ""","ORDER_AMOUNT".equals(change)?1:0,"ORDER_REVISION".equals(change)?1:0,trade);
            case "PAYMENT_REVISION" -> bank.update("""
                UPDATE bank_interface_db.interface_pg_payment p
                JOIN bank_settlement_db.trade_reconciliations tr ON tr.pg_payment_id=p.payment_record_id
                SET p.source_revision=p.source_revision+1 WHERE tr.trade_reconciliation_id=?
                """,trade);
            case "APPROVAL_SNAPSHOT" -> bank.update("UPDATE bank_settlement_db.seller_settlement_items SET input_snapshot=JSON_SET(input_snapshot,'$.order_revision',2) WHERE seller_settlement_item_id=?",fixture.id());
            case "MISSING_SNAPSHOT" -> bank.update("UPDATE bank_settlement_db.seller_settlement_items SET input_snapshot=JSON_REMOVE(input_snapshot,'$.payment_revision') WHERE seller_settlement_item_id=?",fixture.id());
            case "STATEMENT_AMOUNT" -> bank.update("UPDATE bank_interface_db.interface_pg_batch_item SET statement_amount=statement_amount+1 WHERE batch_item_id=?",fixture.batchItem());
            case "STATEMENT_FEE" -> bank.update("UPDATE bank_interface_db.interface_pg_batch_item SET statement_fee=1 WHERE batch_item_id=?",fixture.batchItem());
            default -> throw new IllegalArgumentException(change);
        }
        var error=org.junit.jupiter.api.Assertions.assertThrows(
            com.woori.wooriduri.corebank.service.CoreDepositException.class,()-> {
                if ("FAILED".equals(phase)) coreTransfers.retry("regression","evidence-retry",Long.toString(payout),
                    new com.woori.wooriduri.corebank.dto.CoreTransferRetryRequest("재검증 테스트","FAILED"));
                else coreTransfers.execute("regression","evidence-execute",Long.toString(payout));
            });
        assertEquals(change.startsWith("STATEMENT")?"PAYMENT_NOT_ALLOCATED":"PAYMENT_BLOCKED",error.code());
        assertEquals(new java.math.BigDecimal("10000"),bank.queryForObject("SELECT balance FROM bank_core_db.core_account WHERE account_id=?",java.math.BigDecimal.class,fixture.source()));
        assertEquals(new java.math.BigDecimal("0"),bank.queryForObject("SELECT balance FROM bank_core_db.core_account WHERE account_id=?",java.math.BigDecimal.class,fixture.merchantCore()));
        assertEquals(0,bank.queryForObject("SELECT COUNT(*) FROM bank_core_db.core_ledger_entry WHERE transfer_payout_id=?",Integer.class,payout));
        assertEquals(new java.math.BigDecimal("0"),bank.queryForObject("SELECT balance FROM bank_core_db.core_account WHERE account_id=?",java.math.BigDecimal.class,fixture.platformCore()));
        if ("FAILED".equals(phase)) assertEquals("FAILED",bank.queryForObject("SELECT status FROM bank_core_db.core_transfer WHERE payout_id=?",String.class,payout));
        assertEquals(phase.equals("RESERVED")?"RESERVED":"SCHEDULED",bank.queryForObject("SELECT status FROM bank_settlement_db.settlement_payout_instruction WHERE payout_id=?",String.class,payout));
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 계약이 나중에 승인되면 원천 스냅샷을 보존하며 한 번만 연결하고 자격 심사를 재개합니다.
     */
    @Test
    void reconnectsLateApprovedContractAndResumesEligibilityOnce() {
        repository.insertPendingItems(platform,request);
        String before=bank.queryForObject("SELECT input_snapshot->>'$.order_revision' FROM bank_settlement_db.seller_settlement_items WHERE trade_reconciliation_id=?",String.class,trade);
        var recovery=new com.woori.wooriduri.settlement.service.SettlementRequestService(repository,bankSource);
        assertEquals(0,recovery.reconnectMissingContracts());
        long linked=contract(merchant,"APPROVED","LATE");
        bank.update("UPDATE bank_settlement_db.platform_merchant_contract SET confirm_rule=JSON_OBJECT('trigger_source','PG','event','PAYMENT_APPROVED','days',0) WHERE contract_id=?",linked);
        assertEquals(1,recovery.reconnectMissingContracts());
        assertEquals(0,recovery.reconnectMissingContracts());
        assertEquals(linked,((Number)item().get("contract_id")).longValue());
        assertEquals("PENDING",item().get("eligibility_status"));
        assertEquals("PENDING",item().get("calculation_status"));
        assertNull(item().get("eligibility_reason"));
        assertEquals(before,bank.queryForObject("SELECT input_snapshot->>'$.order_revision' FROM bank_settlement_db.seller_settlement_items WHERE trade_reconciliation_id=?",String.class,trade));
        assertEquals("LATE",bank.queryForObject("SELECT input_snapshot->>'$.contract_version' FROM bank_settlement_db.seller_settlement_items WHERE trade_reconciliation_id=?",String.class,trade));
        assertTrue(bank.queryForObject("SELECT input_snapshot->>'$.contract_recovery.previous_reason' FROM bank_settlement_db.seller_settlement_items WHERE trade_reconciliation_id=?",String.class,trade).startsWith("APPROVED_CONTRACT_NOT_FOUND"));
        new com.woori.wooriduri.settlement.service.SettlementEligibilityService(eligibility,bankSource).evaluatePending();
        assertEquals("ELIGIBLE",item().get("eligibility_status"));
    }
    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 승인 계약이 중복이면 보류를 유지하고 중복 해소 후 남은 단일 계약만 연결합니다.
     */
    @Test
    void reconnectsOnlyAfterAmbiguousContractsAreResolved() {
        long first=contract(merchant,"APPROVED","ONE");
        long second=contract(merchant,"APPROVED","TWO");
        repository.insertPendingItems(platform,request);
        var recovery=new com.woori.wooriduri.settlement.service.SettlementRequestService(repository,bankSource);
        assertEquals(0,recovery.reconnectMissingContracts());
        assertNull(item().get("contract_id"));
        bank.update("UPDATE bank_settlement_db.platform_merchant_contract SET status='RETIRED' WHERE contract_id=?",second);
        assertEquals(1,recovery.reconnectMissingContracts());
        assertEquals(first,((Number)item().get("contract_id")).longValue());
    }
    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 원천 변경·거래 보류·별도 보류 사유·취소된 항목은 계약 복구로 우회하지 않습니다.
     */
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"STALE","HELD_ORDER","OTHER_REASON","CANCELED_ITEM","INACTIVE_MERCHANT","INVALID_TEMPLATE"})
    void doesNotReconnectUnsafeOrUnrelatedHolds(String scenario) {
        repository.insertPendingItems(platform,request);
        contract(merchant,"APPROVED","SAFE");
        switch(scenario) {
            case "STALE" -> bank.update("UPDATE bank_interface_db.interface_platform_order o JOIN bank_settlement_db.trade_reconciliations tr ON tr.platform_order_id=o.order_record_id SET o.source_revision=o.source_revision+1 WHERE tr.trade_reconciliation_id=?",trade);
            case "HELD_ORDER" -> bank.update("UPDATE bank_interface_db.interface_platform_order o JOIN bank_settlement_db.trade_reconciliations tr ON tr.platform_order_id=o.order_record_id SET o.hold_status='HELD' WHERE tr.trade_reconciliation_id=?",trade);
            case "OTHER_REASON" -> bank.update("UPDATE bank_settlement_db.seller_settlement_items SET eligibility_reason='MANUAL_HOLD' WHERE trade_reconciliation_id=?",trade);
            case "CANCELED_ITEM" -> bank.update("UPDATE bank_settlement_db.seller_settlement_items SET approval_status='CANCELED' WHERE trade_reconciliation_id=?",trade);
            case "INACTIVE_MERCHANT" -> bank.update("UPDATE bank_settlement_db.merchant SET status='SUSPENDED' WHERE merchant_id=?",merchant);
            case "INVALID_TEMPLATE" -> bank.update("UPDATE bank_settlement_db.platform_template SET status='DRAFT' WHERE platform_template_id=?",template);
            default -> throw new IllegalArgumentException(scenario);
        }
        assertEquals(0,new com.woori.wooriduri.settlement.service.SettlementRequestService(repository,bankSource).reconnectMissingContracts());
        assertNull(item().get("contract_id"));
    }
    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 이미 선택한 계약은 이후 다른 승인 계약이 생겨도 교체하지 않습니다.
     */
    @Test
    void recoveryDoesNotReplaceAnAlreadyLinkedContract() {
        long first=contract(merchant,"APPROVED","ORIGINAL");
        repository.insertPendingItems(platform,request);
        bank.update("UPDATE bank_settlement_db.platform_merchant_contract SET status='RETIRED' WHERE contract_id=?",first);
        contract(merchant,"APPROVED","REPLACEMENT");
        assertEquals(0,new com.woori.wooriduri.settlement.service.SettlementRequestService(repository,bankSource).reconnectMissingContracts());
        assertEquals(first,((Number)item().get("contract_id")).longValue());
    }
    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 백 건을 넘는 계약 미연결 보류 항목을 누락·중복 없이 복구합니다.
     */
    @Test
    void reconnectsMultiplePagesWithoutCreatingDuplicateItems() {
        addBatchTrades(105);
        assertEquals(106,repository.insertPendingItems(platform,request));
        contract(merchant,"APPROVED","PAGES");
        var recovery=new com.woori.wooriduri.settlement.service.SettlementRequestService(repository,bankSource);
        assertEquals(106,recovery.reconnectMissingContracts());
        assertEquals(0,recovery.reconnectMissingContracts());
        assertEquals(106,bank.queryForObject("SELECT COUNT(*) FROM bank_settlement_db.seller_settlement_items WHERE request_id=? AND contract_id IS NOT NULL",Integer.class,request));
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 일일 정산 요청 서비스가 신규 거래가 없어도 기존 계약 미연결 항목을 자동 복구합니다.
     */
    @Test
    void dailyRequestBatchRecoversExistingItemsWithoutNewTrades() {
        repository.insertPendingItems(platform,request);
        long linked=contract(merchant,"APPROVED","AUTO-RECOVER");
        var service=new com.woori.wooriduri.settlement.service.SettlementRequestService(repository,bankSource);
        assertEquals(0,service.createDailyRequests().items());
        assertEquals(linked,((Number)item().get("contract_id")).longValue());
        assertEquals("PENDING",item().get("eligibility_status"));
    }
    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-04
     * 기능: 입점사 미등록으로 보류된 거래도 입점사와 계약 등록 후 올바른 소유자로 연결합니다.
     */
    @Test
    void reconnectsAfterMerchantRegistrationIsResolved() {
        bank.update("UPDATE bank_settlement_db.merchant SET merchant_code='NOT-YET-REGISTERED' WHERE merchant_id=?",merchant);
        repository.insertPendingItems(platform,request);
        assertNull(item().get("merchant_id"));
        bank.update("UPDATE bank_settlement_db.merchant SET merchant_code='TEST' WHERE merchant_id=?",merchant);
        long linked=contract(merchant,"APPROVED","REGISTERED");
        assertEquals(1,new com.woori.wooriduri.settlement.service.SettlementRequestService(repository,bankSource).reconnectMissingContracts());
        assertEquals(linked,((Number)item().get("contract_id")).longValue());
        assertEquals(merchant,((Number)item().get("merchant_id")).longValue());
    }

}
