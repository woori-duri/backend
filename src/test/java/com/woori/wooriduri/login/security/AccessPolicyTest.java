/**
 * 담당자: 최종관
 * 날짜: 2026-12-07
 * 기능: 역할별로 대표 API(권한별 대시보드, 정산 운영 실시간 처리 로그, 플랫폼 운영자 화면, 입점자 정산 예정·내역·명세서·지급 계좌, 입점자·플랫폼 문의와 은행 문의함, 도입 전 체험·도입 신청 포함)의 허용·로그인 필요(401)·권한 없음(403) 판정이 규칙표대로 나오는지 검증합니다.
 */
package com.woori.wooriduri.login.security;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockHttpServletRequest;

class AccessPolicyTest {
    private final AccessPolicy policy = new AccessPolicy();

    private AccessPolicy.Decision decide(String role, String method, String path) {
        var request = new MockHttpServletRequest(method, path);
        if (!"NONE".equals(role)) {
            // 실제 요청에서는 로그인 쿠키 필터가 붙이는 요청자 정보와 같은 역할을 넣습니다.
            if (role.equals("SETTLEMENT_INTERNAL") || role.equals("SIMULATED_BANK_ADAPTER")) {
                request.setUserPrincipal(() -> "internal");
                request.addUserRole(role);
            } else {
                var login = LoginRole.from(role);
                request.setUserPrincipal(new LoginPrincipal(1, "u", login, null, null));
                login.grantedRoles().forEach(request::addUserRole);
            }
        }
        return policy.decide(request, path);
    }

    @ParameterizedTest(name = "{0} {1} {2} → {3}")
    @CsvSource({
            // 로그인 API
            "NONE,            POST,   /api/auth/login,                                   ALLOW",
            "NONE,            POST,   /api/auth/logout,                                  ALLOW",
            "NONE,            GET,    /api/auth/me,                                      UNAUTHENTICATED",
            "MERCHANT,        GET,    /api/auth/me,                                      ALLOW",
            // 로그인 안 하면 모두 401
            "NONE,            GET,    /api/v1/industry-templates,                        UNAUTHENTICATED",
            "NONE,            POST,   /api/demo/payout,                                  UNAUTHENTICATED",
            "NONE,            GET,    /api/not-in-table,                                 UNAUTHENTICATED",
            // 업종 템플릿: 등록이 작성, 승인이 결정
            "BANK_REGISTRAR,  POST,   /api/v1/industry-templates/generate,               ALLOW",
            "BANK_APPROVER,   POST,   /api/v1/industry-templates/generate,               FORBIDDEN",
            "BANK_REGISTRAR,  POST,   /api/v1/industry-templates/7/approve,              FORBIDDEN",
            "BANK_APPROVER,   POST,   /api/v1/industry-templates/7/approve,              ALLOW",
            "BANK_APPROVER,   PUT,    /api/v1/industry-templates/7,                      ALLOW",
            "BANK_REGISTRAR,  PUT,    /api/v1/industry-templates/7,                      FORBIDDEN",
            "BANK_REGISTRAR,  PUT,    /api/v1/industry-templates/7/draft,                ALLOW",
            "BANK_APPROVER,   GET,    /api/v1/industry-templates,                        ALLOW",
            "BANK_OPERATOR,   GET,    /api/v1/industry-templates,                        ALLOW",
            "BANK_OPERATOR,   GET,    /api/v1/industry-templates/7/approved,             ALLOW",
            "BANK_OPERATOR,   GET,    /api/v1/platform-registration/templates,           ALLOW",
            "BANK_OPERATOR,   POST,   /api/v1/industry-templates/7/approve,              FORBIDDEN",
            "BANK_OPERATOR,   PUT,    /api/v1/industry-templates/7/draft,                FORBIDDEN",
            "BANK_OPERATOR,   PUT,    /api/v1/platform-registration/templates/3/decision, FORBIDDEN",
            // 플랫폼 등록
            "BANK_REGISTRAR,  POST,   /api/v1/platform-registration/templates/request-review, ALLOW",
            "BANK_APPROVER,   PUT,    /api/v1/platform-registration/templates/3/decision,     ALLOW",
            "BANK_REGISTRAR,  PUT,    /api/v1/platform-registration/templates/3/decision,     FORBIDDEN",
            "BANK_APPROVER,   GET,    /api/v1/platform-registration/platforms/1015/merchants, ALLOW",
            "BANK_OPERATOR,   GET,    /api/v1/platform-registration/platforms/1015/merchants, FORBIDDEN",
            "BANK_OPERATOR,   GET,    /api/v1/platform-registration/bank-platforms/merchants/all, ALLOW",
            "BANK_REGISTRAR,  POST,   /api/v1/platform-registration/contracts/5/review,  ALLOW",
            // 정산 운영은 정산 담당만
            "BANK_OPERATOR,   POST,   /api/demo/payout,                                  ALLOW",
            "BANK_APPROVER,   POST,   /api/demo/payout,                                  FORBIDDEN",
            "BANK_OPERATOR,   GET,    /api/settlements/operations/10/items,              ALLOW",
            "BANK_REGISTRAR,  GET,    /api/settlements/operations,                       FORBIDDEN",
            // 리포트는 은행 담당자 3명이 조회
            "BANK_OPERATOR,   GET,    /api/analytics/daily-payouts,                      ALLOW",
            "BANK_OPERATOR,   GET,    /api/reports/summary,                              ALLOW",
            "BANK_APPROVER,   GET,    /api/analytics/daily-payouts,                      ALLOW",
            "BANK_APPROVER,   GET,    /api/reports/summary,                              ALLOW",
            "BANK_REGISTRAR,  GET,    /api/analytics/daily-payouts,                      ALLOW",
            "MERCHANT,        GET,    /api/analytics/daily-payouts,                      FORBIDDEN",
            "PLATFORM,        GET,    /api/reports/summary,                              FORBIDDEN",
            // 계정계: 사람은 조회만, 송금 실행은 내부 시스템만
            "BANK_OPERATOR,   GET,    /api/core/ledger-entries,                          ALLOW",
            "BANK_OPERATOR,   POST,   /api/core/transfers,                               FORBIDDEN",
            "SUPER_ADMIN,     POST,   /api/core/transfers,                               FORBIDDEN",
            "SETTLEMENT_INTERNAL, POST, /api/core/transfers/9/retry,                     ALLOW",
            "BANK_OPERATOR,   GET,    /api/core/transfers/by-instruction,                FORBIDDEN",
            "SIMULATED_BANK_ADAPTER, POST, /api/core/deposits,                           ALLOW",
            // 권한별 대시보드: 자기 역할 대시보드만 열림
            "BANK_OPERATOR,   GET,    /api/analytics/dashboard/settlement,               ALLOW",
            "BANK_OPERATOR,   GET,    /api/analytics/operations/activity,                ALLOW",
            "BANK_APPROVER,   GET,    /api/analytics/operations/activity,                FORBIDDEN",
            "PLATFORM,        GET,    /api/analytics/operations/activity,                FORBIDDEN",
            "BANK_APPROVER,   GET,    /api/analytics/dashboard/settlement,               FORBIDDEN",
            "BANK_REGISTRAR,  GET,    /api/analytics/dashboard/templates,                ALLOW",
            "BANK_APPROVER,   GET,    /api/analytics/dashboard/templates,                ALLOW",
            "BANK_OPERATOR,   GET,    /api/analytics/dashboard/templates,                FORBIDDEN",
            "PLATFORM,        GET,    /api/analytics/dashboard/platform,                 ALLOW",
            "MERCHANT,        GET,    /api/analytics/dashboard/platform,                 FORBIDDEN",
            "MERCHANT,        GET,    /api/analytics/dashboard/merchant,                 ALLOW",
            "PLATFORM,        GET,    /api/analytics/dashboard/merchant,                 FORBIDDEN",
            "BANK_OPERATOR,   GET,    /api/analytics/dashboard/platform,                 FORBIDDEN",
            "SUPER_ADMIN,     GET,    /api/analytics/dashboard/merchant,                 ALLOW",
            // 플랫폼 운영자 입점사 관리·정산 명세
            "PLATFORM,        GET,    /api/analytics/platform/merchants,                 ALLOW",
            "PLATFORM,        GET,    /api/analytics/platform/statements/2026-12-01/items, ALLOW",
            "MERCHANT,        GET,    /api/analytics/platform/statements,                FORBIDDEN",
            "BANK_OPERATOR,   GET,    /api/analytics/platform/merchants,                 FORBIDDEN",
            // 입점자 정산 예정·내역·명세서·지급 계좌
            "MERCHANT,        GET,    /api/analytics/merchant/settlements,               ALLOW",
            "MERCHANT,        GET,    /api/analytics/merchant/statements/2026-12-01/items, ALLOW",
            "MERCHANT,        GET,    /api/analytics/merchant/account,                   ALLOW",
            "PLATFORM,        GET,    /api/analytics/merchant/settlements,               FORBIDDEN",
            "BANK_OPERATOR,   GET,    /api/analytics/merchant/account,                   FORBIDDEN",
            "MERCHANT,        POST,   /api/settlements/inquiries/merchant,               ALLOW",
            "MERCHANT,        GET,    /api/settlements/inquiries/merchant,               ALLOW",
            "PLATFORM,        POST,   /api/settlements/inquiries/merchant,               FORBIDDEN",
            "PLATFORM,        POST,   /api/settlements/inquiries/platform,               ALLOW",
            "MERCHANT,        GET,    /api/settlements/inquiries/platform,               FORBIDDEN",
            "BANK_OPERATOR,   GET,    /api/settlements/inquiries/bank,                   ALLOW",
            "BANK_OPERATOR,   PUT,    /api/settlements/inquiries/bank/12,                ALLOW",
            "BANK_APPROVER,   PUT,    /api/settlements/inquiries/bank/12,                FORBIDDEN",
            "MERCHANT,        GET,    /api/settlements/inquiries/bank,                   FORBIDDEN",
            "NONE,            GET,    /api/public/trial/rules,                           ALLOW",
            "NONE,            POST,   /api/public/trial/simulate,                        ALLOW",
            "NONE,            POST,   /api/public/trial/onboarding-requests,             ALLOW",
            "NONE,            GET,    /api/v1/platform-onboarding/requests,              UNAUTHENTICATED",
            "BANK_REGISTRAR,  GET,    /api/v1/platform-onboarding/requests,              ALLOW",
            "BANK_REGISTRAR,  PUT,    /api/v1/platform-onboarding/requests/3,            ALLOW",
            "BANK_OPERATOR,   PUT,    /api/v1/platform-onboarding/requests/3,            FORBIDDEN",
            // 플랫폼·입점사는 대시보드 말고 쓸 API가 아직 없음
            "PLATFORM,        GET,    /api/v1/industry-templates,                        FORBIDDEN",
            "PLATFORM,        GET,    /api/settlements/operations,                       FORBIDDEN",
            "MERCHANT,        GET,    /api/core/transfers,                               FORBIDDEN",
            // 전체 권한은 업무 API를 모두 쓸 수 있음
            "SUPER_ADMIN,     POST,   /api/v1/industry-templates/7/approve,              ALLOW",
            "SUPER_ADMIN,     POST,   /api/demo/payout,                                  ALLOW",
            // 표에 없는 API는 로그인해도 막음
            "SUPER_ADMIN,     GET,    /api/not-in-table,                                 FORBIDDEN",
            "SUPER_ADMIN,     PATCH,  /api/v1/industry-templates/7,                      FORBIDDEN"
    })
    void 규칙표대로_판정한다(String role, String method, String path, AccessPolicy.Decision expected) {
        assertEquals(expected, decide(role, method, path));
    }
}
