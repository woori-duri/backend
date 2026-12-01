
## 최종 목데이터로 로컬 MySQL 실행

1. 팀이 제공한 최종 SQL 폴더의 절대 경로를 `WOORIDURI_FINAL_SQL_DIR`로 지정합니다.
2. 기존 볼륨과 분리하려면 새 Compose 프로젝트 이름으로 실행합니다.
   기존 로컬 DB 또는 SSH 터널이 같은 포트를 사용 중이면, 아래 격리 검증을 사용합니다.
3. 앱에서 PG 명세와 송금을 수집할 때는 목데이터와 함께 전달받은 `ACCOUNT_LOOKUP_KEY_B64`를 앱 환경변수로 설정합니다.

```bash
docker compose --env-file .env -f mysql/docker-compose.yml -p wooriduri-final-local up -d
```

새 볼륨에서 최종 스키마와 시드가 먼저 적재됩니다. 은행은 `mysql/migrations`의
앱 전용 마이그레이션을 적용하고, PG와 플랫폼은 각각 환불 회신 수신함을 추가합니다.

### 격리된 MySQL 통합 검증

```bash
bash scripts/verify-encrypted-mock-data.sh "$WOORIDURI_FINAL_SQL_DIR"
bash scripts/verify-encrypted-mock-data.sh "$WOORIDURI_FINAL_SQL_DIR" --pg-import
bash scripts/verify-encrypted-mock-data.sh "$WOORIDURI_FINAL_SQL_DIR" --settlement-flow
bash scripts/verify-encrypted-mock-data.sh "$WOORIDURI_FINAL_SQL_DIR" --refund-flow
bash scripts/verify-encrypted-mock-data.sh "$WOORIDURI_FINAL_SQL_DIR" --core-tests
```

각 실행은 새 컨테이너를 만들고 종료 시 해당 컨테이너를 제거합니다. 앱 검증 모드에는 팀의
계좌 검색 키가 필요합니다. 키 전달 전에 기능을 확인하려면
`WOORIDURI_VERIFY_TEMP_LOOKUP_KEY=true`를 지정합니다. 이 모드는 임시 DB의 재원 계좌와
외부 상대계정 검색값을 임시 키로 맞춘 뒤 서비스 흐름을 검증합니다.
