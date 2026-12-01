#!/usr/bin/env bash
# 담당자: 최종관 / 날짜: 2026-12-01
# 기능: 최종 목데이터를 새 MySQL에 적재하고 은행 계정계·대외계 연결을 검증합니다.
set -euo pipefail
cd "$(dirname "$0")/.."

seed_dir=$(cd "${1:?암호화 목데이터 SQL 폴더를 첫 번째 인자로 지정하세요.}" && pwd)
# 최종본은 은행 스키마를 이미 분리하고 암호화된 계좌 컬럼을 포함한다.
final_groups=(bank pg platform)
for group in "${final_groups[@]}"; do
    test -r "$seed_dir/04_verify_${group}_db.sql"
done
mode=${2:-}
case "$mode" in
    ""|--pg-import|--settlement-flow|--refund-flow|--paid-cancel-flow|--core-tests) ;;
    *) echo "지원하지 않는 검증 옵션: $mode" >&2; exit 2 ;;
esac

# 네트워크에 노출하지 않은 새 컨테이너만 생성한다. 종료 시 이번 검증 컨테이너만 제거한다.
container="wooriduri-encrypted-mock-check-$$"
export MYSQL_ROOT_PASSWORD
MYSQL_ROOT_PASSWORD=$(openssl rand -hex 24)
# 통합 테스트가 필요한 경우에만 호스트의 임의 루프백 포트를 연결한다.
network_args=(--network none)
if [[ -n "$mode" ]]; then
    if [[ ${WOORIDURI_VERIFY_TEMP_LOOKUP_KEY:-false} == true ]]; then
        export ACCOUNT_LOOKUP_KEY_B64
        ACCOUNT_LOOKUP_KEY_B64=$(openssl rand -base64 32)
    else
        : "${ACCOUNT_LOOKUP_KEY_B64:?최종 목데이터의 검색 키를 환경변수로 주입하세요.}"
    fi
    network_args=(-p 127.0.0.1::3306)
fi
docker run --detach --rm "${network_args[@]}" --name "$container" --mount "type=bind,src=$seed_dir,dst=/wooriduri-final-mock,readonly" -e MYSQL_ROOT_PASSWORD mysql:8.4 >/dev/null
trap 'docker stop "$container" >/dev/null' EXIT

load() {
    docker exec -i "$container" sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql --default-character-set=utf8mb4 -uroot -N'
}

# 초기화 도중 잠시 열리는 소켓을 피하고 최종 MySQL 서버가 준비됐는지 확인한다.
for attempt in $(seq 1 60); do
    if docker exec "$container" mysqladmin ping -h127.0.0.1 --silent >/dev/null 2>&1; then break; fi
    sleep 1
done

# Compose와 같은 초기화 파일을 실행하고, 팀 패키지 검증 후 앱 전용 SQL을 적용한다.
for group in "${final_groups[@]}"; do
    # 초기화 래퍼가 보는 경로에 최종 파일을 읽기 전용으로 연결한 컨테이너에서 실행한다.
    docker exec -i "$container" bash -ec '
        docker_process_sql() { MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot; }
        source /dev/stdin
    ' < "mysql/init/$group/00-final-mock.sh"
done
for group in "${final_groups[@]}"; do
    # 패키지 검증은 SQL 오류 대신 결과의 마지막 열에 FAIL을 기록한다.
    verification=$(load < "$seed_dir/04_verify_${group}_db.sql")
    if printf '%s\n' "$verification" | awk -F '\t' '$NF == "FAIL" { found = 1 } END { exit !found }'; then
        echo "최종 목데이터 검증 실패: $group" >&2
        exit 1
    fi
done
for sql in mysql/migrations/*.sql mysql/init/{pg,platform}/01-refund-reply-inbox.sql; do
    load < "$sql"
done

# 팀 키를 받기 전에는 임시 DB의 재원 계좌와 외부 상대계정의 검색값만 재생성한다.
# 원본 SQL과 계좌 암호문은 그대로 둔다.
if [[ -n "$mode" && ${WOORIDURI_VERIFY_TEMP_LOOKUP_KEY:-false} == true ]]; then
    echo "SELECT DISTINCT i.fund_account_id, HEX(m.bank_fund_account_ref)
              FROM bank_interface_db.interface_platform i
              JOIN bank_settlement_db.platform p ON p.platform_id = i.platform_id
              JOIN pg_db.pg_merchant m ON m.platform_code COLLATE utf8mb4_0900_bin = p.platform_code
              UNION ALL SELECT account_id, HEX('SIM-CLEARING-001') FROM bank_core_db.core_account
              WHERE owner_type = 'EXTERNAL_CLEARING';" | load | python3 -c '
import base64, hashlib, hmac, os, sys

key = base64.b64decode(os.environ["ACCOUNT_LOOKUP_KEY_B64"])
accounts = {}
for line in sys.stdin:
    account, ref = line.split()
    digest = hmac.new(key, bytes.fromhex(ref), hashlib.sha256).hexdigest()
    if accounts.setdefault(int(account), digest) != digest:
        sys.exit("같은 재원 계좌에 서로 다른 PG 검색번호가 있어 검증을 중단합니다.")
if not accounts:
    sys.exit("PG 재원 계좌 연결이 없습니다.")
for account, digest in accounts.items():
    print(f"UPDATE bank_core_db.core_account SET account_number_hmac = 0x{digest} WHERE account_id = {account};")
' | load
fi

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

if [[ -n "$mode" ]]; then
    port=$(docker port "$container" 3306/tcp | cut -d: -f2)
    export BANK_DATASOURCE_USERNAME=root PG_DATASOURCE_USERNAME=root PLATFORM_DATASOURCE_USERNAME=root
    export BANK_MYSQL_ROOT_PASSWORD=$MYSQL_ROOT_PASSWORD PG_MYSQL_ROOT_PASSWORD=$MYSQL_ROOT_PASSWORD
    export PLATFORM_MYSQL_ROOT_PASSWORD=$MYSQL_ROOT_PASSWORD
    export BANK_DATASOURCE_URL="jdbc:mysql://127.0.0.1:$port/bank_core_db"
    export PG_DATASOURCE_URL="jdbc:mysql://127.0.0.1:$port/pg_db"
    export PLATFORM_DATASOURCE_URL="jdbc:mysql://127.0.0.1:$port/platform_db"
    export WOORIDURI_REFUND_ISOLATED_DB=true WOORIDURI_ENCRYPTED_PG_IMPORT_TEST=true
    if [[ "$mode" == --core-tests ]]; then
        ./gradlew test --rerun-tasks --tests 'com.woori.wooriduri.corebank.*'
        exit
    fi
    if [[ "$mode" == --refund-flow ]]; then
        ./gradlew test --rerun-tasks --tests '*ExternalRefundMockDataIntegrationTest.verifiesThreeRefundPathsWithSourceDatabases'
        exit
    fi
    if [[ "$mode" == --paid-cancel-flow ]]; then
        ./gradlew test --rerun-tasks --tests '*ExternalRefundMockDataIntegrationTest.rejectsCancellationAfterEitherRecipientWasPaid'
        exit
    fi
    # 입금 건수를 검사하는 다른 테스트와 DB 상태가 섞이지 않도록 전체 지급 흐름은 별도로 실행한다.
    if [[ "$mode" == --settlement-flow ]]; then
        ./gradlew test --rerun-tasks --tests '*ExternalRefundMockDataIntegrationTest.settlesPaymentWithEncryptedBankAccounts'
        exit
    fi
    ./gradlew test --rerun-tasks --tests '*ExternalRefundMockDataIntegrationTest.importsPgRemittanceWithEncryptedBankAccounts' \
        --tests '*ExternalRefundMockDataIntegrationTest.hidesEncryptedAccountNumberInAccountQuery'
fi
