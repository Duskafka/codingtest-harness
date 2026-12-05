# 웹훅 다시 받기·다시 처리 (webhook-replay)

> S17에서 만든 런북이에요. 웹훅 처리는 `docs/spec/processes/5.3-push-webhook.md`, 관리자 도구는 `5.17-admin-tools.md`와 `docs/spec/api.md` 4.4 '관리자 도구'가 기준이에요. P1에는 자동 재시도와 누락 복구(5.14)가 없어서 이 런북으로 손으로 메워요.

## 언제 쓰나

GitHub에서 보낸 push 웹훅이 인증으로 이어지지 않았을 때예요. 멤버가 "커밋했는데 인증이 안 됐다"고 하거나, 아래 흔적이 보일 때요.

- **앱까지 오지 못했거나 앱이 거절함:** 배포·재시작 중 컨테이너를 바꾸는 수십 초(502, 9.2 '배포 중 웹훅'), 본문 한도 초과(413, 로그 `웹훅 본문이 한도를 넘어 413으로 거절했어요`), 서명 불일치(401, 웹훅 시크릿 교체 중 실수), DB 장애로 수신함에 저장하지 못함(503, 로그 `웹훅을 수신함에 저장하지 못했어요`)
- **받아서 저장했지만 처리에 실패함:** 로그 `웹훅 처리에 실패했어요: delivery=…, event=…, inbox=…`, 수신함 행 상태 `FAILED`

## 순서

### 1. 수신함에 있는지 보기

GitHub App 설정 → Advanced → Recent Deliveries에서 실패한 전달의 GUID(전달 ID)와 응답 코드를 봐요. 그 GUID로 수신함을 찾아요(Supabase SQL 편집기, 조회만).

```sql
select id, delivery_id, event_type, status, attempts, last_error, received_at, processed_at, payload is null as payload_purged
from studybot.webhook_inbox
where source = 'GITHUB' and delivery_id = '<GUID>';
-- GUID를 모르면 최근 실패부터
select id, delivery_id, event_type, status, attempts, left(last_error, 120) as last_error, received_at
from studybot.webhook_inbox where status = 'FAILED' order by received_at desc limit 20;
```

서버에서 로그로도 찾을 수 있어요: `cd /opt/studybot/repo/deploy && sudo docker compose --env-file /var/lib/studybot/images.env -f compose.yaml logs --since 48h app | grep -E '웹훅 (처리에 실패|본문이 한도|을 수신함에 저장하지)'`

### 2-a. 행이 없음 → GitHub에서 재전송

앱이 저장한 적이 없으니 같은 전달을 다시 보내면 처음처럼 처리돼요.

1. 원인부터 없애요: 배포가 끝났는지(health UP), 413이면 한도를 올리는 변경이 배포됐는지, 401이면 시크릿이 맞는지(`secret-rotation.md`).
2. Recent Deliveries에서 그 전달을 열고 **Redeliver**를 눌러요. GitHub는 실패한 전달을 스스로 다시 보내지 않고 [S34], 재전송은 **최근 3일 안**의 전달만 돼요 [S35].
3. 여러 건이면 Recent Deliveries를 실패만 보이게 걸러 하나씩 눌러요.

### 2-b. 행이 있고 `FAILED` → 관리자 도구로 다시 처리

같은 GUID로 다시 보내면 앱은 이미 받은 전달로 보고 처리하지 않아요(T2). 재전송이 같은 GUID를 쓴다는 건 GitHub 공식 문서에서 확인하지 못했고 다른 자료에 근거해요(추측). 어느 쪽이든 저장된 행은 관리자 도구로 다시 처리해요. 처음 받은 시각을 그대로 써서 풀이 인정 시각(D5)이 바뀌지 않아요.

1. 원인(`last_error`)부터 봐요. 코드 결함이면 고친 버전이 배포된 뒤에 해요.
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
| 200 `{…, status: "FAILED", attempts, lastError}` | 또 실패함 | `lastError`와 로그(`웹훅을 다시 처리하다 실패했어요: inbox=…`)를 보고 원인을 고친 뒤 다시 |
| 401 / 403 | 로그인 안 됨 / 관리자 허용 목록에 없음 | `STUDYBOT_ADMIN_GITHUB_IDS` 확인 (결정 012) |
| 404 | 없는 행 | id 확인 |
| 409 `INBOX_NOT_FAILED` | `FAILED`가 아님 | 이미 처리됐거나(`PROCESSED`·`IGNORED`) `RECEIVED`로 남은 행. 아래 '도구로 못 메우는 경우' |
| 409 `INBOX_PAYLOAD_PURGED` | 받은 지 14일이 지나 원본을 지움 (R16) | 아래 '도구로 못 메우는 경우' |

### 도구로 못 메우는 경우

- 3일이 지나 재전송할 수 없는 전달, 원본을 지운 행(14일), 처리 실패를 기록하지 못해 `RECEIVED`로 남은 행(로그 `행은 RECEIVED로 남아요`)은 P1 도구로 다시 처리할 수 없어요.
- 오늘이나 유예 중인 전날이면 멤버가 수동 인증(D8, 5.6, R7)으로 메워요.
- 그보다 지난 날은 P1에 고칠 도구가 없어요. 판정 결과를 바꾸는 이의는 P2(5.12), 자동 누락 복구도 P2(5.14)예요. 어떤 전달이 빠졌는지 `docs/ops/`의 장애 기록에 남겨 P2 복구와 비교할 수 있게 해요 (D21).

## 확인 방법

- 수신함 행이 `PROCESSED`(또는 처리할 것이 없던 `IGNORED`)이고 `processed_at`이 채워졌어요 (1번 쿼리).
- 재전송한 경우 Recent Deliveries의 새 시도가 202(받아서 처리함)예요. 200이면 앱이 이미 받은 전달로 보고 처리하지 않은 거라(T2) 2-b로 가요.
- 그 전달의 풀이가 기록됐어요: 멤버의 스터디 화면에서 그날 푼 수가 올라갔는지 보거나, 조회로 확인해요. 문제를 알아보지 못한 커밋은 확인 대기로 남을 수 있어요(5.4).

  ```sql
  select s.id, s.user_id, s.platform, s.problem_no, s.status, s.received_at
  from studybot.solve_records s join studybot.webhook_inbox w on w.id = s.inbox_id
  where w.source = 'GITHUB' and w.delivery_id = '<GUID>';
  ```
