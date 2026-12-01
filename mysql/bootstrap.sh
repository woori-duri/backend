#!/usr/bin/env bash
# 담당자: 최종관 / 날짜: 2026-12-01
# 기능: 비공개 SQL 파일을 새 볼륨을 초기화하는 MySQL 사용자에게만 읽을 수 있게 준비합니다.
set -euo pipefail

if [[ ! -d /var/lib/mysql/mysql ]]; then
    # 원본 파일의 권한은 그대로 둔다. MySQL이 읽을 복사본은 컨테이너의 임시 파일시스템에 둔다.
    install -d -m 0700 -o mysql -g mysql /run/wooriduri-final-mock
    export WOORIDURI_FINAL_MOCK_PATH=/run/wooriduri-final-mock

    # 이미지가 초기화 스크립트를 source하도록 실행 권한 없이 복사한다.
    for init_file in /wooriduri-init-source/*; do
        install -m 0400 -o mysql -g mysql "$init_file" /docker-entrypoint-initdb.d/
    done

    # 같은 초기화 래퍼로 필요한 파일 목록을 얻고, 이 서비스에 필요한 파일만 복사한다.
    stage_mock_sql() {
        install -m 0400 -o mysql -g mysql "/wooriduri-final-mock/$1" "$WOORIDURI_FINAL_MOCK_PATH/"
    }
    WOORIDURI_STAGE_MOCK_FILES=true source /wooriduri-init-source/00-final-mock.sh
fi

exec /usr/local/bin/docker-entrypoint.sh "$@"
