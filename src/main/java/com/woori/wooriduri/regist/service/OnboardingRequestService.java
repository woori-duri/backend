/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 예비 플랫폼의 도입 신청을 검사해 저장하고(체험 요약은 정해진 숫자만), 은행 등록 담당이 신청 목록을 보고 연락함·종료로 처리하게 합니다.
 */
package com.woori.wooriduri.regist.service;

import com.woori.wooriduri.regist.dto.OnboardingRequestCreateRequest;
import com.woori.wooriduri.regist.dto.OnboardingRequestListResponse;
import com.woori.wooriduri.regist.dto.OnboardingStatusRequest;
import com.woori.wooriduri.regist.repository.OnboardingRequestRepository;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

@Service
public class OnboardingRequestService {
    private static final Pattern EMAIL = Pattern.compile("^[^\\s@]{1,64}@[^\\s@]+\\.[^\\s@]{2,}$");
    private static final Pattern PHONE = Pattern.compile("^[0-9+\\-() ]{7,30}$");
    private static final Map<String, List<String>> FILTERS = Map.of(
        "OPEN", List.of("RECEIVED"), "CONTACTED", List.of("CONTACTED"), "CLOSED", List.of("CLOSED"), "ALL", List.of());
    private static final Set<String> ACTIONS = Set.of("CONTACTED", "CLOSED");
    private static final Set<String> SOURCES = Set.of("SAMPLE", "UPLOAD");

    private final OnboardingRequestRepository repository;
    private final ObjectMapper json = new ObjectMapper();

    public OnboardingRequestService(OnboardingRequestRepository repository) {
        this.repository = repository;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-06
     * 기능: 회사명·담당자·이메일 필수, 연락처·월 예상 주문 수·문의 내용 형식을 검사하고 승인 규칙만 받아 도입 신청을 저장합니다.
     */
    public long create(OnboardingRequestCreateRequest request) {
        if (request == null) throw bad("신청 내용을 입력해 주세요.");
        String company = text(request.companyName(), 100, "회사명", true);
        String contact = text(request.contactName(), 50, "담당자 이름", true);
        String email = text(request.contactEmail(), 254, "이메일", true);
        if (!EMAIL.matcher(email).matches()) throw bad("이메일 형식을 확인해 주세요.");
        String phone = text(request.contactPhone(), 30, "연락처", false);
        if (phone != null && !PHONE.matcher(phone).matches()) throw bad("연락처 형식을 확인해 주세요.");
        String message = text(request.message(), 1000, "문의 내용", false);
        Integer monthly = request.monthlyOrderCount();
        if (monthly != null && (monthly < 0 || monthly > 10_000_000)) throw bad("월 예상 주문 수를 확인해 주세요.");
        if (request.templateId() == null) throw bad("정산 규칙을 골라 주세요.");
        long industryId = repository.industryOfApprovedTemplate(request.templateId())
            .orElseThrow(() -> bad("은행이 승인한 항공·의약품 규칙만 고를 수 있습니다."));
        return repository.insert(new OnboardingRequestRepository.NewRequest(company, contact, email, phone, industryId,
            request.templateId(), monthly, message, summary(request.trial())));
    }

    public OnboardingRequestListResponse list(String status, int page, int size) {
        var statuses = FILTERS.get(status);
        if (statuses == null) throw bad("status를 확인해 주세요.");
        if (page < 0 || size < 1 || size > 50) throw bad("page는 0 이상, size는 1~50이어야 합니다.");
        return new OnboardingRequestListResponse(repository.findPage(statuses, page, size), repository.count(statuses),
            repository.countByStatus());
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-06
     * 기능: 도입 신청을 연락함·종료로 바꾸고 처리한 은행 담당자를 남깁니다. 종료된 신청은 다시 바꿀 수 없습니다.
     */
    public void updateStatus(long requestId, OnboardingStatusRequest request, long userId) {
        if (request == null || !ACTIONS.contains(request.status())) throw bad("처리 상태를 확인해 주세요.");
        String current = repository.statusOf(requestId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "신청을 찾을 수 없습니다."));
        if ("CLOSED".equals(current)) throw new ResponseStatusException(HttpStatus.CONFLICT, "종료된 신청입니다.");
        repository.updateStatus(requestId, request.status(), userId);
    }

    private String summary(OnboardingRequestCreateRequest.TrialSnapshot trial) {
        var map = new LinkedHashMap<String, Object>();
        if (trial != null) {
            map.put("source", SOURCES.contains(trial.source()) ? trial.source() : null);
            map.put("weeks", within(trial.weeks() == null ? null : trial.weeks().longValue(), 0, 52));
            map.put("orderCount", within(trial.orderCount(), 0, 1_000_000));
            map.put("orderAmount", within(trial.orderAmount(), 0, 1_000_000_000_000L));
            map.put("sellerAmount", within(trial.sellerAmount(), 0, 1_000_000_000_000L));
            map.put("platformFee", within(trial.platformFee(), 0, 1_000_000_000_000L));
        }
        return json.writeValueAsString(map);
    }

    private static Long within(Long value, long min, long max) {
        return value == null || value < min || value > max ? null : value;
    }

    private static String text(String value, int max, String label, boolean required) {
        String v = value == null ? "" : value.strip();
        if (v.isEmpty()) {
            if (required) throw bad(label + "을(를) 입력해 주세요.");
            return null;
        }
        if (v.length() > max) throw bad(label + "은(는) " + max + "자 이하로 입력해 주세요.");
        return v;
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
