/**
 * 담당자: 최종관
 * 날짜: 2026-11-29
 * 기능: 합산 입금의 멱등성·잠금·잔액·원장 처리를 은행 DB 트랜잭션으로 확정합니다.
 */
package com.woori.wooriduri.corebank.service;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import com.woori.wooriduri.corebank.dto.CoreDepositCreateRequest;
import com.woori.wooriduri.corebank.dto.CoreDepositResponse;
import com.woori.wooriduri.corebank.repository.CoreDepositRepository;
import com.woori.wooriduri.corebank.repository.CoreDepositRepository.LockedAccount;

@Service
public class CoreDepositService {
    // DECIMAL(19,0)의 최대 크기다. Java long보다 크므로 금액은 BigDecimal로 계산한다.
    private static final BigDecimal MAX_MONEY = new BigDecimal("9999999999999999999");
    private final CoreDepositRepository repository;
    private final TransactionTemplate transaction;

    public CoreDepositService(CoreDepositRepository repository,
                              @Qualifier("bankDataSource") DataSource bankDataSource) {
        this.repository = repository;
        // 현재 프로젝트의 JPA 기본 트랜잭션 설정에 기대지 않고 은행 JDBC 연결을 명확히 선택한다.
        // 이 관리자는 Bean으로 등록하지 않으므로 다른 팀원의 기본 트랜잭션 설정을 바꾸지 않는다.
        this.transaction = new TransactionTemplate(new JdbcTransactionManager(bankDataSource));
        this.transaction.setTimeout(15);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-26
     * 기능: 입금 입력을 검사한 뒤 요청 키·입금·두 계좌 잔액·두 원장을 함께 커밋합니다.
     */
    public CoreDepositResponse receive(String actor, String key, CoreDepositCreateRequest request) {
        // actor는 로그인 모듈이 검증한 인증 주체다. 요청 본문이나 사용자 임의 헤더로 대신하면 안 된다.
        text(actor, 512, "인증 주체");
        text(key, 100, "Idempotency-Key");
        if (request == null) throw error(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "입금 본문이 필요합니다.");
        text(request.bankTransactionRef(), 100, "은행 거래번호");
        text(request.externalDepositId(), 100, "PG 배치 ID");
        text(request.pgId(), 64, "PG 코드");
        long account = id(request.accountId());
        long counter = id(request.counterAccountId());
        if (account == counter) throw error(HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_FAILED", "입금 계좌와 상대계정은 달라야 합니다.");
        if (!"KRW".equals(request.currency())) throw error(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "KRW 입금만 지원합니다.");
        BigDecimal amount = amount(request.amount());
        // 값별 길이까지 포함해 해시한다. 단순 문자열 연결의 경계 모호성으로 다른 본문이 같아지는 것을 막는다.
        // ID·금액은 정규화하므로 "01"과 "1"은 같은 업무 값이다. 공백을 임의로 제거하지는 않는다.
        String hash = hash(request.bankTransactionRef(), request.externalDepositId(), request.pgId(),
            Long.toString(account), Long.toString(counter), amount.toPlainString(), request.currency());
        try {
            // execute 안에서 발생한 예외는 커밋 전에 전체를 롤백한다. 중간 잔액만 남기지 않는다.
            return transaction.execute(status -> post(actorHash(actor), hash(key), hash, request, account, counter, amount));
        } catch (DuplicateKeyException exception) {
            // 다른 계좌로 같은 은행 거래번호가 동시에 들어온 경우에도 DB UNIQUE가 최종 방어선이다.
            // 현재 트랜잭션은 이미 롤백됐다. 같은 거래의 본문 충돌로 안내하고 중간 반영은 남기지 않는다.
            throw error(HttpStatus.CONFLICT, "CONFLICT", "이미 등록된 은행 거래 또는 요청과 충돌합니다.");
        }
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 요청 키와 계좌를 잠근 상태에서 실제 입금을 한 번만 반영합니다.
     */
    private CoreDepositResponse post(String actor, String key, String hash, CoreDepositCreateRequest request,
                                     long account, long counter, BigDecimal amount) {
        // DB DATETIME(3)에 맞춰 UTC 밀리초로 한 번만 시각을 정한다. 잔액·입금·원장이 같은 시각을 쓴다.
        LocalDateTime receivedAt = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MILLIS);
        var receipt = repository.lockRequest(actor, key, hash, receivedAt);
        sameHash(receipt.payloadHash(), hash); // 같은 키에 다른 업무 내용이면 기존 결과를 바꾸지 않고 409.
        if (receipt.depositId() != null) {
            // 완료된 요청은 계좌를 다시 변경하지 않는다. 계좌가 이후 동결돼도 과거 처리 결과를 반환한다.
            var existing = repository.findByReference(request.bankTransactionRef()).orElseThrow();
            sameHash(existing.payloadHash(), hash);
            return existing;
        }

        // 두 계좌를 항상 작은 ID → 큰 ID 순서로 잠근다. 순서 뒤집힘에 의한 교착 가능성을 줄인다.
        // 후속 지급·반환 코드도 같은 계좌 잠금 순서를 따라야 한다.
        LockedAccount first = lock(Math.min(account, counter));
        LockedAccount second = lock(Math.max(account, counter));
        LockedAccount fund = first.id() == account ? first : second;
        LockedAccount clearing = first.id() == counter ? first : second;

        var existing = repository.findByReference(request.bankTransactionRef());
        if (existing.isPresent()) {
            // 요청 키가 달라도 실제 은행 거래번호가 같으면 이미 받은 입금이다.
            sameHash(existing.get().payloadHash(), hash);
            repository.completeRequest(actor, key, Long.parseLong(existing.get().depositId()));
            return existing.get();
        }
        if (!"FUND".equals(fund.ownerType()) || !"EXTERNAL_CLEARING".equals(clearing.ownerType())) {
            throw error(HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_FAILED", "입금 계좌는 FUND, 상대계정은 EXTERNAL_CLEARING이어야 합니다.");
        }
        if (!"ACTIVE".equals(fund.status()) || !"ACTIVE".equals(clearing.status())) {
            throw error(HttpStatus.CONFLICT, "CONFLICT", "사용 가능한 계좌 상태가 아닙니다.");
        }
        BigDecimal fundAfter = fund.balance().add(amount);
        BigDecimal clearingAfter = clearing.balance().subtract(amount);
        if (fundAfter.abs().compareTo(MAX_MONEY) > 0 || clearingAfter.abs().compareTo(MAX_MONEY) > 0) {
            throw error(HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_FAILED", "반영 후 잔액이 DB 금액 범위를 초과합니다.");
        }

        // 외부자금 상대계정 감소 + 재원 계좌 증가로 프로젝트의 자금 이동을 기록한다.
        // 상대계정은 실제 PG 예금계좌 잔액이 아니며, 설계상 음수 잔액을 허용하는 모의 회계 계정이다.
        // 두 계좌 잠금을 얻은 뒤 반영 시각을 정해 잔액과 원장에 같은 시각을 남긴다.
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MILLIS);
        long deposit = repository.insertDeposit(request.bankTransactionRef(), request.externalDepositId(),
            request.pgId(), account, counter, amount, hash, now);
        repository.updateBalance(account, fundAfter, now);
        repository.updateBalance(counter, clearingAfter, now);
        repository.insertLedger(deposit, counter, "DEBIT", amount, clearingAfter, now);
        repository.insertLedger(deposit, account, "CREDIT", amount, fundAfter, now);
        repository.completeRequest(actor, key, deposit);
        // 명세는 아직 연결하지 않는다. PENDING 재원은 후속 대사에서 MATCHED가 되기 전 지급하면 안 된다.
        // 개별 결제의 재원 배분은 별도 대사 기능이며 여기서 일괄 지급 가능 처리하지 않는다.
        return repository.findByReference(request.bankTransactionRef()).orElseThrow();
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-26
     * 기능: 존재하는 계좌를 잠그고 없으면 404 오류로 중단합니다.
     */
    private LockedAccount lock(long id) {
        return repository.lockAccount(id).orElseThrow(() -> error(HttpStatus.NOT_FOUND, "NOT_FOUND", "계좌가 존재하지 않습니다."));
    }

    // 같은 거래의 계좌·금액·PG·배치 등 업무 내용이 바뀌면 409로 차단한다.
    /**
     * 담당자: 최종관
     * 날짜: 2026-11-26
     * 기능: 요청 키 또는 실제 거래번호의 기존 업무 내용과 새 본문이 같은지 검증합니다.
     */
    private void sameHash(String stored, String incoming) {
        if (!stored.equals(incoming)) throw error(HttpStatus.CONFLICT, "CONFLICT", "같은 요청 키 또는 은행 거래번호에 다른 입금 내용이 전달됐습니다.");
    }

    // 입력 길이는 API 및 DB 컬럼 한도 안에서 검사한다. 빈 값은 DB에 전달하기 전에 거절한다.
    /**
     * 담당자: 최종관
     * 날짜: 2026-11-26
     * 기능: 필수 문자열과 DB 컬럼 길이를 검사합니다.
     */
    private void text(String value, int maximum, String label) {
        if (value == null || value.isBlank() || value.length() > maximum) {
            throw error(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", label + "의 필수값 또는 길이를 확인해주세요.");
        }
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-26
     * 기능: 숫자 문자열 계좌 ID를 signed BIGINT 범위의 long으로 변환합니다.
     */
    private long id(String value) {
        if (value == null || !value.matches("[0-9]+")) throw error(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "계좌 ID는 숫자 문자열이어야 합니다.");
        try { return Long.parseLong(value); }
        catch (NumberFormatException exception) { throw error(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "계좌 ID가 BIGINT 범위를 초과합니다."); }
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-26
     * 기능: 양수 원화 정수 문자열을 정밀도 손실 없는 금액으로 변환합니다.
     */
    private BigDecimal amount(String value) {
        // DECIMAL(19,0)과 계약에 맞는 양의 정수만 허용한다. 음수·소수·지수 표기·0은 입금액이 아니다.
        if (value == null || !value.matches("[0-9]{1,19}")) throw error(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "입금액은 19자리 이하 원화 정수 문자열이어야 합니다.");
        BigDecimal result = new BigDecimal(value);
        if (result.signum() <= 0) throw error(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "입금액은 0보다 커야 합니다.");
        return result;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-26
     * 기능: 필드별 UTF-8 길이와 값을 SHA-256으로 해시하여 업무 내용을 식별합니다.
     */
    static String hash(String... fields) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (String field : fields) {
                byte[] bytes = field.getBytes(StandardCharsets.UTF_8);
                digest.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.length).array());
                digest.update(bytes);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException exception) { throw new IllegalStateException("SHA-256을 사용할 수 없습니다."); }
    }

    private CoreDepositException error(HttpStatus status, String code, String message) {
        return new CoreDepositException(status, code, message);
    }
    /**
     * 담당자: 최종관
     * 날짜: 2026-11-29
     * 기능: 입금 요청 기록에 저장하는 인증 주체의 식별값을 계산합니다.
     */
    static String actorHash(String actor) {
        return hash(actor); // 입금과 조회가 같은 방식으로 인증 주체를 식별한다.
    }
}
