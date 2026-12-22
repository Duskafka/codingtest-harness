# 특정 날 다시 판정 (rejudge)

> S17에서 만든 런북이에요. 판정은 `docs/spec/processes/5.10-daily-judgment.md`와 결정 제안서 008, 관리자 도구는 `5.17-admin-tools.md`와 `docs/spec/api.md` 4.4 '관리자 도구'가 기준이에요.

## 언제 쓰나

판정 배치가 이미 지나간 날(스터디의 진행 지점 `last_judged_day` 이하)에 **결과가 빈 멤버 일**이 남았을 때예요. 배치가 어떤 멤버의 판정에 실패해 멈췄다가, 다른 실행이 그날을 넘어간 경우에 생겨요. 이런 흔적이 보이면 써요.

- 로그 `멤버 판정에 실패했어요: study=…, day=…, user=…`, `오류가 있어 진행 지점을 올리지 않고 멈춰요`
- 멤버나 방장이 "어제 결과가 비어 있다"고 알려 옴

이 도구로 할 수 **없는** 일이에요.

- 이미 나온 결과를 바꾸기: 결과가 있는 멤버 일은 건너뛰어요 (5.10, 5.17). 결과를 고치는 건 이의(P2, 5.12)예요.
- 아직 판정하지 않은 날 판정하기: 409 `DAY_NOT_JUDGED_YET`이에요. 배치가 따라잡기로 판정해요 (결정 008).
- 결과 알림 다시 보내기: 진행 지점을 움직이지 않아서 결과 알림(`DAILY_RESULT`)을 다시 만들지 않아요 (결정 010).

빈칸이 실패로 판정되고 그날 규칙에 벌금 방식이 있으면 원장에 벌금(`CHARGE`)도 함께 남아요 (S20).

## 순서

1. 빈칸을 찾아요(Supabase SQL 편집기, 조회만). 멤버 일 행이 있는데 결과가 빈 것만 나와요.

   ```sql
   select md.study_id, md.study_day, count(*) as blank_members, s.last_judged_day
   from studybot.member_days md join studybot.studies s on s.id = md.study_id
   where md.result is null and md.season_id is not null and md.study_day <= s.last_judged_day
   group by md.study_id, md.study_day, s.last_judged_day
   order by md.study_day desc;
   ```

   행이 아직 없는 멤버는 이 쿼리에 나오지 않아요. 로그의 `study=`, `day=`로도 찾아요.

   ```bash
   cd /opt/studybot/repo/deploy
   sudo docker compose --env-file /var/lib/studybot/images.env -f compose.yaml logs --since 72h app | grep -E '멤버 판정에 실패|진행 지점을 올리지'
   ```

2. 실패 원인을 먼저 봐요(같은 로그의 예외). DB 장애처럼 지나간 원인이면 바로 해요. 코드 결함이면 고친 버전이 배포된 뒤에 해요.
3. 관리자 계정으로 운영 사이트에 로그인한 브라우저에서 `https://<운영 도메인>/admin/notifications?size=1`을 열어요. Cloudflare Access를 통과하고 JSON이 보이면 로그인과 관리자 확인까지 된 거예요(401·403이면 아래 표). 그 탭에서 브라우저 개발자 도구 콘솔을 열고 실행해요. 날짜는 스터디 일(스터디 시간대 기준, `yyyy-MM-dd`)이에요. 상태를 바꾸는 요청이라 CSRF 토큰을 붙여요(api.md 4.5).

   ```js
   const xsrf = decodeURIComponent(document.cookie.split('; ').find((c) => c.startsWith('XSRF-TOKEN='))?.slice(11) ?? '');
   const res = await fetch('/admin/studies/<studyId>/days/<yyyy-MM-dd>/rejudge', { method: 'POST', headers: { 'X-XSRF-TOKEN': xsrf } });
   console.log(res.status, await res.json());
   ```

   `XSRF-TOKEN` 쿠키가 없으면 아무 화면이나 한 번 새로 고친 뒤 다시 해요. 여러 날이면 날짜마다 한 번씩 불러요. 같은 날을 다시 불러도 안전해요(결과가 있는 멤버 일은 건너뜀).
4. 응답을 봐요 (api.md 4.4).

| 응답 | 뜻 | 다음 |
|---|---|---|
| 200 `{studyId, studyDay, judged, alreadyJudged, failed: 0}` | 빈칸을 채움(`judged`명), 이미 결과가 있던 멤버(`alreadyJudged`명) | 확인 방법으로 |
| 200 `{…, failed: N}` (N > 0) | N명은 또 실패함 | 로그 `다시 판정하다 실패했어요: study=…, day=…, user=…`를 보고 원인을 고친 뒤 다시 |
| 400 | 날짜 형식이 틀림 | `yyyy-MM-dd`로 |
| 401 / 403 | 로그인 안 됨 / 관리자 허용 목록에 없음 | `STUDYBOT_ADMIN_GITHUB_IDS` 확인 (결정 012) |
| 404 | 없는 스터디 | studyId 확인 |
| 409 `DAY_NOT_JUDGED_YET` | 판정 배치가 아직 그날까지 오지 않음 | 기다려요. 배치가 계속 멈춰 있으면 배치 로그를 봐요 |

## 확인 방법

- 응답의 `failed`가 0이에요.
- 1번 쿼리에서 그 스터디·날짜가 사라졌어요. 결과의 출처는 판정 배치와 같은 `BATCH`예요 (5.17).

  ```sql
  select user_id, result, result_source, judged_at
  from studybot.member_days where study_id = <studyId> and study_day = '<yyyy-MM-dd>' order by user_id;
  ```

- 스터디 화면의 그날 상세에 결과가 보여요. 결과 알림은 다시 가지 않으니, 필요하면 방장에게 따로 알려요.
