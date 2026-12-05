/**
 * 담당자: 최종관
 * 날짜: 2026-12-05
 * 기능: 로그인·로그아웃·내 정보 조회 API를 제공하고 로그인 토큰을 HttpOnly 쿠키로 주고받습니다.
 */
package com.woori.wooriduri.login.controller;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import com.woori.wooriduri.login.dto.AuthErrorResponse;
import com.woori.wooriduri.login.dto.AuthUserResponse;
import com.woori.wooriduri.login.dto.LoginRequest;
import com.woori.wooriduri.login.security.AuthCookieFilter;
import com.woori.wooriduri.login.security.LoginPrincipal;
import com.woori.wooriduri.login.service.AuthService;
import com.woori.wooriduri.login.service.AuthTokenService;
import com.woori.wooriduri.login.service.LoginFailedException;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    private final AuthService auth;
    private final boolean secureCookie;

    public AuthController(AuthService auth, @Value("${app.auth.cookie-secure:false}") boolean secureCookie) {
        this.auth = auth;
        this.secureCookie = secureCookie;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-05
     * 기능: 아이디·비밀번호가 맞으면 사용자 정보를 응답하고 로그인 토큰을 HttpOnly 쿠키로 내려줍니다.
     */
    @PostMapping("/login")
    public ResponseEntity<AuthUserResponse> login(@Valid @RequestBody LoginRequest request) {
        AuthService.LoginResult result = auth.login(request);
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie(result.token(), AuthTokenService.TOKEN_TTL.toSeconds()))
                .body(result.user());
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout() {
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookie("", 0)).build();
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-05
     * 기능: 로그인 쿠키의 사용자를 DB에서 다시 확인해 응답하고, 로그인하지 않았거나 비활성 계정이면 401을 응답합니다.
     */
    @GetMapping("/me")
    public ResponseEntity<?> me(HttpServletRequest request) {
        if (!(request.getUserPrincipal() instanceof LoginPrincipal principal)) {
            return unauthorized();
        }
        return auth.currentUser(principal).<ResponseEntity<?>>map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .header(HttpHeaders.SET_COOKIE, cookie("", 0))
                        .body(new AuthErrorResponse("UNAUTHORIZED", "로그인이 필요합니다.")));
    }

    @ExceptionHandler(LoginFailedException.class)
    public ResponseEntity<AuthErrorResponse> loginFailed(LoginFailedException e) {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(new AuthErrorResponse("LOGIN_FAILED", e.getMessage()));
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class})
    public ResponseEntity<AuthErrorResponse> badRequest(Exception e) {
        return ResponseEntity.badRequest().body(new AuthErrorResponse("INVALID_REQUEST", "아이디와 비밀번호를 입력해 주세요."));
    }

    private static ResponseEntity<AuthErrorResponse> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(new AuthErrorResponse("UNAUTHORIZED", "로그인이 필요합니다."));
    }

    // 스크립트로 읽을 수 없고(HttpOnly), 다른 사이트에서 보낸 요청에는 실리지 않게(SameSite=Strict) 합니다.
    private String cookie(String value, long maxAgeSeconds) {
        return ResponseCookie.from(AuthCookieFilter.COOKIE_NAME, value)
                .httpOnly(true).secure(secureCookie).sameSite("Strict").path("/").maxAge(maxAgeSeconds)
                .build().toString();
    }
}
