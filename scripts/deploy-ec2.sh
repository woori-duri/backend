#!/usr/bin/env bash
# 담당자: 김다윤
# 날짜: 2026-12-07
# 기능: 테스트한 main 커밋을 API·지표 포트와 함께 EC2에 배포하고 기동 실패 시 이전 컨테이너를 복구합니다.
set -euo pipefail
for dependency in docker curl git runuser flock; do
    command -v "$dependency" >/dev/null
done

revision=${1:?Commit SHA required}
[[ "$revision" =~ ^[0-9a-f]{40}$ ]] || exit 2
cd /home/ssm-user/apps/backend
exec 9>/var/lock/wooriduri-deploy.lock
flock -n 9 || { echo 'Another deployment is running'; exit 1; }
test -f .env
test -f /home/ssm-user/.ssh/wooriduri-github.conf
test -z "$(runuser -u ssm-user -- git status --porcelain)"
test "$(runuser -u ssm-user -- git branch --show-current)" = main
runuser -u ssm-user -- env GIT_SSH_COMMAND='ssh -F /home/ssm-user/.ssh/wooriduri-github.conf -o BatchMode=yes' git fetch origin main
runuser -u ssm-user -- git merge-base --is-ancestor "$revision" origin/main
runuser -u ssm-user -- git merge --ff-only "$revision"
test "$(runuser -u ssm-user -- git rev-parse HEAD)" = "$revision"

image="wooriduri-spring:$revision"
docker build -t "$image" .
# Keep the current container until the replacement passes the startup check.
if docker container inspect wooriduri-spring-rollback >/dev/null 2>&1; then
    echo 'Rollback container already exists; inspect it before retrying'
    exit 1
fi
docker container inspect wooriduri-spring >/dev/null
docker stop wooriduri-spring
docker rename wooriduri-spring wooriduri-spring-rollback
rollback() {
    docker rm -f wooriduri-spring >/dev/null 2>&1 || true
    docker rename wooriduri-spring-rollback wooriduri-spring
    docker start wooriduri-spring >/dev/null
    echo 'Deployment failed; previous container restored'
}
trap rollback ERR
docker run -d --name wooriduri-spring --restart unless-stopped \
    --network bridge -p 8080:8080 -p 8081:8081 --env-file .env \
    -e MANAGEMENT_SERVER_ADDRESS=0.0.0.0 "$image" >/dev/null
ready=false
for attempt in {1..60}; do
    # This protected endpoint returns 401 for an unauthenticated request.
    status=$(curl --max-time 3 -s -o /dev/null -w '%{http_code}' \
        http://127.0.0.1:8080/api/auth/me || true)
    if [ "$status" = 401 ] && [ "$(docker inspect -f '{{.State.Running}}' wooriduri-spring)" = true ]; then
        ready=true
        break
    fi
    sleep 3
done
if [ "$ready" != true ]; then
    false
fi
trap - ERR
docker rm wooriduri-spring-rollback >/dev/null
echo "Deployment completed: $revision"
