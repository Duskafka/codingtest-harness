#!/usr/bin/env bash
# Compose 구성 검사 (S17 수용 기준 '`docker compose config`가 통과하고, 어떤 서비스도 호스트 포트를 공개하지 않는다').
#
# CI image 잡이 돌린다. 손으로도 돌릴 수 있다: deploy/scripts/check-compose.sh (레포 루트에서, docker·jq 필요)
#
# 서버의 env 파일 대신 레포의 예시 파일(deploy/env/*.example)로 구성을 펼쳐 보고, 아래를 막는다(infra.md 9.6 '컨테이너').
# - 호스트 포트 공개(ports)
# - docker.sock 마운트
# - 호스트 네트워크, privileged
# - journald가 아닌 곳에 로그를 남기는 것. 로그를 30일 안에 지우는 설정(systemd/journald-studybot.conf)이 닿지 않는다 (security.md 9.8)
# - web의 /tmp 크기를 정하지 않거나 mem_limit의 절반을 넘게 정하는 것. tmpfs는 컨테이너 메모리로 세어서, 큰 요청 본문이 몰리면 mem_limit을 넘겨
#   컨테이너가 죽는다
# - 프로세스 수를 정하지 않는 것. 한 컨테이너가 프로세스를 끝없이 만들면 서버 전체가 새 프로세스를 띄우지 못한다
set -euo pipefail

ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

for name in app tunnel; do
  cp "$ROOT/deploy/env/$name.env.example" "$work/$name.env"
done

# 이미지 값은 배포 스크립트가 넘기는 것과 같은 모양(다이제스트 고정)의 자리 표시다.
placeholder=sha256:0000000000000000000000000000000000000000000000000000000000000000
config=$(STUDYBOT_ETC=$work \
  STUDYBOT_APP_IMAGE=ghcr.io/duskafka/studybot@$placeholder \
  STUDYBOT_WEB_IMAGE=ghcr.io/duskafka/studybot-web@$placeholder \
  docker compose -f "$ROOT/deploy/compose.yaml" config --format json)

failed=0
check() {
  local description=$1 filter=$2 found
  found=$(jq -r "$filter" <<<"$config")
  if [ -n "$found" ]; then
    printf 'check-compose: %s: %s\n' "$description" "$found" >&2
    failed=1
  fi
}

check "호스트 포트를 공개하는 서비스" '.services | to_entries[] | select((.value.ports // []) | length > 0) | .key'
check "docker.sock을 마운트하는 서비스" '.services | to_entries[] | select([.value.volumes[]?.source // ""] | any(test("docker\\.sock"))) | .key'
check "호스트 네트워크를 쓰는 서비스" '.services | to_entries[] | select(.value.network_mode == "host") | .key'
check "privileged 서비스" '.services | to_entries[] | select(.value.privileged == true) | .key'
check "로그를 journald에 남기지 않는 서비스" '.services | to_entries[] | select(.value.logging.driver != "journald") | .key'
# 크기는 MB(예: size=32m)로 적고, mem_limit의 절반까지만 받는다. 나머지는 Nginx가 쓴다.
# size=0은 제한이 없다는 뜻이라 받지 않는다. mem_limit이 없어도 걸린다.
check "/tmp(tmpfs) 크기를 정하지 않았거나 mem_limit의 절반을 넘는 서비스" '.services | to_entries[] | select(.key == "web")
  | select((.value.mem_limit // "0" | tonumber)
      < 2 * 1048576 * ([.value.tmpfs[]? | capture("^/tmp:(.*,)?size=(?<mb>[1-9][0-9]*)m(,|$)").mb | tonumber] | first // infinite)) | .key'

check "프로세스 수(pids_limit)를 정하지 않은 서비스" '.services | to_entries[] | select((.value.pids_limit // 0) <= 0) | .key'

if [ "$failed" -ne 0 ]; then
  exit 1
fi
printf 'check-compose: 통과 (서비스 %s개, 호스트 포트·docker.sock 없음, 로그는 journald, web /tmp 크기와 프로세스 수 제한 있음)\n' "$(jq '.services | length' <<<"$config")"
