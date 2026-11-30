# 계좌 상세·잔액 조회

담당: 최종관 / 2026-11-26

## 계약

Apidog에서 내보낸 기본 모듈 OpenAPI의 `GET /api/core/accounts/{id}` 및
`JG_core_account`, `JG_Error` 기준이다. 계좌 목록·계좌 생성·지급 기능은 이번 범위가 아니다.

- id: 음수가 아닌 숫자 문자열. 실제 DB의 signed BIGINT 범위를 넘으면 400.
- 성공: 200, 명세의 9개 필드. ID와 금액은 문자열이며 updated_at은 UTC ISO 8601.
- available_balance는 명세 응답 필드에 없으므로 추가하지 않는다.
- 미인증 401 / BANK_OPERATOR 역할 없음 403 / 없는 계좌 404 / DB 조회 실패 500.

## 코드 읽는 순서

1. CoreAccountQueryController: 인증 컨텍스트와 은행 운영자 역할을 확인하고 서비스 호출.
2. CoreAccountQueryService: ID 형식·범위 검증, 없는 계좌를 업무 오류로 변환.
3. CoreAccountQueryRepository: 기존 bankJdbcTemplate으로 bank_core_db.core_account 단일 조회.
4. CoreAccountResponse: DB 조회 결과를 명세의 snake_case 필드로 전달.
5. CoreAccountQueryExceptionHandler: 이 컨트롤러의 오류만 JSON으로 변환.

조회는 잔액이나 원장을 변경하지 않는다. DATETIME(3)은 시간대 정보가 없으므로
updated_at이 UTC로 저장된다는 프로젝트 규칙을 전제로 변환한다.

## 로컬 검증

저장소 루트에서 실행한다. Java 21, Docker와 로컬 .env가 필요하다.

```sh
docker compose --env-file .env -f mysql/docker-compose.yml up -d
./gradlew test
./gradlew bootRun
```

CoreAccountQueryTest는 실제 MySQL에 가상 계좌를 삽입하고 테스트 종료 시 롤백한다.
자동 증가 ID는 롤백해도 소모될 수 있다. 기존 데이터를 삭제하거나 초기화하지 않는다.
HTTP 테스트는 MockMvc와 실제 서비스·DB를 사용하며, DB 실패 사례만 고의 예외로 검증한다.

## Apidog 호출과 남은 인증 연동

로컬 서버에 `GET /api/core/accounts/1`을 요청할 수 있다.
현재 login 패키지는 미구현이므로 실제 서버의 정상 기대 응답은 401이다.
인증 없는 조회 허용, 고정 토큰, 요청 헤더 역할 신뢰, 테스트용 로그인 API는 추가하지 않았다.
테스트 안에서만 인증된 Principal 및 BANK_OPERATOR 역할을 설정하여 200 응답을 검증한다.

로그인 담당자의 인증 구현이 검증된 사용자를 HttpServletRequest.getUserPrincipal()과
isUserInRole("BANK_OPERATOR")에 연결해야 실제 Apidog에서 200 조회가 가능하다.
Bearer 토큰 발급·검증 및 인증 필터는 이번 구현 범위에 포함되지 않는다.
공개 배포 전 인증 모듈과 실제 HTTP 환경에서 200/401/403을 다시 검증해야 한다.
