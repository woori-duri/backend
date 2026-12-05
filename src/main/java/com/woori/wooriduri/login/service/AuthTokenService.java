/**
 * 담당자: 최종관
 * 날짜: 2026-12-05
 * 기능: 로그인한 계정 정보를 서명한 토큰(JWT)으로 발급하고, 요청에 담긴 토큰의 서명과 만료를 검증합니다.
 */
package com.woori.wooriduri.login.service;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.woori.wooriduri.login.entity.UserAccount;
import com.woori.wooriduri.login.security.LoginPrincipal;
import com.woori.wooriduri.login.security.LoginRole;

@Service
public class AuthTokenService {
    public static final Duration TOKEN_TTL = Duration.ofHours(8);
    private static final Logger log = LoggerFactory.getLogger(AuthTokenService.class);
    private static final String ISSUER = "wooriduri";

    private final byte[] secret;
    private final Clock clock;

    @Autowired
    public AuthTokenService(@Value("${app.auth.jwt-secret:}") String configured) {
        this(configured, Clock.systemUTC());
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-05
     * 기능: 서명 키를 준비합니다. 키가 비어 있으면 개발용 임시 키를 만들고, 32바이트보다 짧으면 서버 시작을 막습니다.
     */
    AuthTokenService(String configured, Clock clock) {
        this.clock = clock;
        if (configured == null || configured.isBlank()) {
            // 서버 2대가 같은 토큰을 받아들이려면 운영에서는 반드시 같은 JWT_SECRET을 넣어야 합니다.
            log.warn("JWT_SECRET이 비어 있어 임시 서명 키를 사용합니다. 서버를 다시 켜면 모든 로그인이 풀립니다.");
            secret = new byte[32];
            new SecureRandom().nextBytes(secret);
        } else {
            secret = configured.getBytes(StandardCharsets.UTF_8);
            if (secret.length < 32) {
                throw new IllegalStateException("JWT_SECRET은 32바이트 이상이어야 합니다.");
            }
        }
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-05
     * 기능: 계정 번호·아이디·역할·소속을 담고 8시간 뒤 만료되는 토큰을 HS256으로 서명해 발급합니다.
     */
    public String issue(UserAccount account) {
        Instant now = clock.instant();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(ISSUER)
                .subject(Long.toString(account.userId()))
                .claim("username", account.username())
                .claim("role", account.role())
                .claim("platformId", account.platformId())
                .claim("merchantId", account.merchantId())
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plus(TOKEN_TTL)))
                .build();
        try {
            SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims);
            jwt.sign(new MACSigner(secret));
            return jwt.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException("로그인 토큰 서명에 실패했습니다.", e);
        }
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-05
     * 기능: 알고리즘·서명·발급자·만료를 모두 확인하고, 하나라도 맞지 않으면 로그인하지 않은 것으로 봅니다.
     */
    public Optional<LoginPrincipal> verify(String token) {
        try {
            SignedJWT jwt = SignedJWT.parse(token);
            if (!JWSAlgorithm.HS256.equals(jwt.getHeader().getAlgorithm()) || !jwt.verify(new MACVerifier(secret))) {
                return Optional.empty();
            }
            JWTClaimsSet c = jwt.getJWTClaimsSet();
            Date exp = c.getExpirationTime();
            if (!ISSUER.equals(c.getIssuer()) || exp == null || !exp.toInstant().isAfter(clock.instant())) {
                return Optional.empty();
            }
            return Optional.of(new LoginPrincipal(Long.parseLong(c.getSubject()), c.getStringClaim("username"),
                    LoginRole.from(c.getStringClaim("role")), c.getLongClaim("platformId"), c.getLongClaim("merchantId")));
        } catch (ParseException | JOSEException | IllegalArgumentException | NullPointerException e) {
            return Optional.empty();
        }
    }
}
