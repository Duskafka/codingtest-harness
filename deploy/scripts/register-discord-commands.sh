#!/usr/bin/env bash
# 디스코드 명령 등록 (S30, 5.15, 결정 제안서 023). 명령 정의(deploy/discord/commands.json)를 디스코드에 올린다.
# 처음 켤 때와 정의가 바뀐 버전을 배포한 뒤에 사람이 자기 PC에서 돌린다. 앱은 명령을 등록하지 않는다. 순서는 deploy/README.md의 S30 절에 있다.
#
# - 등록해 둔 명령을 정의로 통째로 바꾼다. 그래서 정의에서 뺀 명령은 없어진다. 여러 번 돌려도 된다.
# - 봇 토큰이 필요 없다. client secret으로 명령 등록만 되는 토큰(applications.commands.update)을 받아 한 번 쓰고 버린다.
# - client secret은 돌릴 때 물어본다(화면에 보이지 않음). DISCORD_CLIENT_SECRET 환경 변수가 있으면 묻지 않고 그것을 쓴다.
#   명령 인자에 넣지 않고 curl 설정(-K -, 표준 입력)으로 넘긴다. 다른 사용자가 ps로 보지 못하게 한다 (notify.sh와 같은 방식).
set -euo pipefail

SCRIPT_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
COMMANDS_FILE=$SCRIPT_DIR/../discord/commands.json
# 테스트가 흉내 낸 서버로 바꿀 때만 준다.
API=${STUDYBOT_DISCORD_API_BASE_URL:-https://discord.com/api}

usage() {
  cat >&2 <<'USAGE'
쓰는 법: register-discord-commands.sh [--clear] <애플리케이션 ID> [서버 ID]
  서버 ID를 주면 그 디스코드 서버에만 등록해요(바로 반영, 개발·확인용). 없으면 전역으로 등록해요(운영).
  --clear를 주면 등록하지 않고, 그 자리에 등록해 둔 명령을 모두 지워요.
USAGE
  exit 2
}

fail() {
  printf 'register-discord-commands: %s\n' "$*" >&2
  exit 1
}

# 요청을 보내고 응답의 상태 코드를 status에, 본문을 body에 담는다. 첫 인자는 비밀이 든 curl 설정 한 줄이다.
request() {
  local secret_config=$1 response
  shift
  if ! response=$(printf '%s\n' "$secret_config" | curl -sS --max-time 20 -K - -w '\n%{http_code}' "$@"); then
    fail '디스코드에 요청하지 못했어요. 네트워크를 확인하고 다시 돌려 주세요.'
  fi
  status=${response##*$'\n'}
  body=${response%$'\n'*}
}

clear=no
if [ "${1:-}" = --clear ]; then
  clear=yes
  shift
fi
if [ $# -lt 1 ] || [ $# -gt 2 ]; then
  usage
fi
for id in "$@"; do
  if ! [[ $id =~ ^[0-9]+$ ]]; then
    usage
  fi
done
application_id=$1
server_id=${2:-}

client_secret=${DISCORD_CLIENT_SECRET:-}
if [ -z "$client_secret" ] && [ -t 0 ]; then
  read -rsp 'client secret(화면에 보이지 않아요): ' client_secret
  printf '\n' >&2
fi
# 따옴표나 줄바꿈이 섞이면 curl 설정에 다른 줄이 끼어들 수 있다
if ! [[ $client_secret =~ ^[A-Za-z0-9_-]+$ ]]; then
  fail 'client secret이 없거나 모양이 달라요. 디스코드 개발자 포털에서 다시 복사해 주세요.'
fi

request "user = \"$application_id:$client_secret\"" \
  --data-urlencode 'grant_type=client_credentials' \
  --data-urlencode 'scope=applications.commands.update' \
  "$API/oauth2/token"
if [ "$status" != 200 ]; then
  fail "토큰을 받지 못했어요 (HTTP $status). 애플리케이션 ID와 client secret을 확인해 주세요. 디스코드의 답: $body"
fi
access_token=$(printf '%s\n' "$body" | sed -n 's/.*"access_token"[[:space:]]*:[[:space:]]*"\([A-Za-z0-9._-]*\)".*/\1/p')
if [ -z "$access_token" ]; then
  fail '디스코드의 답에서 토큰을 찾지 못했어요.'
fi

if [ -n "$server_id" ]; then
  url=$API/v10/applications/$application_id/guilds/$server_id/commands
  place="서버 $server_id"
else
  url=$API/v10/applications/$application_id/commands
  place='전역'
fi
if [ "$clear" = yes ]; then
  commands='[]'
else
  commands=@$COMMANDS_FILE
fi
request "header = \"Authorization: Bearer $access_token\"" \
  -X PUT -H 'Content-Type: application/json' --data-binary "$commands" "$url"
if [ "$status" != 200 ]; then
  fail "$place: 디스코드가 거절했어요 (HTTP $status). 디스코드의 답: $body"
fi
if [ "$clear" = yes ]; then
  printf '%s: 등록해 둔 명령을 지웠어요.\n' "$place"
else
  printf '%s: 명령을 등록했어요.\n' "$place"
fi
