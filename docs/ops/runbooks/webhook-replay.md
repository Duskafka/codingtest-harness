# 웹훅 다시 받기·다시 처리 (webhook-replay)

> S17에서 만든 런북이고 S18(inbox 워커)에서 고쳤어요. 웹훅 처리는 `docs/spec/processes/5.03-push-webhook.md`, 관리자 도구는 `5.17-admin-tools.md`와 `docs/spec/api.md` 4.4 '관리자 도구'가 기준이에요. S18부터 수신은 저장만 하고 워커가 처리하며, 실패하면 자동으로 다시 시도해요. 누락 복구(5.14, S19)는 아직 없어서 앱까지 오지 못한 전달은 이 런북으로 손으로 메워요.

## 수신함 행의 상태 (S18)

| 상태 | 뜻 | 손댈 일 |
|---|---|---|
| `RECEIVED` | 받아서 저장함. 워커가 1초마다 가져가 처리해요 | 보통 몇 초 안에 바뀌어요. 오래 남으면 워커가 도는지 로그(`수신함 워커가 처리할 행을 고르지 못했어요`)를 봐요 |
| `FAILED` | 처리에 실패함. `next_attempt_at`에 워커가 다시 시도해요 (30초·1분·2분·4분·8분 뒤) | 기다려요. 원인을 고친 뒤 바로 처리하고 싶으면 2-b. S18 전(P1)에 남은 `FAILED` 행은 `next_attempt_at`이 비어 있어 워커가 가져가지 않으니 2-b로 다시 처리해요 |
| `DEAD` | 6번 실패해서 더는 자동으로 다시 시도하지 않음. ERROR 로그 `수신함 행이 DEAD가 됐어요`가 한 번 남아요 | 원인을 고친 뒤 2-b |
| `PROCESSED` / `IGNORED` | 처리함 / 처리할 것이 없었음 | 없음 |

늦게 처리돼도 풀이는 받은 시각으로 배정해요 (D5, R4 '늦게 처리된 풀이'). 그 사이 판정이 끝난 날이면 그날을 다시 판정해 고쳐요 (`member_days.result_source = 'LATE_SOLVE'`, 로그 `늦게 처리한 풀이로 판정을 고쳤어요`). 정산이 확정된 기수의 날이면 고치지 않고 세지 않아요.

## 언제 쓰나

GitHub에서 보낸 push 웹훅이 인증으로 이어지지 않았을 때예요. 멤버가 "커밋했는데 인증이 안 됐다"고 하거나, 아래 흔적이 보일 때요.

- **앱까지 오지 못했거나 앱이 거절함:** 배포·재시작 중 컨테이너를 바꾸는 수십 초(502, 9.2 '배포 중 웹훅'), 본문 한도 초과(413, 로그 `웹훅 본문이 한도를 넘어 413으로 거절했어요`), 서명 불일치(401, 웹훅 시크릿 교체 중 실수), DB 장애로 수신함에 저장하지 못함(503, 로그 `웹훅을 수신함에 저장하지 못했어요`)
- **받아서 저장했지만 처리에 실패함:** 로그 `웹훅 처리에 실패했어요: delivery=…, event=…, inbox=…, attempt=…`, 수신함 행 상태 `FAILED`(워커가 다시 시도 중) 또는 `DEAD`(로그 `수신함 행이 DEAD가 됐어요`)

## 순서

### 1. 수신함에 있는지 보기

GitHub App 설정 → Advanced → Recent Deliveries에서 실패한 전달의 GUID(전달 ID)와 응답 코드를 봐요. 그 GUID로 수신함을 찾아요(Supabase SQL 편집기, 조회만).

```sql
select id, delivery_id, event_type, status, attempts, next_attempt_at, last_error, received_at, processed_at,
	payload is null as payload_purged
from studybot.webhook_inbox
where source = 'GITHUB' and delivery_id = '<GUID>';
-- GUID를 모르면 최근 실패부터 (DEAD 먼저)
select id, delivery_id, event_type, status, attempts, next_attempt_at, left(last_error, 120) as last_error, received_at
from studybot.webhook_inbox where status in ('DEAD', 'FAILED') order by status, received_at desc limit 20;
-- 상태별 남은 행 수 (앱 지표 studybot.webhook.inbox.rows와 같음)
select status, count(*) from studybot.webhook_inbox where status in ('RECEIVED', 'FAILED', 'DEAD') group by status;
```

서버에서 로그로도 찾을 수 있어요: `cd /opt/studybot/repo/deploy && sudo docker compose --env-file /var/lib/studybot/images.env -f compose.yaml logs --since 48h app | grep -E '웹훅 (처리에 실패|본문이 한도|을 수신함에 저장하지)|수신함 행이 DEAD'`

### 2-a. 행이 없음 → GitHub에서 재전송

앱이 저장한 적이 없으니 같은 전달을 다시 보내면 처음처럼 처리돼요.

1. 원인부터 없애요: 배포가 끝났는지(health UP), 413이면 한도를 올리는 변경이 배포됐는지, 401이면 시크릿이 맞는지(`secret-rotation.md`).
2. Recent Deliveries에서 그 전달을 열고 **Redeliver**를 눌러요. GitHub는 실패한 전달을 스스로 다시 보내지 않고 [S34], 재전송은 **최근 3일 안**의 전달만 돼요 [S35].
3. 여러 건이면 Recent Deliveries를 실패만 보이게 걸러 하나씩 눌러요.

### 2-b. 행이 있고 `DEAD`(또는 기다리지 않을 `FAILED`) → 관리자 도구로 다시 처리

`FAILED`는 워커가 다음 시도 시각에 다시 시도하니 보통 기다리면 돼요. `DEAD`는 더 자동으로 다시 시도하지 않아요.

같은 GUID로 다시 보내면 앱은 이미 받은 전달로 보고 처리하지 않아요(T2). 재전송이 같은 GUID를 쓴다는 건 GitHub 공식 문서에서 확인하지 못했고 다른 자료에 근거해요(추측). 어느 쪽이든 저장된 행은 관리자 도구로 다시 처리해요. 처음 받은 시각을 그대로 써서 풀이 인정 시각(D5)이 바뀌지 않아요.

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
- 그보다 지난 날은 아직 고칠 도구가 없어요. 판정 결과를 바꾸는 이의(5.12, S22)와 자동 누락 복구(5.14, S19)는 아직 만들지 않았어요. 어떤 전달이 빠졌는지 `docs/ops/`의 장애 기록에 남겨 누락 복구와 비교할 수 있게 해요 (D21).

## 확인 방법

- 수신함 행이 `PROCESSED`(또는 처리할 것이 없던 `IGNORED`)이고 `processed_at`이 채워졌어요 (1번 쿼리).
- 재전송한 경우 Recent Deliveries의 새 시도가 202(받아서 저장함)이고, 몇 초 뒤 수신함 행이 `PROCESSED`예요. 200이면 앱이 이미 받은 전달로 보고 처리하지 않은 거라(T2) 2-b로 가요.
- 그 전달의 풀이가 기록됐어요: 멤버의 스터디 화면에서 그날 푼 수가 올라갔는지 보거나, 조회로 확인해요. 문제를 알아보지 못한 커밋은 확인 대기로 남을 수 있어요(5.4).

  ```sql
  select s.id, s.user_id, s.platform, s.problem_no, s.status, s.received_at
  from studybot.solve_records s join studybot.webhook_inbox w on w.id = s.inbox_id
  where w.source = 'GITHUB' and w.delivery_id = '<GUID>';
  ```
