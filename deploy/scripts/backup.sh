#!/usr/bin/env bash
# 백업 스크립트 (S17 만들 것 6, infra.md 9.6 '백업', D15, 결정 제안서 004 '백업과 복구').
#
# systemd 타이머(deploy/systemd/studybot-backup.timer)가 매일 04시(Asia/Seoul)에 부른다. root로 돈다(docker를 다룬다).
#
#  pg_dump(백업 전용 계정, studybot 스키마) → age 암호화(서버에는 공개키만) → Cloudflare R2 업로드(백업 버킷 하나로 좁힌 키)
#
# - pg_dump는 postgres:17 이미지(다이제스트 고정)로 돌린다. 호스트에는 docker·age·curl만 있으면 된다
#   (사람이 정함, 2026-12-04 S17 세션 "pg_dump는 컨테이너, 나머지는 호스트").
# - 평문 덤프는 디스크에 쓰지 않는다. pg_dump 출력을 파이프로 바로 암호화한다.
# - 업로드는 curl의 S3 서명(--aws-sigv4)으로 한다. 키는 명령 인자에 넣지 않고 curl 설정(-K -)으로 넘긴다.
# - 30일 지난 백업은 R2 수명 주기 규칙이 지운다(사람이 설정, H-07). 이 스크립트는 올리기만 하고 지우지 않는다.
#   R2 토큰에는 '쓰기만' 권한이 없지만(Object Read & Write가 최소), 버킷 잠금(29일)이 그동안 지우기·덮어쓰기를 막는다
#   (사람이 정함, 2026-12-05 "잠금 29일 + 수명 주기 30일"). deploy/README.md 'R2'.
#   그래서 첫 업로드가 저장됐는데 응답만 잃으면 curl이 다시 보낸 업로드는 덮어쓰기라 409로 막힌다.
#   'R2 업로드' 실패 알림이 와도 그 시각의 객체가 있을 수 있다(README 'R2'의 '업로드 실패 알림이 왔는데 백업이 있을 때').
# - 성공·실패를 운영 채널에 알린다 (9.9).
#
# 복구는 docs/ops/runbooks/restore.md.
set -eEuo pipefail
umask 077

SCRIPT_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# shellcheck source=deploy/scripts/notify.sh
. "$SCRIPT_DIR/notify.sh"

PG_IMAGE=${STUDYBOT_BACKUP_PG_IMAGE:-postgres:17.12-trixie@sha256:97fb53376be3e4fb1a8a61421daa69dcc3bf2fa39bda3259f5245f9a455af1a9}
STATE_DIR=${STUDYBOT_STATE_DIR:-/var/lib/studybot}
CA_FILE=${BACKUP_PGSSLROOTCERT:-/etc/studybot/secrets/supabase-ca.crt}
SSL_MODE=${BACKUP_PGSSLMODE:-verify-full}
# 이보다 작은 결과는 백업이 아니라 오류로 본다(빈 덤프를 성공으로 알리지 않게).
MIN_BYTES=${STUDYBOT_BACKUP_MIN_BYTES:-1024}

stage="시작"
work=""

log() {
  printf 'backup: %s\n' "$*" >&2
}

notified=""

on_error() {
  # 오류(ERR)와 종료 신호가 함께 와도 한 번만 알린다.
  if [ -n "$notified" ]; then
    return
  fi
  notified=1
  notify_ops "❌ 백업 실패 (${stage}). 서버에서 journalctl -u studybot-backup 로 확인하세요"
}

# systemd가 시간 제한(TimeoutStartSec)이나 stop으로 끝낼 때는 SIGTERM이 오고 ERR trap이 돌지 않는다.
# 그때도 실패를 알린다 (9.6 '백업' 실패 → 운영 채널).
on_signal() {
  stage="${stage}, 중단됨(시간 초과나 종료 신호)"
  on_error
  exit 143
}

cleanup() {
  if [ -n "$work" ]; then
    rm -rf "$work"
  fi
}

trap on_error ERR
trap on_signal TERM INT
trap cleanup EXIT

require() {
  local name
  for name in "$@"; do
    if [ -z "${!name:-}" ]; then
      log "$name 값이 없어요 (/etc/studybot/backup.env)"
      return 1
    fi
  done
}

# 강제로 끝난 백업(서버가 꺼짐, SIGKILL)은 cleanup이 돌지 않아 암호화한 파일을 남긴다. 다음 백업이 지운다.
# 백업은 한 시간 안에 끝나서(studybot-backup.service의 TimeoutStartSec) 두 시간이 지난 것은 도는 중이 아니다.
# 이 이름의 폴더에서 backup.dump.age만 지우고, 다른 것이 들어 있는 폴더는 그대로 둔다. 찾거나 지우지 못해도 백업은 계속한다.
remove_leftovers() {
  local dir
  while IFS= read -r dir; do
    if rm -f "$dir/backup.dump.age" && rmdir "$dir" 2>/dev/null; then
      log "지난 백업이 남긴 파일을 지웠어요: $dir"
    else
      log "지난 백업이 남긴 폴더를 지우지 못했어요: $dir"
    fi
  done < <(find "$STATE_DIR" -mindepth 1 -maxdepth 1 -type d -name 'backup.??????' -mmin +120 || true)
}

main() {
  stage="설정 확인"
  require BACKUP_PGHOST BACKUP_PGUSER BACKUP_PGPASSWORD BACKUP_AGE_RECIPIENTS_FILE \
    R2_ENDPOINT R2_BUCKET R2_ACCESS_KEY_ID R2_SECRET_ACCESS_KEY
  if [ ! -r "$BACKUP_AGE_RECIPIENTS_FILE" ]; then
    log "age 공개키 파일을 읽을 수 없어요: $BACKUP_AGE_RECIPIENTS_FILE"
    return 1
  fi

  mkdir -p "$STATE_DIR"
  remove_leftovers
  work=$(mktemp -d "$STATE_DIR/backup.XXXXXX")
  local timestamp key out size sha
  timestamp=$(date -u +%Y%m%dT%H%M%SZ)
  key="studybot/${timestamp:0:4}/${timestamp:4:2}/studybot-$timestamp.dump.age"
  out=$work/backup.dump.age

  stage="pg_dump·암호화"
  # 비밀번호는 -e PGPASSWORD(값 없이 이름만)로 넘겨 명령 인자에 드러나지 않게 한다.
  # --no-owner --no-privileges: 복구할 때 마이그레이션 계정이 객체를 다시 소유하고, 권한은 기본 권한(deploy/db/roles.sql)이 준다.
  PGPASSWORD=$BACKUP_PGPASSWORD docker run --rm --pull missing \
    --user 999:999 --read-only --cap-drop ALL --security-opt no-new-privileges:true \
    -e PGPASSWORD \
    -e PGHOST="$BACKUP_PGHOST" -e PGPORT="${BACKUP_PGPORT:-5432}" -e PGDATABASE="${BACKUP_PGDATABASE:-postgres}" \
    -e PGUSER="$BACKUP_PGUSER" -e PGSSLMODE="$SSL_MODE" -e PGSSLROOTCERT=/run/secrets/supabase-ca.crt \
    -v "$CA_FILE:/run/secrets/supabase-ca.crt:ro" \
    "$PG_IMAGE" \
    pg_dump --format=custom --schema=studybot --no-owner --no-privileges \
    | age --encrypt --recipients-file "$BACKUP_AGE_RECIPIENTS_FILE" --output "$out"

  size=$(stat -c %s "$out")
  if [ "$size" -lt "$MIN_BYTES" ]; then
    log "백업 파일이 너무 작아요(${size}바이트)"
    return 1
  fi

  stage="R2 업로드"
  sha=$(sha256sum "$out" | cut -d ' ' -f 1)
  printf 'user = "%s:%s"\n' "$R2_ACCESS_KEY_ID" "$R2_SECRET_ACCESS_KEY" \
    | curl -fsS --max-time 900 --retry 3 --retry-all-errors -K - \
      --aws-sigv4 "aws:amz:auto:s3" -H "x-amz-content-sha256: $sha" \
      -T "$out" "${R2_ENDPOINT%/}/$R2_BUCKET/$key" -o /dev/null

  stage="완료"
  notify_ops "✅ 백업 성공: $key ($((size / 1024)) KiB)"
}

main "$@"
