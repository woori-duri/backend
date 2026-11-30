/**
 * 담당자: 최종관
 * 날짜: 2026-11-30
 * 기능: 계정계 지급·반환 목록에서 같은 필터와 페이지 입력 규칙을 사용합니다.
 */
package com.woori.wooriduri.corebank.service;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.Set;
import org.springframework.http.HttpStatus;

// 검증된 값만 DB 조회 코드에 전달한다.
record CoreMovementListQuery(int page, int size, String status, LocalDateTime from,
                             LocalDateTime to, Long depositId, String pgId) {
    private static final Set<String> TRANSFER_STATUSES = Set.of("PENDING", "SUCCEEDED", "FAILED");

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 목록 입력을 검사하고 DB가 사용할 시간과 번호로 변환합니다.
     */
    static CoreMovementListQuery parse(String page, String size, String status,
                                       String from, String to, String depositId, String pgId) {
        int pageNumber = parsePageValue(page, 0, 0, Integer.MAX_VALUE, "page");
        int pageSize = parsePageValue(size, 20, 1, 100, "size");
        if (status != null && !TRANSFER_STATUSES.contains(status)) {
            throw invalidList("상태는 PENDING, SUCCEEDED, FAILED 중 하나여야 합니다.");
        }
        if (pgId != null && (pgId.isBlank() || pgId.length() > 64)) {
            throw invalidList("PG ID는 1~64자여야 합니다.");
        }
        LocalDateTime start = parseUtcBoundary(from);
        LocalDateTime end = parseUtcBoundary(to);
        if (start != null && end != null && !start.isBefore(end)) {
            throw invalidList("시작 시각은 종료 시각보다 빨라야 합니다.");
        }
        Long linkedDeposit = depositId == null ? null
            : parsePositiveId(depositId, "입금 ID");
        return new CoreMovementListQuery(pageNumber, pageSize, status, ceilMillis(start), ceilMillis(end), linkedDeposit, pgId);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 값이 없으면 페이지 기본값을 넣고 값이 있으면 정수 범위를 확인합니다.
     */
    private static int parsePageValue(String raw, int defaultValue, int min, int max, String name) {
        if (raw == null) {
            return defaultValue;
        }
        try {
            int value = Integer.parseInt(raw);
            if (raw.matches("[0-9]+") && value >= min && value <= max) {
                return value;
            }
        } catch (NumberFormatException ignored) {
            // 글자·소수·정수 범위 초과는 모두 아래에서 400으로 안내한다.
        }
        throw invalidList(name + " 값은 " + min + "~" + max + " 사이의 정수여야 합니다.");
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 시간대가 UTC인 ISO 시각을 은행 DB에서 사용하는 UTC 값으로 읽습니다.
     */
    private static LocalDateTime parseUtcBoundary(String raw) {
        if (raw == null) {
            return null;
        }
        try {
            OffsetDateTime value = OffsetDateTime.parse(raw);
            if (ZoneOffset.UTC.equals(value.getOffset()) && value.getYear() >= 1000 && value.getYear() <= 9999) {
                return value.toLocalDateTime();
            }
        } catch (DateTimeParseException ignored) {
            // 파싱이 안 되거나 UTC가 아니면 같은 오류 문구를 사용한다.
        }
        throw invalidList("기간은 UTC ISO 시각으로 입력해주세요. 예: 2026-11-30T00:00:00Z");
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 밀리초보다 작은 범위 경계에서도 시작 포함·종료 제외 규칙을 유지합니다.
     */
    private static LocalDateTime ceilMillis(LocalDateTime value) {
        if (value == null || value.getNano() % 1_000_000 == 0) {
            return value;
        }
        // 저장 시각은 밀리초 단위다. 예를 들어 0.1234초 이상을 찾으려면 0.124초부터 본다.
        LocalDateTime rounded = value.truncatedTo(ChronoUnit.MILLIS).plusNanos(1_000_000);
        if (rounded.getYear() > 9999) {
            throw invalidList("기간이 DB의 날짜 범위를 초과합니다.");
        }
        return rounded;
    }

    private static CoreDepositException invalidList(String message) {
        return new CoreDepositException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", message);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-11-30
     * 기능: 지급 지시와 입금 ID를 같은 BIGINT 규칙으로 읽습니다.
     */
    static long parsePositiveId(String id, String label) {
        if (id != null && id.matches("[0-9]+")) {
            try {
                long result = Long.parseLong(id);
                if (result > 0) {
                    return result;
                }
            } catch (NumberFormatException ignored) {
                // 숫자로만 쓰였어도 BIGINT 범위를 넘으면 아래와 같은 400을 반환한다.
            }
        }
        throw new CoreDepositException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", label + "는 BIGINT 범위의 양의 정수 문자열이어야 합니다.");
    }

}
