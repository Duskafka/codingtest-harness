#!/usr/bin/env bash
# 배포 타이머 스크립트 (S17 만들 것 5, infra.md 9.2 '풀 방식', D14).
#
# systemd 타이머(deploy/systemd/studybot-deploy.timer)가 1분마다 부른다. root로 돈다(docker를 다룬다).
#
#  1. GHCR에서 app·web 이미지의 prod 태그를 받는다. 패키지는 공개라 로그인하지 않는다 (사람이 정함, 2026-12-04 S17 세션).
#  2. 두 이미지의 커밋 라벨(org.opencontainers.image.revision)이 같은지 본다. CI가 prod 태그를 하나씩 옮기는 사이라면
#     짝이 맞지 않으니 다음 번에 다시 본다. 라벨이 없는 이미지는 배포하지 않는다.
#  3. 지금 도는 짝(images.env)과 같으면 아무것도 하지 않는다.
#  4. 다르면 두 이미지를 이 레포의 master CI가 서명했는지 확인한다. 라벨은 누구나 붙일 수 있어 출처를 알려 주지 않는다. 확인하지 못하면 배포하지
#     않고 다음 번에 다시 확인한다 (사람이 정함 2026-12-27 "여덟가지를 추천대로 해").
#  5. 새 짝(다이제스트로 고정)으로 app·web 컨테이너를 다시 만들고, web 안에서 /actuator/health를 확인한다.
#     Nginx를 거쳐 확인하니 Nginx와 Spring이 함께 확인된다.
#  6. 실패하면 직전 짝으로 되돌리고 다시 확인한다. 같은 짝을 1분마다 다시 시도하지 않게 실패한 짝을 적어 둔다.
#  7. 결과를 운영 채널에 알린다 (9.9).
#
# 수동 롤백은 GHCR에서 이전 이미지에 prod 태그를 다시 붙이면 된다(9.2, 명령은 deploy/README.md '롤백'). 그 짝이 실패 기록에 있으면 images.failed.env를 지운다.
# 블루-그린 무중단 배포는 하지 않는다(P4). 컨테이너를 바꾸는 수십 초 동안의 요청은 실패할 수 있다(9.2 '배포 중 웹훅').
set -euo pipefail

SCRIPT_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# shellcheck source=deploy/scripts/notify.sh
. "$SCRIPT_DIR/notify.sh"

COMPOSE_FILE=${STUDYBOT_COMPOSE_FILE:-$SCRIPT_DIR/../compose.yaml}
STATE_DIR=${STUDYBOT_STATE_DIR:-/var/lib/studybot}
APP_REPO=${STUDYBOT_APP_IMAGE_REPO:-ghcr.io/duskafka/studybot}
WEB_REPO=${STUDYBOT_WEB_IMAGE_REPO:-ghcr.io/duskafka/studybot-web}
DEPLOY_TAG=${STUDYBOT_DEPLOY_TAG:-prod}
HEALTH_TIMEOUT_SECONDS=${STUDYBOT_HEALTH_TIMEOUT_SECONDS:-180}
HEALTH_INTERVAL_SECONDS=${STUDYBOT_HEALTH_INTERVAL_SECONDS:-5}
# 서명을 확인하는 도구. CI가 서명에 쓰는 것과 같은 이미지라 올릴 때 .github/workflows/ci.yml의 COSIGN_IMAGE와 함께 바꾼다.
COSIGN_IMAGE=gcr.io/projectsigstore/cosign:v3.1.7@sha256:14c59b6bf8c81a92558aef3628978860e0ca4997797cff8d1bb363d61266134d
# 키 없는 서명의 서명자: 이 레포의 master에서 돈 ci.yml. 다른 브랜치나 다른 워크플로에서 만든 서명은 맞지 않는다.
SIGNER_IDENTITY=https://github.com/Duskafka/codingtest-harness/.github/workflows/ci.yml@refs/heads/master
SIGNER_ISSUER=https://token.actions.githubusercontent.com
IMAGE_SOURCE_LABEL=org.opencontainers.image.source=https://github.com/Duskafka/codingtest-harness

CURRENT=$STATE_DIR/images.env
PREVIOUS=$STATE_DIR/images.previous.env
FAILED=$STATE_DIR/images.failed.env
CANDIDATE=$STATE_DIR/images.candidate.env
# 서명을 확인하지 못했다고 이미 알린 짝. 1분마다 같은 알림을 보내지 않게 적어 둔다.
UNVERIFIED=$STATE_DIR/images.unverified.env

log() {
  printf 'deploy: %s\n' "$*" >&2
}

compose() {
  local env_file=$1
  shift
  docker compose --env-file "$env_file" -f "$COMPOSE_FILE" "$@"
}

# 받아 둔 태그의 다이제스트 참조(저장소@sha256:…)
digest_ref() {
  local repo=$1 ref
  while IFS= read -r ref; do
    case $ref in
      "$repo@sha256:"*)
        printf '%s' "$ref"
        return 0
        ;;
    esac
  done < <(docker image inspect --format '{{range .RepoDigests}}{{println .}}{{end}}' "$repo:$DEPLOY_TAG")
  return 1
}

revision_of() {
  docker image inspect --format '{{index .Config.Labels "org.opencontainers.image.revision"}}' "$1"
}

# 주어진 이미지(다이제스트 참조)를 모두 master CI가 서명했는지. 하나라도 아니거나 확인하지 못하면 실패한다.
# 서명은 이미지와 같은 저장소에 있고, 서명자를 확인할 공개 정보는 Sigstore에서 받는다. 비밀값은 쓰지 않는다.
signed_by_ci() {
  docker run --rm --pull missing \
    --read-only --tmpfs /tmp --cap-drop ALL --security-opt no-new-privileges:true \
    -e HOME=/tmp -e TUF_ROOT=/tmp/sigstore \
    "$COSIGN_IMAGE" verify \
    --certificate-oidc-issuer "$SIGNER_ISSUER" --certificate-identity "$SIGNER_IDENTITY" \
    "$@" >/dev/null
}

read_value() {
  local file=$1 key=$2
  if [ -f "$file" ]; then
    sed -n "s/^$key=//p" "$file"
  fi
}

write_pair() {
  local file=$1 app=$2 web=$3
  printf 'STUDYBOT_APP_IMAGE=%s\nSTUDYBOT_WEB_IMAGE=%s\n' "$app" "$web" > "$file.tmp"
  mv "$file.tmp" "$file"
}

same_pair() {
  local file=$1 app=$2 web=$3
  [ "$app" = "$(read_value "$file" STUDYBOT_APP_IMAGE)" ] && [ "$web" = "$(read_value "$file" STUDYBOT_WEB_IMAGE)" ]
}

healthy() {
  local env_file=$1 deadline=$((SECONDS + HEALTH_TIMEOUT_SECONDS)) body
  while [ "$SECONDS" -lt "$deadline" ]; do
    # 응답을 다 받은 뒤 본다. 파이프로 grep -q에 넘기면 pipefail 아래에서 성공도 실패로 나올 수 있다(shellcheck SC2337).
    body=$(compose "$env_file" exec -T web wget -q -O - http://127.0.0.1:8080/actuator/health 2>/dev/null || true)
    case $body in
      *'"status":"UP"'*) return 0 ;;
    esac
    sleep "$HEALTH_INTERVAL_SECONDS"
  done
  return 1
}

start_and_check() {
  local env_file=$1
  compose "$env_file" up -d --no-build --remove-orphans && healthy "$env_file"
}

main() {
  mkdir -p "$STATE_DIR"
  exec 9>"$STATE_DIR/deploy.lock"
  if ! flock -n 9; then
    log "이전 실행이 아직 끝나지 않아 이번은 건너뛰어요"
    return 0
  fi

  docker pull -q "$APP_REPO:$DEPLOY_TAG" >/dev/null
  docker pull -q "$WEB_REPO:$DEPLOY_TAG" >/dev/null

  local app web app_rev web_rev
  app=$(digest_ref "$APP_REPO")
  web=$(digest_ref "$WEB_REPO")
  app_rev=$(revision_of "$app")
  web_rev=$(revision_of "$web")
  if [ -z "$app_rev" ] || [ "$app_rev" != "$web_rev" ]; then
    log "app(${app_rev:-라벨 없음})과 web(${web_rev:-라벨 없음})의 커밋이 달라요. 다음에 다시 봐요"
    return 0
  fi

  if same_pair "$CURRENT" "$app" "$web"; then
    return 0
  fi
  if same_pair "$FAILED" "$app" "$web"; then
    log "커밋 ${app_rev:0:12}는 이미 배포에 실패했어요. prod 태그가 바뀔 때까지 다시 시도하지 않아요"
    return 0
  fi

  if ! signed_by_ci "$app" "$web"; then
    log "커밋 라벨 ${app_rev:0:12}: master CI의 서명을 확인하지 못했어요. 배포하지 않고 다음에 다시 확인해요"
    if ! same_pair "$UNVERIFIED" "$app" "$web"; then
      write_pair "$UNVERIFIED" "$app" "$web"
      notify_ops "🚨 커밋 라벨 ${app_rev:0:12}: CI의 서명을 확인하지 못해 배포하지 않았어요. 도는 버전은 건드리지 않았어요. 배포 성공 알림이 곧 오지 않으면 누가 prod 태그를 옮겼는지 확인하세요"
    fi
    return 0
  fi
  rm -f "$UNVERIFIED"

  write_pair "$CANDIDATE" "$app" "$web"
  log "커밋 ${app_rev:0:12} 배포를 시작해요"
  if start_and_check "$CANDIDATE"; then
    if [ -f "$CURRENT" ]; then
      cp "$CURRENT" "$PREVIOUS"
    fi
    mv "$CANDIDATE" "$CURRENT"
    rm -f "$FAILED"
    # 쓰지 않는 우리 이미지 중 오래된 것만 지운다. 되돌릴 때 필요하면 GHCR에서 다시 받는다.
    docker image prune -af --filter "label=$IMAGE_SOURCE_LABEL" --filter "until=168h" >/dev/null 2>&1 || true
    notify_ops "✅ 배포 성공: 커밋 ${app_rev:0:12}"
    return 0
  fi

  mv "$CANDIDATE" "$FAILED"
  if [ ! -f "$CURRENT" ]; then
    notify_ops "❌ 배포 실패: 커밋 ${app_rev:0:12}. 되돌릴 직전 버전이 없어요(첫 배포). 서버에서 컨테이너 로그를 확인하세요"
    return 1
  fi
  local current_rev
  current_rev=$(revision_of "$(read_value "$CURRENT" STUDYBOT_APP_IMAGE)" 2>/dev/null || true)
  if start_and_check "$CURRENT"; then
    notify_ops "⚠️ 배포 실패: 커밋 ${app_rev:0:12}. 직전 버전(${current_rev:0:12})으로 되돌렸어요"
  else
    notify_ops "🚨 배포 실패: 커밋 ${app_rev:0:12}. 직전 버전(${current_rev:0:12})으로 되돌리기도 실패했어요. 바로 확인하세요"
  fi
  return 1
}

main "$@"
