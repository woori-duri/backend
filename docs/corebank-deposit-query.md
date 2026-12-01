# 입금 ID로 상세 조회

`GET /api/core/deposits/{id}` — 기존 OpenAPI의 합산 입금 상세 계약을 구현했다.

- Controller: 검증된 Servlet 사용자와 BANK_OPERATOR 역할 확인.
- Service: 숫자 문자열과 signed BIGINT 범위를 검사하고 대상이 없으면 404 반환.
- Repository: bankJdbcTemplate으로 bank_core_db.core_deposit 한 행을 일반 SELECT.
- 응답: 기존 CoreDepositResponse 15개 필드. ID·금액은 문자열, 시각은 UTC ISO 8601, nullable 키도 유지.
- 계좌 잔액·입금 상태·원장을 변경하지 않는다. 은행 거래번호 조회 및 목록 조회는 별도 미구현.

실제 로그인 연동은 아직 필요하다. 임의의 Bearer 문자열로 인증되지 않으며 익명 요청은 401이다.
MockMvc 테스트는 테스트 요청에만 Principal과 역할을 설정한다. 실제 토큰 검증 테스트가 아니다.

실행: `./gradlew test --tests "com.woori.wooriduri.corebank.CoreDepositQueryTest"`
테스트는 실제 MySQL에 독립 가상 계좌·입금 행을 만들고 종료 시 롤백한다.
정상 응답·19자리 금액·UTC·null·조회 전후 데이터 불변·400·401·403·404·DB 오류 500을 확인한다.

인증 연결 후 Apidog에서 GET /api/core/deposits/78처럼 실제 존재하는 입금 ID를 조회할 수 있다.
78은 과거 로컬 테스트 ID이므로 해당 DB에 기록이 남아 있을 때만 조회된다.
