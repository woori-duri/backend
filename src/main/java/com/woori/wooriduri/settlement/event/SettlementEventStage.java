/**
 * 담당자: 김다윤
 * 날짜: 2026-12-05
 * 기능: 정산 이벤트별 대상 테이블과 개인정보를 제외한 기록 필드를 정의합니다.
 */
package com.woori.wooriduri.settlement.event;

public enum SettlementEventStage {
    TRADE_RECONCILED("TRADE", "trade_reconciliations", "trade_reconciliation_id", "platform_order_id",
        "platform_order_id,pg_payment_id,trade_status,trade_reason,platform_pg_expected_amount,pg_approved_amount,platform_pg_cancelled_amount,pg_cancelled_amount",
        "'order_revision',JSON_EXTRACT(input_snapshot,'$.order_revision'),'payment_revision',JSON_EXTRACT(input_snapshot,'$.payment_revision')"),
    REQUEST_CREATED("REQUEST", "settlement_request", "request_id", "platform_id",
        "platform_id,external_request_id,status", ""),
    ITEM_CREATED("ITEM", "seller_settlement_items", "seller_settlement_item_id", "request_id",
        "request_id,trade_reconciliation_id,contract_id,merchant_id,eligibility_status,eligibility_reason,calculation_status,calculation_reason", ""),
    CONTRACT_LINKED("ITEM", "seller_settlement_items", "seller_settlement_item_id", "seller_settlement_item_id",
        "contract_id,merchant_id,eligibility_status,eligibility_reason,calculation_status,calculation_reason",
        "'contract_version',JSON_EXTRACT(input_snapshot,'$.contract_version')"),
    ELIGIBILITY_CHANGED("ITEM", "seller_settlement_items", "seller_settlement_item_id", "seller_settlement_item_id",
        "contract_id,eligibility_status,eligibility_reason,qualified_at",
        "'trigger_source',JSON_EXTRACT(input_snapshot,'$.eligibility.trigger_source'),'trigger_event',JSON_EXTRACT(input_snapshot,'$.eligibility.event'),'days',JSON_EXTRACT(input_snapshot,'$.eligibility.days')"),
    AMOUNT_CALCULATED("ITEM", "seller_settlement_items", "seller_settlement_item_id", "seller_settlement_item_id",
        "contract_id,calculation_status,calculation_reason,settlement_base_amount,platform_fee_amount,seller_settlement_amount,platform_payout_amount,seller_discount_burden_amount,seller_pg_fee_burden_amount",
        "'contract_version',JSON_EXTRACT(input_snapshot,'$.calculation.contract_version'),'fee_bps',JSON_EXTRACT(input_snapshot,'$.calculation.fee_bps'),'rounding',JSON_EXTRACT(input_snapshot,'$.calculation.rounding')"),
    PAYOUT_SCHEDULED("ITEM", "seller_settlement_items", "seller_settlement_item_id", "seller_settlement_item_id",
        "qualified_at,scheduled_payout_date,scheduled_at,calculation_status,calculation_reason", ""),
    APPROVAL_CHANGED("ITEM", "seller_settlement_items", "seller_settlement_item_id", "seller_settlement_item_id",
        "approval_status,approval_mode,approved_at,contract_id",
        "'reason',JSON_EXTRACT(input_snapshot,'$.approval.reason')"),
    FUNDING_RECONCILED("PG_DEPOSIT_RECONCILIATION", "pg_deposit_reconciliations", "pg_deposit_reconciliation_id", "batch_record_id",
        "batch_record_id,deposit_id,deposit_status,deposit_reason,statement_pg_payout_amount,verified_bank_deposit_amount,core_posted_amount", ""),
    PG_PAYMENT_RECONCILED("PG_PAYMENT_RECONCILIATION", "pg_settlement_reconciliations", "pg_settlement_reconciliation_id", "batch_item_id",
        "batch_item_id,payment_record_id,status,reason,calculated_pg_expected_amount,statement_pg_settlement_amount,calculated_pg_fee_amount,statement_pg_fee_amount", ""),
    PAYOUT_CHECK_CHANGED("ITEM", "payout_checks", "seller_settlement_item_id", "seller_settlement_item_id",
        "payout_status,fund_check_status,seller_check_status,duplicate_check_status,hold_check_status,reason_codes,scheduled_payout_date,seller_planned_payout_amount", ""),
    PAYOUT_INSTRUCTED("PAYOUT", "settlement_payout_instruction", "payout_id", "seller_settlement_item_id",
        "seller_settlement_item_id,deposit_id,recipient_type,amount,scheduled_at,status", "");

    final String entityType;
    final String table;
    final String id;
    final String scope;
    final String fields;
    final String extra;

    SettlementEventStage(String entityType, String table, String id, String scope, String fields, String extra) {
        this.entityType = entityType;
        this.table = table;
        this.id = id;
        this.scope = scope;
        this.fields = fields;
        this.extra = extra;
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-05
     * 기능: 고정 허용 목록의 컬럼만 JSON 표현식으로 변환합니다.
     */
    String json() {
        String fieldsSql = java.util.Arrays.stream(fields.split(","))
            .map(field -> "'" + field + "'," + field).collect(java.util.stream.Collectors.joining(","));
        return "JSON_OBJECT(" + fieldsSql + (extra.isEmpty() ? "" : "," + extra) + ")";
    }
}
