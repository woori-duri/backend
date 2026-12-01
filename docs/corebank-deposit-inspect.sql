-- 담당자: 최종관
-- 날짜: 2026-11-30
-- 기능: 모의 입금에 따른 계좌 잔액과 원장 변화를 조회합니다.
-- 1. 관찰용 두 계좌의 현재 잔액: 재원 +600만원, 상대계정 -600만원.
SELECT account_id, holder_name, owner_type, balance, held_balance, updated_at AS updated_at_utc
FROM bank_core_db.core_account
WHERE account_number IN ('SIM-DEMO-FUND-001', 'SIM-DEMO-CLEARING-001')
ORDER BY account_id;

-- 2. 실제 합산 입금 한 행. 입금 성공(SUCCEEDED)과 대사 대기(PENDING)를 구분해서 본다.
SELECT deposit_id, bank_transaction_ref, external_deposit_id, pg_id, account_id, counter_account_id,
       amount, deposit_status, reconciliation_status, deposited_at AS deposited_at_utc,
       CONVERT_TZ(deposited_at, '+00:00', '+09:00') AS deposited_at_kst
FROM bank_core_db.core_deposit WHERE bank_transaction_ref = 'DEMO-BANK-TRANSFER-001';

-- 3. 해당 입금의 원장 두 행: DEBIT 감소 / CREDIT 증가, balance_after는 처리 직후 잔액.
SELECT l.entry_id, l.deposit_id, l.account_id, a.holder_name, l.entry_side, l.amount,
       l.balance_after, l.occurred_at AS occurred_at_utc
FROM bank_core_db.core_ledger_entry l
JOIN bank_core_db.core_account a ON a.account_id = l.account_id
WHERE l.deposit_id = (SELECT deposit_id FROM bank_core_db.core_deposit
                      WHERE bank_transaction_ref = 'DEMO-BANK-TRANSFER-001')
ORDER BY l.entry_id;

-- 4. 동일 요청을 재전송했어도 입금 1개, 원장 2개인지 확인한다.
SELECT COUNT(DISTINCT d.deposit_id) AS deposit_count, COUNT(l.entry_id) AS ledger_count
FROM bank_core_db.core_deposit d
LEFT JOIN bank_core_db.core_ledger_entry l ON l.deposit_id = d.deposit_id
WHERE d.bank_transaction_ref = 'DEMO-BANK-TRANSFER-001';
