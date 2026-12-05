/**
 * 담당자: 김다윤
 * 날짜: 2026-12-05
 * 기능: 잠근 정산 대상의 변경 전후 허용 필드만 비교하여 동일 트랜잭션에 이벤트를 저장합니다.
 */
package com.woori.wooriduri.settlement.event;

import java.util.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Repository
public class SettlementEventRepository {
    private final JdbcTemplate bank;
    private final ObjectMapper json;

    public SettlementEventRepository(@Qualifier("bankJdbcTemplate") JdbcTemplate bank, ObjectMapper json) {
        this.bank = bank;
        this.json = json;
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-05
     * 기능: 변경 대상만 번호순으로 잠가 반복 실행과 동시 변경의 이전 상태를 확정합니다.
     */
    Map<Long, JsonNode> snapshot(SettlementEventStage stage, List<Long> scopes) {
        if (scopes.isEmpty()) return Map.of();
        var result = new LinkedHashMap<Long, JsonNode>();
        // 식별자와 JSON 식은 enum의 고정 문자열만 사용하고 업무 값은 바인딩한다.
        bank.query("SELECT " + stage.id + "," + stage.json() + " FROM bank_settlement_db." + stage.table
            + " WHERE " + stage.scope + " IN (" + String.join(",", Collections.nCopies(scopes.size(), "?"))
            + ") ORDER BY " + stage.id + " FOR UPDATE", rs -> {
                result.put(rs.getLong(1), json.readTree(rs.getString(2)));
            }, scopes.toArray());
        return result;
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-05
     * 기능: 실제로 달라진 행만 기록하여 같은 대기 상태의 반복 기록을 막고 상태 복귀는 보존합니다.
     */
    void recordChanges(SettlementEventStage stage, Map<Long, JsonNode> before, Map<Long, JsonNode> after) {
        var rows = new ArrayList<Object[]>();
        after.forEach((id, state) -> {
            if (!Objects.equals(before.get(id), state)) {
                rows.add(new Object[]{stage.entityType, id, stage.name(), "settlement-" + UUID.randomUUID(),
                    before.containsKey(id) ? before.get(id).toString() : null, state.toString()});
            }
        });
        if (rows.isEmpty()) return;
        bank.batchUpdate("""
            INSERT INTO bank_settlement_db.settlement_event
              (actor_id,entity_type,entity_id,event_type,event_key,evidence,occurred_at)
            VALUES (NULL,?,?,?,?,JSON_OBJECT('schema_version',1,'source','SETTLEMENT',
              'before',CAST(? AS JSON),'after',CAST(? AS JSON)),UTC_TIMESTAMP(3))
            """, rows);
    }

    /**
     * 담당자: 김다윤
     * 날짜: 2026-12-05
     * 기능: 계정계가 확정한 지급 결과를 지시·차수·상태 키로 한 번만 기록합니다.
     */
    void recordPayoutResult(long payoutId) {
        bank.update("""
            INSERT INTO bank_settlement_db.settlement_event
              (actor_id,entity_type,entity_id,event_type,event_key,evidence,occurred_at)
            SELECT NULL,'PAYOUT',p.payout_id,CONCAT('PAYOUT_',t.status),
              CONCAT('payout:',p.payout_id,':',t.attempt_count,':',t.status),
              JSON_OBJECT('schema_version',1,'source','SETTLEMENT','payout_id',p.payout_id,
                'seller_settlement_item_id',p.seller_settlement_item_id,'recipient_type',p.recipient_type,
                'deposit_id',p.deposit_id,'amount',t.amount,'status',t.status,
                'attempt_count',t.attempt_count,'completed_at',t.completed_at),UTC_TIMESTAMP(3)
            FROM bank_settlement_db.settlement_payout_instruction p
            JOIN bank_core_db.core_transfer t ON t.payout_id=p.payout_id
            WHERE p.payout_id=? AND t.status IN ('SUCCEEDED','FAILED')
            ON DUPLICATE KEY UPDATE event_key=settlement_event.event_key
            """, payoutId);
    }
}
