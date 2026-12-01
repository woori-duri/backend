# PG 실제 합산 입금 반영

담당: 최종관 / 2026-11-26

## 구현 범위

최신 Apidog OpenAPI의 `POST /api/core/deposits`, `JG_DepositCreate`, `JG_core_deposit` 기준.
실제 송금 한 건을 입금 한 행으로 기록한다. 결제 데이터 수신이나 PG 정산명세 수신만으로 돈을 늘리는 기능이 아니다.
이번 단계는 모의 은행 어댑터가 확인한 입금의 DB 반영이다. 실제 은행·PG API를 호출해 송금하지 않는다.

성공 응답은 신규·중복 모두 HTTP 200이며 명세의 15개 필드를 반환한다.
ID·금액은 문자열, 시간은 UTC 밀리초다. manifest_message_id는 null,
reconciliation_status는 PENDING, 예약·지급·반환 누적액은 처음에 0이다.
대사·결제별 배분·지급 가능 승인은 하지 않는다. 후속 기능은 MATCHED 이전 지급을 차단해야 한다.

## 읽는 순서

1. CoreDepositController: JSON과 Idempotency-Key를 받고 검증된 어댑터 권한 확인.
2. CoreDepositCreateRequest / CoreDepositStringDeserializer: 필드 이름·문자열 타입·추가 필드 검사.
3. CoreDepositService.receive: 필수값·금액·계좌 ID 검증, 업무 내용 해시, 은행 전용 트랜잭션 시작.
4. CoreDepositRepository.lockRequest: 인증 주체+요청 키의 DB 행 잠금으로 중복 요청을 직렬화.
5. CoreDepositService.post: 두 계좌를 작은 ID 순으로 잠그고 실제 거래번호 중복·용도·상태·잔액 한도 검사.
6. 입금 한 행, 계좌 잔액 두 개, 원장 두 행, 요청 키 연결을 함께 커밋. 하나라도 실패하면 함께 롤백.
7. CoreDepositExceptionHandler: 입력 400 / 미인증 401 / 권한 403 / 없는 계좌 404 /
   중복 본문·상태 충돌 409 / 용도·잔액 범위 422 / DB 처리 실패 500.

## 중복 방지 규칙

- 같은 인증 주체+Idempotency-Key에 다른 업무 내용: 409.
- 같은 bank_transaction_ref, 같은 업무 내용: 기존 입금 반환, 잔액·원장 추가 반영 없음.
- 같은 bank_transaction_ref, 다른 업무 내용: 409.
- PG 배치가 같아도 실제 bank_transaction_ref가 다르면 별도 입금으로 보존한다.
- 중복 별도 송금을 결제에 중복 배분하지 않는 검증은 후속 대사·배분 기능에서 필요하다.
- 해시는 필드별 길이를 포함한 UTF-8 SHA-256이며 ID·금액은 숫자 값으로 정규화한다.
- 요청 키는 인증 주체별 범위다. 은행 거래번호의 UNIQUE 범위는 기존 DDL대로 전체 입금이다.
- PG 코드는 어댑터가 확인한 송금 사실이다. 배포 전 어댑터별 허용 PG 범위·인증 정책 합의가 필요하다.

## DB 확장과 설치

은행 기본 스키마 `mysql/init/bank/01_schema_bank_db.sql`에 계정계 요청 테이블 3개가 포함된다.
`core_deposit_request`의 actor_hash/key_hash는 주체와 요청 키의 해시다. 비밀번호나 Bearer 토큰 원문은 저장하지 않는다.
입금과 요청 키 연결은 같은 트랜잭션이며 실패한 작업의 키 행도 롤백된다.

새 Docker 볼륨은 기본 스키마에서 요청 테이블을 함께 생성한 뒤 목데이터를 적재한다.
이미 초기화한 DB에는 기본 스키마 SQL을 다시 실행하지 않는다. 누락된 테이블이 있다면 별도 변경 절차로 적용한다.
로컬 입금 검증은 격리된 새 MySQL에서 `bash scripts/verify-encrypted-mock-data.sh --pg-import`로 실행한다.

테스트는 자체 가상 계좌·입금·원장만 만들고 FK 순서대로 해당 데이터만 정리한다.
기존 데이터는 삭제하지 않으며 AUTO_INCREMENT 번호는 테스트 후에도 소모될 수 있다.

## Apidog 호출

POST /api/core/deposits
헤더: Content-Type: application/json, Idempotency-Key: 같은 작업 재시도 때 동일 값.
본문의 account_id는 실제 로컬 DB의 ACTIVE/FUND 계좌 ID,
counter_account_id는 ACTIVE/EXTERNAL_CLEARING 계정 ID를 지정한다.
둘은 다른 ID여야 하며 JSON 타입은 숫자가 아닌 문자열이다.

```json
{
  "bank_transaction_ref": "TEST-BANK-TRANSFER-001",
  "external_deposit_id": "TEST-PG-BATCH-001",
  "pg_id": "TEST-PG",
  "account_id": "101",
  "counter_account_id": "102",
  "amount": "6000000",
  "currency": "KRW"
}
```

101/102는 예시 ID이며 계좌를 자동 생성하는 요청이 아니다.
현재 login 미구현으로 실제 HTTP는 401이다. 테스트 안에서만 검증된 사용자·역할을 설정한다.
고정 토큰·테스트 로그인·인증 우회는 추가하지 않았다. 실제 인증 필터 연동 후 Apidog 정상 입금을 검증해야 한다.
by-reference 결과 조회 API, 입금 목록, 대사·귀속 조회는 이번 범위에 포함되지 않는다.
응답 유실 시 필요한 by-reference 조회 API는 다음 구현 단계다. 재전송 자체의 멱등성은 구현했다.

## 주의할 한계

모의 원장의 DEBIT은 감소, CREDIT은 증가라는 프로젝트 규칙을 따른다.
EXTERNAL_CLEARING은 음수를 허용하는 상대계정이며 실제 PG 예금계좌 잔액이 아니다.
공용 계좌를 갱신하는 거래는 행 잠금으로 직렬화되므로 200만 건 성능을 검증했다고 볼 수 없다.
향후 지급·반환도 같은 잠금·트랜잭션 규칙을 따라야 한다. 이번 테스트는 입금 동시성에 한정한다.
트랜잭션 커밋 응답 유실 등에서는 같은 키·본문으로 재시도하며 새 은행 거래번호를 만들지 않는다.
