#!/usr/bin/env bash
# 담당자: 최종관 / 날짜: 2026-12-01
# 기능: 최종 은행 스키마를 적재한 뒤 계정계 요청 이력 등 앱 전용 변경을 적용합니다.
for migration in /wooriduri-migrations/*.sql; do
    docker_process_sql < "$migration"
done
unset migration
