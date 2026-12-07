/**
 * 담당자: 최종관
 * 날짜: 2026-12-07
 * 기능: API별 접근 규칙표를 보관하고, 요청자가 그 API를 쓸 수 있는지(허용·로그인 필요·권한 없음) 판정합니다. 권한별 대시보드(정산·템플릿·플랫폼·입점사), 플랫폼 운영자 화면, 입점자 정산 예정·내역·명세서·지급 계좌, 입점자·플랫폼 문의와 은행 문의함, 로그인 없는 도입 전 체험과 도입 신청 처리 규칙, 승인 담당의 플랫폼 입점사·계약 조회, 정산 담당의 실시간 처리 로그 조회를 포함합니다.
 */
package com.woori.wooriduri.login.security;

import static com.woori.wooriduri.login.security.AccessRule.Access.AUTHENTICATED;
import static com.woori.wooriduri.login.security.AccessRule.Access.PUBLIC;
import static com.woori.wooriduri.login.security.AccessRule.Access.ROLES;

import java.util.List;
import java.util.Optional;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;

@Component
public class AccessPolicy {
    public enum Decision { ALLOW, UNAUTHENTICATED, FORBIDDEN }

    // 사람 계정 역할
    static final String REGISTRAR = "BANK_REGISTRAR";
    static final String APPROVER = "BANK_APPROVER";
    static final String OPERATOR = "BANK_OPERATOR";
    static final String PLATFORM = "PLATFORM";
    static final String MERCHANT = "MERCHANT";
    // 사람 계정에 주지 않는 내부 시스템 역할. 계정계 컨트롤러의 기존 검사와 같은 이름입니다.
    static final String SETTLEMENT_INTERNAL = "SETTLEMENT_INTERNAL";
    static final String BANK_ADAPTER = "SIMULATED_BANK_ADAPTER";

    private static final String TEMPLATE = "/api/v1/industry-templates";
    private static final String REGIST = "/api/v1/platform-registration";

    // 위에서부터 처음 맞는 규칙 하나만 적용합니다. 구체적인 경로를 먼저 적습니다.
    // 표에 없는 API는 모두 막습니다(새 API를 만들고 규칙을 빠뜨려도 열리지 않게).
    private final List<AccessRule> rules = List.of(
            // 로그인
            AccessRule.of("POST", "/api/auth/login", PUBLIC),
            AccessRule.of("POST", "/api/auth/logout", PUBLIC),
            AccessRule.of("GET", "/api/auth/me", AUTHENTICATED),

            // 도입 전 체험: 아직 계정이 없는 예비 플랫폼용이라 로그인 없이 엽니다(DB에는 도입 신청만 저장, 요청 횟수 제한).
            AccessRule.of("GET", "/api/public/trial/rules", PUBLIC),
            AccessRule.of("POST", "/api/public/trial/simulate", PUBLIC),
            AccessRule.of("POST", "/api/public/trial/onboarding-requests", PUBLIC),
            // 도입 신청 처리는 은행 등록 담당만.
            AccessRule.of("GET", "/api/v1/platform-onboarding/requests", ROLES, REGISTRAR),
            AccessRule.of("PUT", "/api/v1/platform-onboarding/requests/{id}", ROLES, REGISTRAR),

            // 업종 템플릿: 등록 담당자가 작성하고 승인 담당자가 결정합니다.
            // 정산 담당자는 지급액 근거(수수료율·지급일 규칙)를 확인하도록 보기만 허용합니다.
            AccessRule.of("GET", TEMPLATE, ROLES, REGISTRAR, APPROVER, OPERATOR),
            AccessRule.of("GET", TEMPLATE + "/{id}/approved", ROLES, REGISTRAR, APPROVER, OPERATOR),
            AccessRule.of("POST", TEMPLATE + "/generate", ROLES, REGISTRAR),
            AccessRule.of("POST", TEMPLATE + "/request-review", ROLES, REGISTRAR),
            AccessRule.of("POST", TEMPLATE + "/{id}/request-review", ROLES, REGISTRAR),
            AccessRule.of("POST", TEMPLATE + "/{id}/resubmit", ROLES, REGISTRAR),
            AccessRule.of("PUT", TEMPLATE + "/{id}/draft", ROLES, REGISTRAR),
            AccessRule.of("PUT", TEMPLATE + "/{id}/recipients", ROLES, REGISTRAR),
            AccessRule.of("POST", TEMPLATE + "/{id}/approve", ROLES, APPROVER),
            AccessRule.of("POST", TEMPLATE + "/{id}/reject", ROLES, APPROVER),
            AccessRule.of("PUT", TEMPLATE + "/{id}", ROLES, APPROVER),
            AccessRule.of("DELETE", TEMPLATE + "/{id}", ROLES, APPROVER),

            // 플랫폼 등록·계약: 등록 담당자가 신청·작성하고 승인 담당자가 결정합니다.
            AccessRule.of("GET", REGIST + "/platforms", ROLES, REGISTRAR),
            // 최종관 2026-12-06: 승인 담당도 플랫폼 템플릿 심사 때 입점사·계약을 읽을 수 있게 조회를 허용한다.
            AccessRule.of("GET", REGIST + "/platforms/{id}/merchants", ROLES, REGISTRAR, APPROVER),
            AccessRule.of("GET", REGIST + "/bank-platforms/**", ROLES, REGISTRAR, APPROVER, OPERATOR),
            AccessRule.of("GET", REGIST + "/templates", ROLES, REGISTRAR, APPROVER, OPERATOR),
            AccessRule.of("POST", REGIST + "/templates/request-review", ROLES, REGISTRAR),
            AccessRule.of("PUT", REGIST + "/templates/{id}/decision", ROLES, APPROVER),
            AccessRule.of("PUT", REGIST + "/templates/{id}", ROLES, APPROVER),
            AccessRule.of("DELETE", REGIST + "/templates/{id}", ROLES, APPROVER),
            AccessRule.of("PUT", REGIST + "/contracts/{id}", ROLES, REGISTRAR),
            AccessRule.of("POST", REGIST + "/contracts/{id}/review", ROLES, REGISTRAR, APPROVER),

            // 정산 문의: 입점자·플랫폼은 자기 소속으로만 접수·조회(서버가 세션으로 거름), 은행 정산 담당은 문의함 조회·답변.
            AccessRule.of("POST", "/api/settlements/inquiries/merchant", ROLES, MERCHANT),
            AccessRule.of("GET", "/api/settlements/inquiries/merchant", ROLES, MERCHANT),
            AccessRule.of("POST", "/api/settlements/inquiries/platform", ROLES, PLATFORM),
            AccessRule.of("GET", "/api/settlements/inquiries/platform", ROLES, PLATFORM),
            AccessRule.of("GET", "/api/settlements/inquiries/bank", ROLES, OPERATOR),
            AccessRule.of("PUT", "/api/settlements/inquiries/bank/{id}", ROLES, OPERATOR),
            // 정산 운영: 날짜별 마감→수집→정산→지급과 회차 조회
            AccessRule.of("GET", "/api/settlements/operations/**", ROLES, OPERATOR),
            AccessRule.of("POST", "/api/demo/*", ROLES, OPERATOR),
            AccessRule.of("GET", "/api/demo/*", ROLES, OPERATOR),

            // 권한별 대시보드: 정산 담당은 정산 현황, 플랫폼·입점사는 로그인한 소속 것만(서버가 세션으로 거름).
            AccessRule.of("GET", "/api/analytics/dashboard/settlement", ROLES, OPERATOR),
            AccessRule.of("GET", "/api/analytics/dashboard/templates", ROLES, REGISTRAR, APPROVER),
            AccessRule.of("GET", "/api/analytics/dashboard/platform", ROLES, PLATFORM),
            AccessRule.of("GET", "/api/analytics/dashboard/merchant", ROLES, MERCHANT),
            // 플랫폼 운영자 화면(입점사 관리·정산 명세): 로그인한 플랫폼 것만(서버가 세션으로 거름).
            AccessRule.of("GET", "/api/analytics/platform/**", ROLES, PLATFORM),
            // 입점자 화면(정산 예정·내역·명세서·지급 계좌): 로그인한 입점사 것만(서버가 세션으로 거름).
            AccessRule.of("GET", "/api/analytics/merchant/**", ROLES, MERCHANT),

            // 담당자: 최종관 / 날짜: 2026-12-07 / 정산 운영 실시간 처리 로그(처리 건수·금액)는 정산 담당자만 봅니다.
            AccessRule.of("GET", "/api/analytics/operations/activity", ROLES, OPERATOR),

            // 리포트: 은행 담당자 3명 모두 조회합니다. analytics 기능의 API가 아직 없어 주소를 미리 잡아 둡니다.
            AccessRule.of("GET", "/api/analytics/**", ROLES, REGISTRAR, APPROVER, OPERATOR),
            AccessRule.of("GET", "/api/reports/**", ROLES, REGISTRAR, APPROVER, OPERATOR),
            // 담당자: 최윤하 | 날짜: 2026-12-07 | 기능: 은행 리포트 역할에 금융 AI 질문 API를 허용합니다.
            AccessRule.of("POST", "/api/reports/analytics/chat", ROLES, REGISTRAR, APPROVER, OPERATOR),

            // 계정계: 사람은 조회만, 돈을 움직이는 요청은 내부 시스템만
            AccessRule.of("GET", "/api/core/transfers/by-instruction", ROLES, SETTLEMENT_INTERNAL),
            AccessRule.of("GET", "/api/core/refunds/by-instruction", ROLES, SETTLEMENT_INTERNAL),
            AccessRule.of("GET", "/api/core/**", ROLES, OPERATOR),
            AccessRule.of("POST", "/api/core/deposits", ROLES, BANK_ADAPTER),
            AccessRule.of("POST", "/api/core/transfers/**", ROLES, SETTLEMENT_INTERNAL),
            AccessRule.of("POST", "/api/core/refunds/**", ROLES, SETTLEMENT_INTERNAL));

    public List<AccessRule> rules() {
        return rules;
    }

    public Optional<AccessRule> find(String method, String path) {
        return rules.stream().filter(r -> r.matches(method, path)).findFirst();
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-05
     * 기능: 규칙표에서 처음 맞는 규칙으로 판정합니다. 규칙이 없으면 막고, 로그인 전이면 401·역할이 없으면 403으로 나눕니다.
     */
    public Decision decide(HttpServletRequest request, String path) {
        Optional<AccessRule> rule = find(request.getMethod(), path);
        if (rule.isPresent() && rule.get().access() == PUBLIC) {
            return Decision.ALLOW;
        }
        if (request.getUserPrincipal() == null) {
            return Decision.UNAUTHENTICATED;
        }
        if (rule.isEmpty()) {
            return Decision.FORBIDDEN;
        }
        if (rule.get().access() == AUTHENTICATED) {
            return Decision.ALLOW;
        }
        return rule.get().roles().stream().anyMatch(request::isUserInRole) ? Decision.ALLOW : Decision.FORBIDDEN;
    }
}
