/**
 * 담당자: 최종관
 * 날짜: 2026-12-05
 * 기능: 아이디·비밀번호를 은행 DB 계정과 대조해 로그인시키고, 로그인한 사용자의 최신 정보를 돌려줍니다.
 */
package com.woori.wooriduri.login.service;

import java.util.Optional;
import java.util.UUID;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import com.woori.wooriduri.login.dto.AuthUserResponse;
import com.woori.wooriduri.login.dto.LoginRequest;
import com.woori.wooriduri.login.entity.UserAccount;
import com.woori.wooriduri.login.repository.UserAccountRepository;
import com.woori.wooriduri.login.security.LoginPrincipal;
import com.woori.wooriduri.login.security.LoginRole;

@Service
public class AuthService {
    public record LoginResult(String token, AuthUserResponse user) {
    }

    private final UserAccountRepository accounts;
    private final AuthTokenService tokens;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(12);
    // 없는 아이디도 같은 시간 동안 비밀번호를 비교해, 응답 시간으로 아이디 존재 여부를 알 수 없게 합니다.
    private final String dummyHash = encoder.encode(UUID.randomUUID().toString());

    public AuthService(UserAccountRepository accounts, AuthTokenService tokens) {
        this.accounts = accounts;
        this.tokens = tokens;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-05
     * 기능: 비밀번호를 BCrypt로 확인하고 활성 계정이면 토큰을 발급합니다. 아이디 없음·비밀번호 틀림·비활성은 같은 오류로 응답합니다.
     */
    public LoginResult login(LoginRequest request) {
        Optional<UserAccount> found = accounts.findByUsername(request.username().trim());
        boolean matches = encoder.matches(request.password(), found.map(UserAccount::passwordHash).orElse(dummyHash));
        UserAccount account = found.filter(a -> matches && a.active()).orElseThrow(LoginFailedException::new);
        return new LoginResult(tokens.issue(account), toResponse(account));
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-05
     * 기능: 토큰의 계정 번호로 DB를 다시 조회해, 삭제·비활성된 계정이면 로그인을 인정하지 않습니다.
     */
    public Optional<AuthUserResponse> currentUser(LoginPrincipal principal) {
        return accounts.findById(principal.userId())
                .filter(UserAccount::active)
                .map(this::toResponse);
    }

    private AuthUserResponse toResponse(UserAccount a) {
        return new AuthUserResponse(a.userId(), a.username(), a.role(), LoginRole.from(a.role()).grantedRoles(),
                a.platformId(), a.platformName(), a.merchantId(), a.merchantName());
    }
}
