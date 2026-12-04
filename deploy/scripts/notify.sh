#!/usr/bin/env bash
# 운영 채널 알림 (S17, infra.md 9.9 '운영용 디스코드 채널로 알림: 배포·백업 결과').
# deploy.sh·backup.sh가 source 한다. 혼자 실행하지 않는다.
#
# - 주소는 OPS_DISCORD_WEBHOOK_URL(서버 /etc/studybot/ops.env)에서 읽는다. 없으면 로그에만 남긴다.
# - 주소는 비밀이라 명령 인자에 넣지 않고 curl 설정(-K -, 표준 입력)으로 넘긴다. 다른 사용자가 ps로 보지 못하게 한다.
# - 멘션은 막는다(allowed_mentions 비움, security.md 9.7과 같은 방식).
# - 알림이 실패해도 부른 스크립트를 멈추지 않는다.

# JSON 문자열 안에 넣을 수 있게 바꾼다. 메시지는 이 스크립트들이 만든 글뿐이다.
json_escape() {
  local s=$1
  s=${s//\\/\\\\}
  s=${s//\"/\\\"}
  s=${s//$'\n'/\\n}
  s=${s//$'\r'/}
  s=${s//$'\t'/ }
  printf '%s' "$s"
}

notify_ops() {
  local message=$1 payload
  printf 'notify: %s\n' "$message" >&2
  if [ -z "${OPS_DISCORD_WEBHOOK_URL:-}" ]; then
    printf 'notify: OPS_DISCORD_WEBHOOK_URL이 없어 운영 채널에는 보내지 않았어요\n' >&2
    return 0
  fi
  payload=$(printf '{"content":"%s","allowed_mentions":{"parse":[]}}' "$(json_escape "[studybot] $message")")
  if ! printf 'url = "%s"\n' "$OPS_DISCORD_WEBHOOK_URL" \
    | curl -fsS --max-time 10 --retry 2 -K - -H 'Content-Type: application/json' --data-binary "$payload" -o /dev/null; then
    printf 'notify: 운영 채널에 보내지 못했어요\n' >&2
  fi
  return 0
}
