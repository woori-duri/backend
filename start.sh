#!/bin/bash

# 환경변수 불러오기
set -a
source .env
set +a

# Docker DB 컨테이너 실행
docker compose --env-file .env -f mysql/docker-compose.yml up -d || exit 1

# 백엔드 서버 실행
./gradlew bootRun