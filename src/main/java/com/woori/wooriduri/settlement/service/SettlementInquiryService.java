/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 입점자 문의·이의제기와 플랫폼 운영자 문의·보완 요청을 검사해 접수하고, 요청자별 내 문의 목록과 은행 정산 담당의 전체 문의함·상태 변경·답변을 처리합니다.
 */
package com.woori.wooriduri.settlement.service;

import com.woori.wooriduri.settlement.dto.SettlementInquiryAnswerRequest;
import com.woori.wooriduri.settlement.dto.SettlementInquiryCreateRequest;
import com.woori.wooriduri.settlement.dto.SettlementInquiryListResponse;
import com.woori.wooriduri.settlement.repository.SettlementInquiryRepository;
import com.woori.wooriduri.settlement.repository.SettlementInquiryRepository.Filter;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class SettlementInquiryService {
    static final Set<String> MERCHANT_TYPES = Set.of("AMOUNT", "DELAY", "DISPUTE", "ACCOUNT", "OTHER");
    static final Set<String> PLATFORM_TYPES = Set.of("AMOUNT", "DELAY", "DISPUTE", "ACCOUNT", "SUPPLEMENT", "OTHER");
    static final int MAX_TEXT = 2000;
    private static final int MAX_PAGE_SIZE = 50;
    /** 은행 문의함 필터: OPEN은 아직 끝나지 않은 문의(접수·확인 중). */
    private static final Map<String, List<String>> BANK_FILTERS = Map.of(
        "OPEN", List.of("RECEIVED", "IN_REVIEW"),
        "ALL", List.of(),
        "RECEIVED", List.of("RECEIVED"),
        "IN_REVIEW", List.of("IN_REVIEW"),
        "ANSWERED", List.of("ANSWERED"),
        "CLOSED", List.of("CLOSED"));
    private static final Set<String> BANK_ACTIONS = Set.of("IN_REVIEW", "ANSWERED", "CLOSED");

    private final SettlementInquiryRepository repository;

    public SettlementInquiryService(SettlementInquiryRepository repository) {
        this.repository = repository;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-06
     * 기능: 세션의 입점사로만 문의를 접수합니다. 모르는 유형, 빈 내용·2000자 초과, 남의 정산 건은 400으로 막습니다.
     */
    public long createForMerchant(Long merchantId, long userId, SettlementInquiryCreateRequest request) {
        if (merchantId == null) throw forbidden();
        long platformId = repository.platformOf(merchantId).orElseThrow(this::forbidden);
        String content = validate(request, MERCHANT_TYPES);
        if (request.itemId() != null) {
            var owner = repository.ownerOf(request.itemId());
            if (owner.isEmpty() || owner.get().merchantId() != merchantId) throw bad("내 정산 건만 선택할 수 있습니다.");
        }
        return repository.insert("MERCHANT", platformId, merchantId, request.itemId(), request.type(), content, userId);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-06
     * 기능: 세션의 플랫폼으로만 문의·보완 요청을 접수합니다. 소속 입점사의 정산 건을 고르면 그 입점사도 함께 기록하고, 다른 플랫폼 건은 400으로 막습니다.
     */
    public long createForPlatform(Long platformId, long userId, SettlementInquiryCreateRequest request) {
        if (platformId == null || !repository.platformExists(platformId)) throw forbidden();
        String content = validate(request, PLATFORM_TYPES);
        Long merchantId = null;
        if (request.itemId() != null) {
            var owner = repository.ownerOf(request.itemId());
            if (owner.isEmpty() || owner.get().platformId() != platformId) throw bad("소속 입점사의 정산 건만 선택할 수 있습니다.");
            merchantId = owner.get().merchantId();
        }
        return repository.insert("PLATFORM", platformId, merchantId, request.itemId(), request.type(), content, userId);
    }

    public SettlementInquiryListResponse listForMerchant(Long merchantId, int page, int size) {
        if (merchantId == null) throw forbidden();
        return list(new Filter("MERCHANT", null, merchantId, List.of()), page, size, false);
    }

    public SettlementInquiryListResponse listForPlatform(Long platformId, int page, int size) {
        if (platformId == null) throw forbidden();
        return list(new Filter("PLATFORM", platformId, null, List.of()), page, size, false);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-06
     * 기능: 은행 문의함 목록을 상태 필터(OPEN·ALL·개별 상태)와 요청자(MERCHANT·PLATFORM·전체)로 거르고 상태별 건수를 함께 돌려줍니다.
     */
    public SettlementInquiryListResponse listForBank(String status, String requester, int page, int size) {
        var statuses = BANK_FILTERS.get(status);
        if (statuses == null) throw bad("status를 확인해 주세요.");
        if (requester != null && !Set.of("MERCHANT", "PLATFORM").contains(requester)) throw bad("requester를 확인해 주세요.");
        return list(new Filter(requester, null, null, statuses), page, size, true);
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-06
     * 기능: 은행 정산 담당이 문의를 확인 중·답변 완료·종료로 바꿉니다. 답변 완료에는 1~2000자 답변이 필요하고, 종료된 문의는 다시 바꿀 수 없습니다.
     */
    public void answer(long inquiryId, SettlementInquiryAnswerRequest request) {
        if (request == null || !BANK_ACTIONS.contains(request.status())) throw bad("처리 상태를 확인해 주세요.");
        String current = repository.statusOf(inquiryId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "문의를 찾을 수 없습니다."));
        if ("CLOSED".equals(current)) throw new ResponseStatusException(HttpStatus.CONFLICT, "종료된 문의입니다.");
        String answer = request.answer() == null ? null : request.answer().strip();
        if (answer != null && answer.isEmpty()) answer = null;
        if ("ANSWERED".equals(request.status()) && answer == null) throw bad("답변 내용을 입력해 주세요.");
        if (answer != null && answer.length() > MAX_TEXT) throw bad("답변은 2000자 이하로 입력해 주세요.");
        repository.updateStatus(inquiryId, request.status(), answer);
    }

    private SettlementInquiryListResponse list(Filter filter, int page, int size, boolean withCounts) {
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) throw bad("page는 0 이상, size는 1~50이어야 합니다.");
        return new SettlementInquiryListResponse(repository.findPage(filter, page, size), repository.count(filter),
            withCounts ? repository.countByStatus(filter) : List.of());
    }

    private String validate(SettlementInquiryCreateRequest request, Set<String> types) {
        if (request == null || request.type() == null || !types.contains(request.type())) throw bad("문의 유형을 확인해 주세요.");
        String content = request.content() == null ? "" : request.content().strip();
        if (content.isEmpty() || content.length() > MAX_TEXT) throw bad("문의 내용은 1~2000자로 입력해 주세요.");
        return content;
    }

    private ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private ResponseStatusException forbidden() {
        return new ResponseStatusException(HttpStatus.FORBIDDEN);
    }
}
