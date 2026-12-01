#!/usr/bin/env bash
# 담당자: 최종관 / 날짜: 2026-12-01
# 기능: 새 MySQL 볼륨에 팀이 제공한 최종 스키마와 목데이터를 순서대로 적재합니다.
# MySQL 이미지가 이 스크립트를 source하여 초기화 전용 함수를 제공합니다.
for final_mock_file in 01_schema_platform_db.sql 02_seed_platform_db.sql 03_source_platform_trades.sql; do
    if [[ ${WOORIDURI_STAGE_MOCK_FILES:-false} == true ]]; then
        stage_mock_sql "$final_mock_file"
    else
        docker_process_sql < "${WOORIDURI_FINAL_MOCK_PATH:-/wooriduri-final-mock}/$final_mock_file"
    fi
done
unset final_mock_file
