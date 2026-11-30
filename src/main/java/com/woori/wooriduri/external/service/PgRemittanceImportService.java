/**
 * 담당자: 최종관
 * 날짜: 2026-11-30
 * 기능: PG 모의 송금 완료 기록을 검증해 계정계 입금 처리에 전달합니다.
 */
package com.woori.wooriduri.external.service;

import javax.sql.DataSource;

import com.woori.wooriduri.corebank.dto.CoreDepositCreateRequest;
import com.woori.wooriduri.corebank.service.CoreDepositException;
import com.woori.wooriduri.corebank.service.CoreDepositService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** PG의 모의 송금 완료 전문을 읽어 계정계의 기존 입금 처리에 전달한다. */
@Service
public class PgRemittanceImportService {
    private static final Logger log = LoggerFactory.getLogger(PgRemittanceImportService.class);
    private static final int PAGE_SIZE = 100;

    private final JdbcTemplate pg;
    private final JdbcTemplate bank;
    private final CoreDepositService deposits;
    private final ObjectMapper json;
    private final TransactionTemplate transaction;

    public PgRemittanceImportService(@Qualifier("pgJdbcTemplate") JdbcTemplate pg,
            @Qualifier("bankJdbcTemplate") JdbcTemplate bank,
            @Qualifier("bankDataSource") DataSource bankDataSource, CoreDepositService deposits, ObjectMapper json) {
        this.pg = pg;
        this.bank = bank;
        this.deposits = deposits;
        this.json = json;
        this.transaction = new TransactionTemplate(new JdbcTransactionManager(bankDataSource));
    }

    /** 명세인 PG_DEPOSIT 전문은 건드리지 않는다. 송금 완료 타입만 읽는다. */
    public ImportResult collect() {
        long after = 0;
        int accepted = 0;
        int rejected = 0;
        while (true) {
            var rows = pg.query("""
                SELECT o.outbox_id, o.payload, m.pg_id, m.pg_merchant_id, m.platform_code, m.bank_fund_account_ref
                FROM pg_db.pg_outbox o JOIN pg_db.pg_merchant m ON m.merchant_key = o.merchant_key
                WHERE o.outbox_id > ? AND o.message_type = 'PG_REMITTANCE_COMPLETED'
                  AND o.status IN ('PENDING', 'RETRY', 'ACKED')
                ORDER BY o.outbox_id LIMIT ?
                """, (rs, index) -> new Source(rs.getLong(1), rs.getString(2), rs.getString(3),
                    rs.getString(4), rs.getString(5), rs.getString(6)), after, PAGE_SIZE);
            // 원천 행마다 은행 트랜잭션을 열어 한 건의 검증 실패가 다른 건에 영향을 주지 않게 한다.
            for (Source source : rows) {
                after = source.id();
                try {
                    transaction.executeWithoutResult(status -> post(source));
                    accepted++;
                } catch (InvalidRemittance exception) {
                    rejected++;
                    log.warn("모의 송금 원천 행 {} 처리 불가. {}", source.id(), exception.getMessage());
                } catch (CoreDepositException exception) {
                    rejected++;
                    log.warn("모의 송금 원천 행 {} 계정계 처리 불가. 오류 코드 {}", source.id(), exception.code());
                }
            }
            if (rows.size() < PAGE_SIZE) {
                return new ImportResult(accepted, rejected);
            }
        }
    }

    private void post(Source source) {
        JsonNode body = json.readTree(source.payload());
        String reference = text(body, "bank_transaction_ref", 100);
        String batch = text(body, "batch_id", 100);
        String amount = text(body, "amount", 19);
        String currency = text(body, "currency", 3);
        if (!source.pgId().equals(text(body, "pg_id", 64))
                || !source.account().equals(text(body, "account_ref", 64))) {
            throw new InvalidRemittance("원천 PG 또는 재원 계좌가 전문과 일치하지 않습니다.");
        }
        // 송금 전문의 계좌번호를 은행의 플랫폼·PG·MID 등록과 대조하고, 은행 내부 계좌 ID를 구한다.
        var fund = bank.queryForList("""
            SELECT a.account_id FROM bank_interface_db.interface_platform i
            JOIN bank_settlement_db.platform p ON p.platform_id = i.platform_id
            JOIN bank_core_db.core_account a ON a.account_id = i.fund_account_id
            WHERE p.platform_code = ? AND i.pg_id = ? AND i.pg_merchant_id = ?
              AND a.account_number = ? AND a.owner_type = 'FUND'
            """, String.class, source.platformCode(), source.pgId(), source.mid(), source.account());
        // 최종 목데이터에서 외부 자금 유입을 기록하는 모의 상대계좌 번호를 사용한다.
        var clearing = bank.queryForList("""
            SELECT account_id FROM bank_core_db.core_account
            WHERE account_number = 'SIM-CLEARING-001' AND owner_type = 'EXTERNAL_CLEARING'
            """, String.class);
        if (fund.size() != 1 || clearing.size() != 1) {
            throw new InvalidRemittance("등록된 재원 계좌 또는 모의 상대계좌를 찾을 수 없습니다.");
        }

        // 같은 은행 거래번호의 재수집은 계정계가 멱등 처리한다. 잔액과 원장은 최초 반영 때만 바뀐다.
        // 명세 도착 여부는 검사하지 않는다. 계정계는 이 입금을 대사 대기 상태로 저장한다.
        deposits.receive("pg-remittance:" + source.pgId(), reference,
            new CoreDepositCreateRequest(reference, batch, source.pgId(), fund.getFirst(),
                clearing.getFirst(), amount, currency));
    }

    private static String text(JsonNode body, String field, int maxLength) {
        JsonNode value = body.path(field);
        if (!value.isTextual() || value.asText().isBlank() || value.asText().length() > maxLength) {
            throw new InvalidRemittance(field + " 항목이 올바르지 않습니다.");
        }
        return value.asText();
    }

    private record Source(long id, String payload, String pgId, String mid, String platformCode, String account) {}

    private static final class InvalidRemittance extends RuntimeException {
        private InvalidRemittance(String message) {
            super(message);
        }
    }

    /** 접수에는 기존 입금 결과를 반환한 재수집도 포함한다. */
    public record ImportResult(int accepted, int rejected) {}
}
