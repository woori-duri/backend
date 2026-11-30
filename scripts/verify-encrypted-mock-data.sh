#!/usr/bin/env bash
# 담당자: 최종관 / 날짜: 2026-11-30
# 기능: 암호화 목데이터를 기존 분리 스키마에 적재하고 새 로컬 MySQL에서 연결을 검증합니다.
set -euo pipefail
cd "$(dirname "$0")/.."

seed_dir=${1:?암호화 목데이터 SQL 폴더를 첫 번째 인자로 지정하세요.}
for name in 01_schema_pg_db 01_schema_platform_db 02_seed_pg_db 02_seed_platform_db \
    03_source_pg_transactions 03_source_platform_trades 02_seed_bank_db; do
    test -r "$seed_dir/$name.sql" || { echo "필요한 SQL 파일이 없습니다: $name.sql" >&2; exit 1; }
done

# 네트워크에 노출하지 않은 새 컨테이너만 생성한다. 종료 시 이번 검증 컨테이너만 제거한다.
container="wooriduri-encrypted-mock-check-$$"
export MYSQL_ROOT_PASSWORD
MYSQL_ROOT_PASSWORD=$(openssl rand -hex 24)
# 통합 테스트가 필요한 경우에만 호스트의 임의 루프백 포트를 연결한다.
network_args=(--network none)
if [[ ${2:-} == --pg-import || ${2:-} == --settlement-flow || ${2:-} == --paid-cancel-flow ]]; then
    : "${ACCOUNT_LOOKUP_KEY_B64:?테스트용 계좌 검색 키를 환경변수로 주입하세요.}"
    network_args=(-p 127.0.0.1::3306)
fi
docker run --detach --rm "${network_args[@]}" --name "$container" -e MYSQL_ROOT_PASSWORD mysql:8.4 >/dev/null
trap 'docker stop "$container" >/dev/null' EXIT

load() {
    docker exec -i "$container" sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql --default-character-set=utf8mb4 -uroot -N'
}

# 초기화 도중 잠시 열리는 소켓을 피하고 최종 MySQL 서버가 준비됐는지 확인한다.
for attempt in $(seq 1 60); do
    if docker exec "$container" mysqladmin ping -h127.0.0.1 --silent >/dev/null 2>&1; then break; fi
    sleep 1
done

for sql in mysql/init/bank/*.sql; do load < "$sql"; done

# 새 시드는 이미 암호화한 raw bytes를 담고 있다. 기존 계정계 스키마를 확장한 뒤 그대로 적재한다.
# HMAC 고유 제약으로 동일한 계좌번호의 중복 등록을 방지한다.
load <<'SQL'
ALTER TABLE bank_core_db.core_account
    DROP INDEX uk_core_account_01,
    MODIFY COLUMN account_number VARBINARY(512) NOT NULL,
    ADD COLUMN account_number_hmac BINARY(32) NOT NULL AFTER account_number,
    ADD UNIQUE KEY uk_core_account_hmac (account_number_hmac);
SQL

# 테이블 식별자와 USE 문만 바꾼다. 계좌 ID, 암호문, HMAC은 원본 SQL의 값을 유지한다.
# 계약 원문은 필수 템플릿 연결이 없고 로그인 사용자는 역할 규격이 다르다.
# 두 데이터는 정산계·로그인 담당자와 맞출 항목이라 이 적재 검증 범위에서 제외한다.
sed -E \
    -e '/^INSERT INTO `bank_db`\.`user_account` /,/;[[:space:]]*$/d' \
    -e 's/^USE `bank_db`;$/USE `bank_settlement_db`;/' \
    -e 's/^(INSERT INTO )`bank_db`\.`core_account`/\1`bank_core_db`.`core_account`/' \
    -e 's/^(INSERT INTO )`bank_db`\.`interface_platform`/\1`bank_interface_db`.`interface_platform`/' \
    -e 's/^(INSERT INTO )`bank_db`\./\1`bank_settlement_db`./' \
    -e '/^UPDATE `bank_db`/s/`bank_db`\./`bank_settlement_db`./g' \
    "$seed_dir/02_seed_bank_db.sql" | load
for name in 01_schema_pg_db 01_schema_platform_db 02_seed_pg_db 02_seed_platform_db \
    03_source_pg_transactions 03_source_platform_trades; do
    load < "$seed_dir/$name.sql"
done
for sql in mysql/init/{pg,platform}/01-refund-reply-inbox.sql; do load < "$sql"; done

# 민감한 값을 출력하지 않고 바이너리 길이와 계좌 ID 연결을 개수로 점검한다.
load <<'SQL'
SELECT 'core_accounts', COUNT(*), COUNT(DISTINCT account_number_hmac) FROM bank_core_db.core_account;
SELECT 'encrypted_shape_valid', COUNT(*) FROM bank_core_db.core_account
WHERE OCTET_LENGTH(account_number) > 28 AND OCTET_LENGTH(account_number_hmac) = 32;
SELECT 'settlement_account_links', COUNT(*), COUNT(a.account_id)
FROM bank_settlement_db.settlement_account s
LEFT JOIN bank_core_db.core_account a ON a.account_id = s.core_account_id
WHERE s.core_account_id IS NOT NULL;
SELECT 'fund_account_links', COUNT(*), COUNT(a.account_id)
FROM bank_interface_db.interface_platform i
LEFT JOIN bank_core_db.core_account a ON a.account_id = i.fund_account_id AND a.owner_type = 'FUND'
WHERE i.fund_account_id IS NOT NULL;
SELECT 'checkpoint_rows', COUNT(*) FROM bank_interface_db.interface_import_checkpoint;
SELECT 'platform_orders', COUNT(*) FROM platform_db.platform_trade;
SELECT 'pg_payments', COUNT(*) FROM pg_db.pg_transaction;
SELECT 'pg_funding_accounts', COUNT(*) FROM pg_db.pg_funding_account;
SQL

if [[ ${2:-} == --pg-import || ${2:-} == --settlement-flow || ${2:-} == --paid-cancel-flow ]]; then
    port=$(docker port "$container" 3306/tcp | cut -d: -f2)
    export BANK_DATASOURCE_USERNAME=root PG_DATASOURCE_USERNAME=root PLATFORM_DATASOURCE_USERNAME=root
    export BANK_MYSQL_ROOT_PASSWORD=$MYSQL_ROOT_PASSWORD PG_MYSQL_ROOT_PASSWORD=$MYSQL_ROOT_PASSWORD
    export PLATFORM_MYSQL_ROOT_PASSWORD=$MYSQL_ROOT_PASSWORD
    export BANK_DATASOURCE_URL="jdbc:mysql://127.0.0.1:$port/bank_core_db"
    export PG_DATASOURCE_URL="jdbc:mysql://127.0.0.1:$port/pg_db"
    export PLATFORM_DATASOURCE_URL="jdbc:mysql://127.0.0.1:$port/platform_db"
    export WOORIDURI_REFUND_ISOLATED_DB=true WOORIDURI_ENCRYPTED_PG_IMPORT_TEST=true
    if [[ ${2:-} == --paid-cancel-flow ]]; then
        ./gradlew test --rerun-tasks --tests '*ExternalRefundMockDataIntegrationTest.rejectsCancellationAfterEitherRecipientWasPaid'
        exit
    fi
    # 입금 건수를 검사하는 다른 테스트와 DB 상태가 섞이지 않도록 전체 지급 흐름은 별도로 실행한다.
    if [[ ${2:-} == --settlement-flow ]]; then
        ./gradlew test --rerun-tasks --tests '*ExternalRefundMockDataIntegrationTest.settlesPaymentWithEncryptedBankAccounts'
        exit
    fi
    ./gradlew test --rerun-tasks --tests '*ExternalRefundMockDataIntegrationTest.importsPgRemittanceWithEncryptedBankAccounts' \
        --tests '*ExternalRefundMockDataIntegrationTest.hidesEncryptedAccountNumberInAccountQuery'
fi
