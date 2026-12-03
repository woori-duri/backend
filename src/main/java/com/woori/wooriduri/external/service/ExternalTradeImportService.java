/**
 * 담당자: 최종관
 * 날짜: 2026-12-03
 * 기능: 플랫폼 주문과 PG 결제를 전체·신규 범위로 읽거나 미완료 주문을 다시 확인해 은행 대외계에 묶음으로 저장하고 이미 수집한 원천 위치를 알려 줍니다.
 */
/**
 * 담당자: 김다윤
 * 날짜: 2026-12-03
 * 기능: 7-2에서 제거한 contract_snapshot 조회를 주석으로 보존하고 현재 주문 컬럼만 수집하도록 맞춥니다.
 */
package com.woori.wooriduri.external.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.sql.DataSource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** 플랫폼·PG의 원천 거래를 읽어 은행 대외계에 수집한다. */
@Service
public class ExternalTradeImportService {
    private static final Logger log = LoggerFactory.getLogger(ExternalTradeImportService.class);
    // 원천 스키마의 내부 번호는 조인에만 쓰고 은행에는 양쪽이 공유하는 업무 코드를 저장한다.
    private static final String ORDERS = """
        SELECT c.platform_code AS platform_id, t.order_id, s.merchant_code AS merchant_id,
               t.pg_id, t.pg_payment_id, t.amount_krw AS order_amount_krw,
               CASE WHEN t.cancel_status = 'CONFIRMED' THEN t.amount_krw ELSE 0 END AS canceled_amount_krw,
               'KRW' AS currency, t.status AS order_status, t.service_completed_at,
               -- 7-2에서 contract_snapshot이 제거되어 기존 조회문은 보관용으로 주석 처리한다.
               -- t.contract_snapshot, s.account_snapshot, t.source_revision, t.completion_event,
               s.account_snapshot, t.source_revision, t.completion_event,
               t.hold_status, t.created_at AS ordered_at, t.cancel_status
        FROM platform_db.platform_trade t
        JOIN platform_db.platform_company c ON c.platform_key = t.platform_key
        JOIN platform_db.platform_seller s ON s.seller_id = t.seller_id AND s.platform_key = t.platform_key
        WHERE t.trade_id > ? AND t.status IN ('PAID', 'COMPLETED', 'CANCELED')
        ORDER BY t.trade_id LIMIT ?
        """;
    private static final String PAYMENTS = """
        SELECT t.pg_id, t.payment_id, m.platform_code AS platform_id, t.merchant_ref AS merchant_id,
               t.order_ref AS order_id, m.pg_merchant_id, t.amount_krw,
               CASE WHEN t.status = 'CANCELED' THEN t.amount_krw ELSE 0 END AS cancel_amount_krw,
               0 AS pg_fee_krw, 'KRW' AS currency, t.status AS payment_status, t.approved_at,
               t.canceled_at, t.source_revision
        FROM pg_db.pg_transaction t
        JOIN pg_db.pg_merchant m ON m.merchant_key = t.merchant_key AND m.pg_id = t.pg_id
        WHERE t.transaction_id > ?
        ORDER BY t.transaction_id LIMIT ?
        """;
    private static final int PAGE_SIZE = 250;
    private static final int RECHECK_CHUNK = 500;

    private final JdbcTemplate platform;
    private final JdbcTemplate pg;
    private final JdbcTemplate bank;
    private final ObjectMapper json;
    private final TransactionTemplate transaction;

    public ExternalTradeImportService(@Qualifier("platformJdbcTemplate") JdbcTemplate platform,
            @Qualifier("pgJdbcTemplate") JdbcTemplate pg, @Qualifier("bankJdbcTemplate") JdbcTemplate bank,
            @Qualifier("bankDataSource") DataSource bankDataSource, ObjectMapper json) {
        this.platform = platform;
        this.pg = pg;
        this.bank = bank;
        this.json = json;
        this.transaction = new TransactionTemplate(new JdbcTransactionManager(bankDataSource));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 수동 수집에서 주문과 결제 전체의 최신 버전을 확인합니다.
     */
    public ImportResult collect() {
        return new ImportResult(
            collect(platform, ORDERS, "t.trade_id", true),
            collect(pg, PAYMENTS, "t.transaction_id", false));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 현재 원천 DB의 마지막 번호를 읽어 자동 수집 시작점을 잡습니다.
     */
    public long latestOrderId() {
        return platform.queryForObject("SELECT COALESCE(MAX(trade_id), 0) FROM platform_db.platform_trade", Long.class);
    }

    public long latestPaymentId() {
        return pg.queryForObject("SELECT COALESCE(MAX(transaction_id), 0) FROM pg_db.pg_transaction", Long.class);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-02
     * 기능: 은행 대외계에 이미 수집된 플랫폼 주문의 최대 원천 번호를 자동 수집 시작점으로 반환합니다.
     */
    public long collectedOrderId() {
        return collectedSourceId("PLATFORM", "PLATFORM_ORDER");
    }

    public long collectedPaymentId() {
        return collectedSourceId("PG", "PG_PAYMENT");
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-02
     * 기능: 서비스 미완료이거나 보류 중인 수집 주문의 원천을 다시 읽어 수정 차수가 올라간 주문만 갱신합니다.
     */
    public int recheckOpenOrders() {
        // 신규 수집은 원천 번호 이후만 읽으므로 체크아웃 완료·보류 변경 같은 기존 주문 수정은 여기서 반영한다.
        Map<Long, Long> known = knownRevisions("""
            SELECT CAST(SUBSTRING_INDEX(m.external_id, ':', 1) AS UNSIGNED), o.source_revision
            FROM bank_interface_db.interface_platform_order o
            JOIN bank_interface_db.interface_message m ON m.message_id = o.source_message_id
            WHERE o.order_status = 'PAID' OR o.hold_status <> 'CLEAR'
            """);
        return recheck(platform, ORDERS, "t.trade_id", true, known);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-02
     * 기능: 미완료 주문에 연결된 승인 결제의 원천을 다시 읽어 취소 등으로 수정 차수가 올라간 결제만 갱신합니다.
     */
    public int recheckOpenPayments() {
        Map<Long, Long> known = knownRevisions("""
            SELECT CAST(SUBSTRING_INDEX(m.external_id, ':', 1) AS UNSIGNED), p.source_revision
            FROM bank_interface_db.interface_pg_payment p
            JOIN bank_interface_db.interface_message m ON m.message_id = p.source_message_id
            WHERE p.payment_status = 'APPROVED' AND EXISTS (
                SELECT 1 FROM bank_interface_db.interface_platform_order o
                WHERE o.platform_id = p.platform_id AND o.order_id = p.order_id
                  AND (o.order_status = 'PAID' OR o.hold_status <> 'CLEAR'))
            """);
        return recheck(pg, PAYMENTS, "t.transaction_id", false, known);
    }

    private Map<Long, Long> knownRevisions(String sql) {
        Map<Long, Long> known = new HashMap<>();
        bank.query(sql, (rs, index) -> known.put(rs.getLong(1), rs.getLong(2)));
        return known;
    }

    private int recheck(JdbcTemplate source, String sql, String sourceId, boolean order, Map<Long, Long> known) {
        if (known.isEmpty()) {
            return 0;
        }
        int applied = 0;
        List<Long> ids = new ArrayList<>(known.keySet());
        Collections.sort(ids);
        for (int from = 0; from < ids.size(); from += RECHECK_CHUNK) {
            List<Long> chunk = ids.subList(from, Math.min(from + RECHECK_CHUNK, ids.size()));
            // 은행이 가진 차수보다 높은 원천만 저장한다. 바뀌지 않은 주문은 쓰기 없이 건너뛴다.
            var changed = readByIds(source, sql, sourceId, chunk).stream()
                .filter(row -> ((Number) row.get("source_revision")).longValue()
                    > known.get(((Number) row.get("source_id")).longValue()))
                .toList();
            applied += saveAll(changed, order);
        }
        return applied;
    }

    private static List<Map<String, Object>> readByIds(JdbcTemplate source, String sql, String sourceId, List<Long> ids) {
        // 범위 조건을 번호 목록 조건으로 바꾼다. 원천 값과 번호는 모두 바인딩한다.
        String select = sql.replace("SELECT ", "SELECT " + sourceId + " AS source_id, ")
            .replaceFirst(Pattern.quote(sourceId + " > ?"),
                Matcher.quoteReplacement(sourceId + " IN (" + repeat("?", ids.size()) + ")"))
            .replace("LIMIT ?", "");
        return source.queryForList(select, ids.toArray());
    }

    private long collectedSourceId(String peerType, String messageType) {
        // external_id는 "원천 행 번호:수정 차수" 형식이다. 은행 DB가 초기화되어 수집분이 없으면 0부터 다시 수집한다.
        // 원천만 초기화되어 번호가 은행 기록보다 작아진 경우는 수동 전체 수집으로 맞춘다.
        return bank.queryForObject("""
            SELECT COALESCE(MAX(CAST(SUBSTRING_INDEX(external_id, ':', 1) AS UNSIGNED)), 0)
            FROM bank_interface_db.interface_message
            WHERE direction = 'IN' AND peer_type = ? AND message_type = ?
            """, Long.class, peerType, messageType);
    }

    public NewCollection collectNewOrders(long after, LocalDateTime throughUtc) {
        return collectNew(platform, ORDERS, "platform_db.platform_trade", "trade_id", "created_at",
            true, after, latestOrderId(), throughUtc);
    }

    public NewCollection collectNewPayments(long after, LocalDateTime throughUtc) {
        return collectNew(pg, PAYMENTS, "pg_db.pg_transaction", "transaction_id", "approved_at",
            false, after, latestPaymentId(), throughUtc);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-03
     * 기능: 새 원천 행 중 기준 시각이 지났고 은행에 없는 건만 수집해 다음 수집 위치와 반영 건수를 돌려주고 미래 시각의 행은 다음 검사로 미룹니다.
     */
    private NewCollection collectNew(JdbcTemplate source, String sql, String table, String id, String time,
            boolean order, long after, long upper, LocalDateTime throughUtc) {
        if (upper <= after) {
            return new NewCollection(after, 0);
        }
        // 미래 거래 뒤에 현재 거래가 들어와도 현재 거래는 이번에 처리한다.
        // 다음 검사에서는 첫 미래 거래부터 다시 확인하며 이미 반영된 데이터는 번호만 비교해 건너뛴다.
        Long nextPending = source.queryForObject("SELECT MIN(" + id + ") FROM " + table
            + " WHERE " + id + " > ? AND " + id + " <= ? AND " + time + " > ?",
            Long.class, after, upper, throughUtc);
        List<Long> missing = missingIds(source, sql, "t." + id, "t." + time, order, after, upper, throughUtc);
        long applied = 0;
        for (int from = 0; from < missing.size(); from += PAGE_SIZE) {
            List<Long> chunk = missing.subList(from, Math.min(from + PAGE_SIZE, missing.size()));
            applied += saveAll(readByIds(source, sql, "t." + id, chunk), order);
        }
        return new NewCollection(nextPending == null ? upper : nextPending - 1, applied);
    }

    /** 신규 수집 결과: 다음 수집 위치와 이번에 새로 반영한 원천 버전 수. */
    public record NewCollection(long next, long applied) {}

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-03
     * 기능: 원천 번호와 수정 차수만 비교해 은행이 아직 반영하지 않은 원천 번호를 반환합니다.
     */
    private List<Long> missingIds(JdbcTemplate source, String sql, String sourceId, String time, boolean order,
            long after, long upper, LocalDateTime throughUtc) {
        // 원천 번호와 거래 날짜의 순서가 섞여 있어도 이미 가져온 거래의 본문을 다시 읽지 않는다.
        var collected = new HashSet<>(bank.queryForList("""
            SELECT external_id FROM bank_interface_db.interface_message
            WHERE direction = 'IN' AND peer_type = ? AND message_type = ? AND status = 'APPLIED'
              AND CAST(SUBSTRING_INDEX(external_id, ':', 1) AS UNSIGNED) > ?
            """, String.class, order ? "PLATFORM" : "PG", order ? "PLATFORM_ORDER" : "PG_PAYMENT", after));
        String select = "SELECT " + sourceId + ", t.source_revision " + sql.substring(sql.indexOf("FROM "))
            .replace("ORDER BY", "AND " + sourceId + " <= ? AND " + time + " <= ? ORDER BY")
            .replace("LIMIT ?", "");
        List<Long> missing = new ArrayList<>();
        source.query(select, rs -> {
            if (!collected.contains(rs.getLong(1) + ":" + rs.getLong(2))) {
                missing.add(rs.getLong(1));
            }
        }, after, upper, throughUtc);
        return missing;
    }

    /** 수동 수집은 이전 거래의 수정 차수까지 원천 전체를 다시 읽는다. */
    private long collect(JdbcTemplate source, String sql, String sourceId, boolean order) {
        long after = 0;
        long applied = 0;
        String select = sql.replace("SELECT ", "SELECT " + sourceId + " AS source_id, ");
        while (true) {
            var rows = source.queryForList(select, after, PAGE_SIZE);
            applied += saveAll(rows, order);
            if (rows.size() < PAGE_SIZE) {
                return applied;
            }
            after = ((Number) rows.getLast().get("source_id")).longValue();
        }
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-03
     * 기능: 원천 행 묶음을 한 트랜잭션으로 저장하고, 묶음이 실패하면 한 건씩 다시 저장해 정상 거래를 보존합니다.
     */
    private int saveAll(List<Map<String, Object>> rows, boolean order) {
        if (rows.isEmpty()) {
            return 0;
        }
        try {
            return transaction.execute(status -> save(rows, order));
        } catch (RuntimeException exception) {
            // 묶음 전체가 롤백된 상태다. 문제가 있는 행에서는 아래에서 같은 예외가 다시 발생해 호출한 쪽에 전달된다.
            log.warn("거래 {}건 묶음 저장에 실패해 한 건씩 다시 저장합니다. {}", rows.size(),
                exception.getClass().getSimpleName());
        }
        int applied = 0;
        for (var row : rows) {
            applied += transaction.execute(status -> save(List.of(row), order));
        }
        return applied;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-03
     * 기능: 원문 기록과 은행 사본을 행 수와 관계없이 같은 횟수의 SQL로 저장하고 새로 반영한 건수를 반환합니다.
     */
    private int save(List<Map<String, Object>> rows, boolean order) {
        String peerType = order ? "PLATFORM" : "PG";
        String messageType = order ? "PLATFORM_ORDER" : "PG_PAYMENT";
        List<Incoming> incoming = rows.stream().map(row -> {
            String payload = json.writeValueAsString(row);
            // 원천 행 번호와 수정 차수를 합쳐 한 버전의 수집을 식별한다.
            return new Incoming(row, (String) row.get(order ? "platform_id" : "pg_id"),
                row.get("source_id") + ":" + row.get("source_revision"), payload, sha256(payload));
        }).toList();

        // 원문 기록과 은행 사본 저장은 같은 트랜잭션이다. 중간에 실패하면 함께 롤백된다.
        List<Object> inserts = new ArrayList<>();
        List<Object> keys = new ArrayList<>();
        for (Incoming item : incoming) {
            Collections.addAll(inserts, peerType, item.peer(), messageType, item.reference(), item.payload(), item.hash());
            Collections.addAll(keys, peerType, item.peer(), messageType, item.reference());
        }
        bank.update("""
            INSERT INTO bank_interface_db.interface_message
                (direction, peer_type, peer_id, message_type, external_id, payload, payload_hash, status, created_at)
            VALUES %s
            ON DUPLICATE KEY UPDATE message_id = message_id
            """.formatted(repeat("('IN', ?, ?, ?, ?, ?, ?, 'RECEIVED', UTC_TIMESTAMP(3))", rows.size())),
            inserts.toArray());
        // 고유 키 전체를 조건으로 주어 이번 묶음의 행만 잠근다.
        Map<String, Message> messages = new HashMap<>();
        bank.query("""
            SELECT peer_id, external_id, message_id, payload_hash, status FROM bank_interface_db.interface_message
            WHERE (direction, peer_type, peer_id, message_type, external_id) IN (%s) FOR UPDATE
            """.formatted(repeat("('IN', ?, ?, ?, ?)", rows.size())),
            rs -> {
                messages.put(rs.getString(1) + "|" + rs.getString(2),
                    new Message(rs.getLong(3), rs.getString(4), rs.getString(5)));
            }, keys.toArray());

        List<Map<String, Object>> pending = new ArrayList<>();
        List<Object> messageIds = new ArrayList<>();
        for (Incoming item : incoming) {
            Message message = messages.get(item.peer() + "|" + item.reference());
            if (!item.hash().equals(message.hash())) {
                throw new IllegalStateException("같은 원천 거래 버전의 내용이 달라졌습니다. " + messageType + " " + item.reference());
            }
            if (!"APPLIED".equals(message.status())) {
                pending.add(item.row());
                messageIds.add(message.id());
            }
        }
        if (pending.isEmpty()) {
            return 0;
        }
        upsert(pending, order, messageIds);
        bank.update("""
            UPDATE bank_interface_db.interface_message SET status = 'APPLIED', processed_at = UTC_TIMESTAMP(3)
            WHERE message_id IN (%s)
            """.formatted(repeat("?", messageIds.size())), messageIds.toArray());
        return pending.size();
    }

    private void upsert(List<Map<String, Object>> rows, boolean order, List<Object> messageIds) {
        String table = order ? "interface_platform_order" : "interface_pg_payment";
        var columns = new ArrayList<>(rows.getFirst().keySet());
        columns.remove("source_id");
        columns.remove("source_revision");
        columns.add(0, "source_message_id");
        // MySQL은 대입 순서대로 평가하므로 비교 기준인 원천 버전은 마지막에 갱신한다.
        columns.add("source_revision");
        var updates = columns.stream()
            .map(column -> column + " = IF(incoming.source_revision > " + table + ".source_revision, incoming."
                + column + ", " + table + "." + column + ")")
            .toList();
        List<Object> values = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            for (String column : columns) {
                values.add(column.equals("source_message_id") ? messageIds.get(i) : rows.get(i).get(column));
            }
        }
        // 컬럼명은 위 고정 SELECT의 별칭이며 원천 값은 모두 바인딩한다.
        // 결제 재수집에는 deposit_id와 allocated_amount를 포함하지 않아 확정된 입금 귀속을 보존한다.
        bank.update("INSERT INTO bank_interface_db." + table + " (" + String.join(", ", columns) + ") VALUES "
            + repeat("(" + repeat("?", columns.size()) + ")", rows.size()) + " AS incoming "
            + "ON DUPLICATE KEY UPDATE " + String.join(", ", updates), values.toArray());
    }

    private static String repeat(String part, int count) {
        return String.join(", ", Collections.nCopies(count, part));
    }

    private record Incoming(Map<String, Object> row, String peer, String reference, String payload, String hash) {}

    private record Message(long id, String hash, String status) {}

    static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256을 사용할 수 없습니다.", exception);
        }
    }

    /** 이번 실행에서 새로 반영 처리한 원천 버전별 건수. */
    public record ImportResult(long orders, long payments) {}
}
