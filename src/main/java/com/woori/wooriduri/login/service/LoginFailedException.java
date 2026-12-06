/**
 * 담당자: 최종관
 * 날짜: 2026-12-05
 * 기능: 아이디·비밀번호 불일치나 비활성 계정처럼 로그인을 허용하지 않는 경우를 나타냅니다.
 */
package com.woori.wooriduri.login.service;

public class LoginFailedException extends RuntimeException {
    public LoginFailedException() {
        super("아이디 또는 비밀번호가 올바르지 않습니다.");
    }
}
