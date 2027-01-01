# 웹훅 다시 받기·다시 처리 (webhook-replay)

> S17에서 만든 런북이고 S18(inbox 워커)·S19(누락 복구)에서 고쳤어요. 웹훅 처리는 `docs/spec/processes/5.03-push-webhook.md`, 누락 복구는 `5.14-recovery.md`, 관리자 도구는 `5.17-admin-tools.md`와 `docs/spec/api.md` 4.4 '관리자 도구'가 기준이에요. S18부터 수신은 저장만 하고 워커가 처리하며, 실패하면 자동으로 다시 시도해요. S19부터 앱까지 오지 못한 전달은 누락 복구 작업이 15분마다 GitHub에 재전송을 요청해 메워요. 손으로 할 일은 자동으로 메우지 못한 것뿐이에요. 카카오톡 공유 결과(S29)와 디스코드 명령(S30)도 같은 수신함에 들어와요. 다른 점은 아래 '카카오톡 공유 결과 행', '디스코드 명령 행'에 있어요.

## 수신함 행의 상태 (S18)

| 상태 | 뜻 | 손댈 일 |
|---|---|---|
| `RECEIVED` | 받아서 저장함. 워커가 1초마다 가져가 처리해요 | 보통 몇 초 안에 바뀌어요. 오래 남으면 워커가 도는지 로그(`수신함 워커가 처리할 행을 고르지 못했어요`)를 봐요 |
| `FAILED` | 처리에 실패함. `next_attempt_at`에 워커가 다시 시도해요 (30초·1분·2분·4분·8분 뒤) | 기다려요. 원인을 고친 뒤 바로 처리하고 싶으면 2-b. S18 전(P1)에 남은 `FAILED` 행은 `next_attempt_at`이 비어 있어 워커가 가져가지 않으니 2-b로 다시 처리해요 |
| `DEAD` | 6번 실패해서 더는 자동으로 다시 시도하지 않음. ERROR 로그 `수신함 행이 DEAD가 됐어요`가 한 번 남고, 운영 채널에 `웹훅 처리 실패(DEAD)`가 한 번 와요 (S24) | 원인을 고친 뒤 2-b. 원본이 지워진 행(알림에 `다시 처리할 수 없어요`)은 아래 '도구로 못 메우는 경우' |
| `PROCESSED` / `IGNORED` | 처리함 / 처리할 것이 없었음 | 없음 |

늦게 처리돼도 풀이는 받은 시각으로 배정해요 (D5, R4 '늦게 처리된 풀이'). 그 사이 판정이 끝난 날이면 그날을 다시 판정해 고쳐요 (`member_days.result_source = 'LATE_SOLVE'`, 로그 `늦게 처리한 풀이로 판정을 고쳤어요`). 정산이 확정된 기수의 날이면 고치지 않고 세지 않아요.

## 누락 복구 작업 (S19)

`github.recovery.WebhookRecoveryJob`이 15분마다(매시 4·19·34·49분, ShedLock `webhook-recovery`) 앱 웹훅의 전달 목록(GitHub App 설정 → Advanced → Recent Deliveries와 같은 목록)을 보고, 성공(OK)한 적이 없고 수신함에도 없는 전달을 GitHub에 재전송 요청해요. 다시 온 전달은 같은 GUID로 오고, 워커가 처리하면서 **원래 전달 시각**으로 인정하고 출처를 `RECOVERY`로 남겨요 (R3). 그 사이 판정이 끝난 날이면 위와 같이 `LATE_SOLVE`로 고쳐요.

- 처음에는 지난 3일, 그 뒤로는 지난 확인 지점 5분 앞부터 봐요. 목록을 읽지 못하면 확인 지점을 넘기지 않고 다음 실행이 같은 범위부터 다시 봐요 (로그 `웹훅 전달 목록을 읽지 못해 이번 누락 복구를 건너뛰어요`, 지표 `studybot.webhook.recovery.runs{result=list_failed}`).
- GUID마다 3번까지 요청해요. 요청이 실패하거나 다시 온 전달도 실패하면 다음 실행에서 다시 요청해요. 3번 다 실패하거나, 원래 전달이 3일을 넘기거나, 요청했는데 원래 전달 3일이 지나도록 다시 오지 않으면 그만두고 WARN 로그 `웹훅 전달을 메우지 못해 더 재전송을 요청하지 않아요: guid=…`와 지표 `studybot.webhook.recovery.gave_up`을 남겨요.
- 지표: 요청 수 `studybot.webhook.recovery.requests{result=accepted|failed}`, 메운 수 `studybot.webhook.recovery.recovered{event}` (10.2 누락률). 빈 커밋 목록 보완은 `studybot.webhook.push.commits_supplemented{result=supplemented|rejected}`. `rejected`에는 GitHub가 거절해 보완하지 못한 push와 커밋 하나의 조회가 거절돼 그 커밋만 빼고 보완한 push가 함께 들어가요. 둘은 INFO 로그 `빈 커밋 목록을 compare로 보완했어요`의 `skipped=`(뺀 커밋 수)로 가려요.

```sql
-- 재전송 기록: PENDING(요청할 차례) / REQUESTED(요청함, 다시 오기를 기다림) / RECEIVED(다시 온 전달을 처리함) / GAVE_UP(그만둠)
select id, delivery_guid, event_type, status, request_count, original_delivered_at, first_requested_at, last_requested_at,
	last_error, received_inbox_id
from studybot.webhook_redeliveries order by id desc limit 20;
-- 확인 지점
select checked_until, updated_at from studybot.webhook_recovery_checkpoint;
```

워커는 **누락 복구 작업이 한 번이라도 요청한 GUID**(`first_requested_at`이 있음)를 그 뒤에 받으면 재전송으로 보고 원래 전달 시각·`RECOVERY`로 인정해요. 누가 다시 보냈는지는 가리지 않아요. 그래서:

- `REQUESTED`·`GAVE_UP`(3번 요청함) GUID는 Recent Deliveries에서 손으로 Redeliver를 눌러도 원래 전달 시각·`RECOVERY`로 들어가고, 재전송 기록이 `RECEIVED`가 되고, 메운 수에도 세요. `GAVE_UP`인데 원래 전달이 3일 안이면 손으로 눌러 메워요.
- **작업이 아직 요청하지 않은 GUID**(재전송 기록이 없거나 `PENDING`이고 `request_count = 0`)를 손으로 다시 보내면 다시 온 시각·`GITHUB`로 인정해요 (알려진 한계). 판정이 끝난 날의 풀이가 다시 온 날로 갈 수 있어요. 복구 작업이 15분 안에 요청하니 기다려요.

알려진 한계:

- 요청 기록을 남긴 뒤 GitHub에 요청하기 전에 서버가 죽거나, GitHub가 받아들이고도 보내지 않으면 그 GUID는 `REQUESTED`로 남고 다시 요청하지 않아요. 원래 전달 3일이 지나면 `GAVE_UP`(WARN)이 돼요. 그 전에 `REQUESTED`인데 `last_requested_at`에서 한참 지나도 Recent Deliveries에 그 뒤의 시도가 없으면 Redeliver를 손으로 눌러요(위처럼 `RECOVERY`로 들어가요).
- 서버가 3일 넘게 꺼져 있었으면 재전송으로 메울 수 없어요 [S35].
- 재전송 기록의 GUID가 수신함에 이미 있으면 요청하지 않고, 원래 전달이 3일을 넘겨도 `GAVE_UP`으로 바꾸지 않아요. 수신함 행이 처리를 마치면(`PROCESSED`·`IGNORED`) 작업이 그 기록을 `RECEIVED`로 바꿔요(메운 수에는 세지 않아요). 수신함 행이 `DEAD`면 기록은 `PENDING`·`REQUESTED`로 남아요. 이때 Redeliver는 같은 GUID라 수신함이 받지 않으니 누르지 말고 2-b로 그 행을 다시 처리해요. 작업이 요청한 뒤에 받은 행(수신함 `received_at`이 기록의 `first_requested_at`과 같거나 뒤)이면 원래 전달 시각·`RECOVERY`로 들어가고 메운 수에 세요. 요청하기 전에 받은 행이면 받은 시각·`GITHUB`로 들어가요.
- S19를 배포한 뒤 S18로 되돌리면, 그사이 요청한 재전송이 S18 워커에서 다시 온 시각·`GITHUB`로 처리돼요(S18은 재전송 기록을 모름). 되돌리기 전에 `REQUESTED`인 기록이 있는지 보고, 있으면 되돌린 뒤 그 GUID의 풀이를 아래 '확인 방법'으로 보고, 인정 시각이 다시 온 시각이라 다른 날로 갔으면 '도구로 못 메우는 경우'처럼 메워요.

## 언제 쓰나

GitHub에서 보낸 push 웹훅이 인증으로 이어지지 않았을 때예요. 멤버가 "커밋했는데 인증이 안 됐다"고 하거나, 아래 흔적이 보일 때요.

- **앱까지 오지 못했거나 앱이 거절함:** 배포·재시작 중 컨테이너를 바꾸는 수십 초(502, 9.2 '배포 중 웹훅'), 본문 한도 초과(413, 로그 `웹훅 본문이 한도를 넘어 413으로 거절했어요`), 한 주소에서 웹훅이 동시에 5개를 넘게 옴(429, web 컨테이너 로그 `limiting connections by zone "webhook_per_client"`), 서명 불일치(401, 웹훅 시크릿 교체 중 실수), DB 장애로 수신함에 저장하지 못함(503, 로그 `웹훅을 수신함에 저장하지 못했어요`)
- **받아서 저장했지만 처리에 실패함:** 로그 `웹훅 처리에 실패했어요: delivery=…, event=…, inbox=…, attempt=…`, 수신함 행 상태 `FAILED`(워커가 다시 시도 중) 또는 `DEAD`(로그 `수신함 행이 DEAD가 됐어요`)
- **운영 채널 알림 (S24):** `웹훅 처리 실패(DEAD): 수신함 …`이면 그 수신함 ID로 2-b(알림에 `다시 처리할 수 없어요`가 있으면 '도구로 못 메우는 경우'), `웹훅 누락 복구 포기(GAVE_UP): GUID …`이면 원래 전달이 3일 안일 때 그 GUID를 2-a대로 손으로 다시 보내요. 이벤트가 `kakao-share`면 '카카오톡 공유 결과 행'부터 봐요. 행과 GUID마다 한 번만 와요. 그 주에 남은 수는 화면 `/admin/ops`에서 봐요

## 순서

### 1. 수신함에 있는지 보기

GitHub App 설정 → Advanced → Recent Deliveries에서 실패한 전달의 GUID(전달 ID)와 응답 코드를 봐요. 그 GUID로 수신함을 찾아요(Supabase SQL 편집기, 조회만).

```sql
select id, delivery_id, event_type, status, attempts, next_attempt_at, last_error, received_at, processed_at,
	payload is null as payload_purged
from studybot.webhook_inbox
where source = 'GITHUB' and delivery_id = '<GUID>';
-- payload_purged가 true: 받은 지 14일이 지났거나, 무시한 push(IGNORED)거나, 한 사람이 하루에 남기는 한도를 넘긴 push(PROCESSED)다.
-- FAILED·DEAD는 14일이 지나야만 비운다. 무시한 까닭은 앱 로그의 `push를 무시했어요: inbox=…, repo=…, reason=…`에 있다
-- GUID를 모르면 최근 실패부터 (DEAD 먼저)
select id, source, delivery_id, event_type, status, attempts, next_attempt_at, left(last_error, 120) as last_error, received_at
from studybot.webhook_inbox where status in ('DEAD', 'FAILED') order by status, received_at desc limit 20;
-- 상태별 남은 행 수 (앱 지표 studybot.webhook.inbox.rows와 같음)
select status, count(*) from studybot.webhook_inbox where status in ('RECEIVED', 'FAILED', 'DEAD') group by status;
```

서버에서 로그로도 찾을 수 있어요: `cd /opt/studybot/repo/deploy && sudo docker compose --env-file /var/lib/studybot/images.env -f compose.yaml logs --since 48h app | grep -E '웹훅 (처리에 실패|본문이 한도|을 수신함에 저장하지)|수신함 행이 DEAD'`

### 2-a. 행이 없음 → 누락 복구를 기다리거나 GitHub에서 재전송

앱이 저장한 적이 없으니 같은 전달을 다시 보내면 처음처럼 처리돼요. S19부터는 누락 복구 작업이 15분 안에 재전송을 요청하니, 먼저 재전송 기록(위 쿼리)에서 그 GUID를 찾아요. `REQUESTED`·`RECEIVED`면 기다리거나 확인만 해요. `GAVE_UP`이고 원래 전달이 3일 안이면 아래처럼 손으로 해요(원래 전달 시각·`RECOVERY`로 들어가요). 기록이 없으면 15분 기다려요. 그래도 없으면 손으로 누르기 전에 아래 두 가지를 봐요. 시간이 지났다는 것만으로 범위 밖이라고 보지 않아요. 작업이 요청하기 전에 손으로 보내면 다시 온 시각·`GITHUB`로 들어가고, 그 뒤로는 작업도 그 GUID를 요청하지 않아요 (위 누락 복구 작업 절).

- **작업이 목록을 읽고 있는지:** 그 전달 뒤로 로그 `웹훅 전달 목록을 읽지 못해 이번 누락 복구를 건너뛰어요`(지표 `studybot.webhook.recovery.runs{result=list_failed}`)가 이어지고 `웹훅 누락 복구 작업을 마쳤어요`가 없으면 목록 조회가 막힌 거예요. 이때는 손으로 누르지 말고 원인(App 개인 키·App ID, GitHub 장애)부터 고쳐요. 확인 지점을 넘기지 않았으니 고친 뒤 첫 실행이 놓친 범위를 다시 보고 요청해요(원래 전달이 3일 안이면). 그 실행이 끝나고 기록이 생겼는지 다시 봐요.
- **그 전달이 볼 범위 밖이었는지:** 작업이 목록을 정상으로 읽는데도 기록이 없고, 로그에 `원래 전달이 볼 범위 밖이라 원래 전달 시각을 알 수 없어 재전송을 요청하지 않아요: guid=<GUID>`가 있으면 범위 밖이에요. 이때만 손으로 하고, 다시 온 시각으로 인정돼요. 원래 전달이 3일을 넘겼으면 재전송할 수 없어요 [S35].

1. 원인부터 없애요: 배포가 끝났는지(health UP), 413이면 한도를 올리는 변경이 배포됐는지, 401이면 시크릿이 맞는지(`secret-rotation.md`).
2. Recent Deliveries에서 그 전달을 열고 **Redeliver**를 눌러요. GitHub는 실패한 전달을 스스로 다시 보내지 않고 [S34], 재전송은 **최근 3일 안**의 전달만 돼요 [S35].
3. 여러 건이면 Recent Deliveries를 실패만 보이게 걸러 하나씩 눌러요.

### 2-b. 행이 있고 `DEAD`(또는 기다리지 않을 `FAILED`) → 관리자 도구로 다시 처리

`FAILED`는 워커가 다음 시도 시각에 다시 시도하니 보통 기다리면 돼요. `DEAD`는 더 자동으로 다시 시도하지 않아요.

같은 GUID로 다시 보내면 앱은 이미 받은 전달로 보고 처리하지 않아요(T2). 재전송은 원래와 같은 GUID(`X-GitHub-Delivery`)로 와요 (S19에서 [GitHub 문서](https://docs.github.com/en/webhooks/using-webhooks/automatically-redelivering-failed-deliveries-for-a-github-app-webhook)로 확인). 그래서 저장된 행은 관리자 도구로 다시 처리해요. 처음 받은 시각을 그대로 써서 풀이 인정 시각(D5)이 바뀌지 않아요.

1. 원인(`last_error`)부터 봐요. 코드 결함이면 고친 버전이 배포된 뒤에 해요. 다시 처리는 요청 안에서 바로 하고, 시도 횟수(`attempts`)는 이어서 세요.
2. 관리자 계정으로 운영 사이트에 로그인한 브라우저에서 `https://<운영 도메인>/admin/notifications?size=1`을 열어요. Cloudflare Access를 통과하고 JSON이 보이면 로그인과 관리자 확인까지 된 거예요(401·403이면 아래 표). 그 탭에서 브라우저 개발자 도구 콘솔을 열고 실행해요. 상태를 바꾸는 요청이라 CSRF 토큰을 붙여요(api.md 4.5).

   ```js
   const xsrf = decodeURIComponent(document.cookie.split('; ').find((c) => c.startsWith('XSRF-TOKEN='))?.slice(11) ?? '');
   const res = await fetch('/admin/webhook-inbox/<id>/reprocess', { method: 'POST', headers: { 'X-XSRF-TOKEN': xsrf } });
   console.log(res.status, await res.json());
   ```

   `XSRF-TOKEN` 쿠키가 없으면 아무 화면이나 한 번 새로 고친 뒤 다시 해요.
3. 응답을 봐요 (api.md 4.4).

| 응답 | 뜻 | 다음 |
|---|---|---|
| 200 `{inboxId, status: "PROCESSED" 또는 "IGNORED", …}` | 다시 처리됨 | 확인 방법으로 |
| 200 `{…, status: "FAILED", attempts, lastError}` | `FAILED` 행이 또 실패함. 워커가 백오프 뒤 다시 시도해요 (6번째 실패면 `DEAD`) | `lastError`와 로그(`웹훅을 다시 처리하다 실패했어요: inbox=…`)를 보고 원인을 고쳐요 |
| 200 `{…, status: "DEAD", attempts, lastError}` | `DEAD` 행이 또 실패함. `DEAD` 그대로이고 새 DEAD 알림은 남기지 않아요 | 원인을 고친 뒤 다시 |
| 500 | 또 실패했는데 그 실패도 수신함에 남기지 못함 (로그 `다시 처리한 실패를 수신함에 남기지 못했어요`). 행은 그대로예요 | DB 상태를 확인하고, 돌아오면 다시 |
| 401 / 403 | 로그인 안 됨 / 관리자 허용 목록에 없음 | `STUDYBOT_ADMIN_GITHUB_IDS` 확인 (결정 012) |
| 404 | 없는 행 | id 확인 |
| 409 `INBOX_NOT_FAILED` | `FAILED`·`DEAD`가 아님 | 이미 처리됐거나(`PROCESSED`·`IGNORED`), 워커가 곧 처리할 `RECEIVED` 행이에요. `RECEIVED`면 기다려요 |
| 409 `INBOX_PAYLOAD_PURGED` | 받은 지 14일이 지나 원본을 지움 (R16) | 아래 '도구로 못 메우는 경우' |

### 도구로 못 메우는 경우

- 3일이 지나 재전송할 수 없는 전달과 원본을 지운 행(14일)은 다시 처리할 수 없어요. 원본을 지운 대기·`FAILED` 행은 워커가 `DEAD`로 바꿔요 (`last_error`: `원본(payload)을 이미 지워…`).
- 처리 실패를 기록하지 못한 행(로그 `웹훅 처리 실패를 수신함에 남기지 못했어요`)은 상태가 그대로예요.
  - 워커가 고르는 행은 손댈 일이 없어요. `RECEIVED` 행은 다음 실행이, `next_attempt_at`이 있는 `FAILED` 행은 그 시각이 지나면 워커가 다시 가져가요.
  - `DEAD` 행과 `next_attempt_at`이 비어 있는 `FAILED` 행(P1이 남긴 행)은 워커가 가져가지 않아요. 관리자 재처리에서 이렇게 됐으면 응답이 500이에요. DB가 돌아온 뒤 관리자 재처리를 다시 해요.
- 오늘이나 유예 중인 전날이면 멤버가 수동 인증(D8, 5.6, R7)으로 메워요.
- 그보다 지난 날이 실패로 판정됐으면 판정 후 72시간 안에 멤버가 이의함에서 판정 정정을 신청하고, 방장이 결정해요 (5.12, R11). 반대가 인정돼 실패로 바뀐 날은 그 결정부터 72시간이에요. 멤버의 그날 상세에 실제 기한이 나와요. 기한이 지난 날과 혼자 쓰기 스터디(이의가 없음, R15)의 지난 날은 고칠 도구가 없어요. 누락 복구가 그만둔(`GAVE_UP`) 전달과 어떤 전달이 빠졌는지 `docs/ops/`의 장애 기록에 남겨요 (D21).

## 카카오톡 공유 결과 행 (S29)

방장이 오늘 현황을 카카오톡으로 공유하면 카카오가 알려 주는 결과예요 (`source = 'KAKAO'`, `event_type = 'kakao-share'`). 위의 상태 표, 자동 재시도, `DEAD` 알림, 2-b가 그대로 적용돼요. 다른 점은 아래예요.

- **빠졌을 때의 영향:** 방장 공유율(10.1)만 낮아져요. 인증·판정·벌금에는 쓰지 않아요.
- **원본:** 스터디 ID와 날짜만 남겨요. 채팅방 정보와 토큰은 저장하지 않아요 (9.8).
- **다시 받기:** 누락 복구 작업과 Recent Deliveries는 GitHub만의 것이에요. 카카오에는 다시 보내 달라고 할 수 없고, 앱이 제때 답하지 못하면 카카오가 스스로 5번까지 더 보내요(마지막은 130분쯤 뒤, [카카오 문서](https://developers.kakao.com/docs/ko/getting-started/callback)의 '재전송').
- **`DEAD`:** 원인을 고친 뒤 받은 지 14일 안에 2-b로 다시 처리해요. 원본이 지워진 뒤에는 그날의 공유를 세지 못해요.
- **수신함에 없는 요청:** 거절한 요청(키가 다르면 401, 모양이 다르면 400·413)과 세지 않는 공유(204, 토큰이 없거나 맞지 않음·'나와의 채팅')는 앱 로그에만 있어요. 1번의 로그 명령에서 `grep 카카오톡`으로 찾아요.

```sql
-- 최근에 받은 공유 결과. counted가 true면 그날을 공유한 날로 셌다.
-- 받은 지 14일이 지나 원본이 비워진 행은 어느 날의 공유인지 알 수 없어 study_id, study_day, counted가 비어 있다
select w.id, w.delivery_id, w.status, w.attempts, left(w.last_error, 120) as last_error, w.received_at,
	w.payload ->> 'studyId' as study_id, w.payload ->> 'studyDay' as study_day,
	case when w.payload is not null then exists (select 1 from studybot.kakao_share_days d
		where d.study_id = (w.payload ->> 'studyId')::bigint
			and d.study_day = (w.payload ->> 'studyDay')::date) end as counted
from studybot.webhook_inbox w where w.source = 'KAKAO' order by w.received_at desc limit 20;
```

## 디스코드 명령 행 (S30)

디스코드에서 친 `/면제`와 `/연결`을 처리하면서 함께 남기는 기록이에요 (`source = 'DISCORD'`, `event_type = 'discord-command'`). 디스코드가 같은 명령을 두 번 보내도 한 번만 처리하려고 남겨요. 요청 안에서 바로 처리해서 늘 `PROCESSED`이고, 워커·자동 재시도·`DEAD` 알림·2-b는 이 행을 다루지 않아요.

- **손댈 일:** 없어요. 실패하거나 거절한 명령은 기록도 함께 되돌려서 행이 없고, 바뀐 것도 없어요. 멤버가 다시 치면 돼요. 디스코드가 안 되면 웹에서 해요.
    - 드문 예외: 처리는 끝났는데 디스코드에만 실패로 보일 수 있어요 (5.15 '주의할 것'). 이때는 행이 있고 바뀐 것도 그대로 남아요. 면제권은 웹의 오늘 현황에서(날이 바뀌었으면 그날 상세에서), 연결은 알림 설정에서 확인하면 돼요. 날이 바뀐 뒤 `/면제`를 다시 치면 새 날에 하나를 더 써요.
- **원본:** 명령 이름만 남겨요. 디스코드 사용자 ID와 연결 코드는 저장하지 않아요 (9.8).
- **행이 없는 것:** `/현황`과 자동완성은 읽기만 해서 남기지 않아요.
- **"명령이 안 된다"고 할 때:** 1번의 로그 명령에서 `grep 디스코드`로 찾아요.
    - `디스코드 상호작용을 401로 거절했어요`만 계속 있고 명령이 하나도 안 됨: `DISCORD_PUBLIC_KEY`가 그 애플리케이션의 것이 아니거나 서버 시계가 5분 넘게 틀려요. 명령이 되는데 가끔 있으면 정상이에요. 디스코드가 거절하는지 보려고 일부러 틀린 서명을 보내요.
    - `디스코드 명령을 처리하지 못했어요`: DB가 늦었거나(3초 안에 답할 수 없으면 되돌림) 앱의 오류예요. 이어지는 스택 트레이스를 봐요.
    - `모르는 디스코드 명령이에요`: 등록한 명령이 지금 앱과 달라요. `deploy/README.md`의 S30 절 8번으로 다시 등록해요.
    - 아무것도 없음: 개발자 포털의 Interactions Endpoint URL이 비어 있는지 봐요. 디스코드가 확인 요청에 실패한 주소를 지우고 메일로 알려요. 다시 넣으면 돼요 (`deploy/README.md`의 S30 절 4번).

## 확인 방법

- 수신함 행이 `PROCESSED`(또는 처리할 것이 없던 `IGNORED`)이고 `processed_at`이 채워졌어요 (1번 쿼리).
- 재전송한 경우 Recent Deliveries의 새 시도가 202(받아서 저장함)이고, 몇 초 뒤 수신함 행이 `PROCESSED`예요. 200이면 앱이 이미 받은 전달로 보고 처리하지 않은 거라(T2) 2-b로 가요.
- 그 전달의 풀이가 기록됐어요: 멤버의 스터디 화면에서 그날 푼 수가 올라갔는지 보거나, 조회로 확인해요. 문제를 알아보지 못한 커밋은 확인 대기로 남을 수 있어요(5.4).

  ```sql
  select s.id, s.user_id, s.platform, s.problem_no, s.status, s.received_at
  from studybot.solve_records s join studybot.webhook_inbox w on w.id = s.inbox_id
  where w.source = 'GITHUB' and w.delivery_id = '<GUID>';
  ```
