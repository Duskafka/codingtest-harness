# 비밀값 교체 (secret-rotation)

> S17에서 만든 런북이에요. 비밀값 목록과 '유출이 의심되면'은 `docs/spec/infra.md` 9.6 '비밀 관리'가 기준이고, 이 문서는 서버에서 하는 순서를 적어요. 서버 구성(파일 위치, 명령)은 `deploy/README.md`예요. 한 번은 연습해 둬요 (9.6).

## 언제 쓰나

- 비밀값이 새어 나갔다고 의심될 때: 레포·이미지·로그·채팅에 한 번이라도 올라갔다면 커밋을 지우지 말고 **비밀 자체를 교체**해요 (9.6).
- 서버나 개인 PC를 잃어버렸거나, 접근할 수 있던 사람이 바뀌었을 때
- 정기 교체, 그리고 처음 한 번의 연습 (9.6 '한 번 연습')

## 순서

### 공통

1. 무엇을 바꾸는지 아래 표에서 찾아요. 바꿀 파일과 다시 만들 컨테이너가 정해져요.
2. 서비스에서 새 값을 발급해요. 옛 값은 확인이 끝날 때까지 지우지 않아요(되돌릴 수 있게). 유출이 의심되면 9.6 표의 '유출이 의심되면' 칸을 따라요. R2 키처럼 폐기가 먼저인 것은 옛 값을 먼저 폐기해요.
3. 서버에서 파일을 고쳐요. 권한이 그대로인지 봐요.

   ```bash
   sudoedit /etc/studybot/app.env      # 또는 tunnel.env, ops.env, backup.env
   sudo stat -c '%a %U:%G %n' /etc/studybot/*.env   # 600 root:root
   ```

4. 바뀐 파일을 쓰는 컨테이너를 다시 만들어요. env 파일은 컨테이너를 만들 때만 읽혀서 재시작(restart)으로는 바뀌지 않아요.

   ```bash
   cd /opt/studybot/repo/deploy
   sudo docker compose --env-file /var/lib/studybot/images.env -f compose.yaml up -d --force-recreate app   # app.env, GitHub App 키
   sudo docker compose --env-file /var/lib/studybot/images.env -f compose.yaml up -d --force-recreate cloudflared   # tunnel.env
   ```

   `ops.env`와 `backup.env`는 배포·백업 타이머가 실행할 때마다 읽어서 다시 만들 것이 없어요. app을 다시 만드는 수십 초 동안 들어온 웹훅은 실패할 수 있어요. 끝나고 `webhook-replay.md`로 메워요.
5. 아래 '확인 방법'으로 새 값이 쓰이는지 본 뒤 옛 값을 폐기해요.

### 비밀값별

| 비밀 | 서버 위치 | 다시 만들 것 | 순서 |
|---|---|---|---|
| DB 비밀번호: 앱 (`studybot_app`) | `app.env` `SPRING_DATASOURCE_PASSWORD` | app | 관리 계정 psql(`deploy/README.md` 처음 적용 5번과 같은 접속)에서 `\password studybot_app`(SCRAM 해시만 보내 값이 기록에 남지 않음). `\password`는 psql 명령이라 Supabase SQL 편집기에서는 돌지 않고, 거기서 `ALTER ROLE … PASSWORD '값'`을 쓰면 평문이 남을 수 있어 쓰지 않아요 → 파일 수정 → 바로 app 다시 만들기. 비밀번호를 바꾼 순간부터 app을 다시 만들 때까지 새 DB 연결이 실패해요. 그래서 두 일을 붙여서 해요 |
| DB 비밀번호: 마이그레이션 (`studybot_migrator`) | `app.env` `SPRING_FLYWAY_PASSWORD` | app | 위와 같아요(`\password studybot_migrator`). 앱이 뜰 때만 써요 |
| DB 비밀번호: 백업 (`studybot_backup`) | `backup.env` `BACKUP_PGPASSWORD` | 없음 | `\password studybot_backup` → 파일 수정 → `sudo systemctl start studybot-backup.service`로 바로 한 번 백업 |
| GitHub App private key | `secrets/github-app-private-key.pem` | app | GitHub App 설정 → Private keys → Generate a private key(옛 키와 함께 둘 다 유효) → 서버에 같은 이름으로 넣기(`sudo install -o 10001 -g 10001 -m 400 새키.pem /etc/studybot/secrets/github-app-private-key.pem`) → app 다시 만들기 → 확인 뒤 GitHub에서 옛 키 삭제 (9.6) |
| GitHub 웹훅 시크릿 | `app.env` `GITHUB_WEBHOOK_SECRET`, `GITHUB_WEBHOOK_SECRET_PREVIOUS` | app (두 번) | ① 새 값을 `GITHUB_WEBHOOK_SECRET`에, 지금 값을 `GITHUB_WEBHOOK_SECRET_PREVIOUS`에 넣고 app 다시 만들기(이때부터 둘 다 받아요) ② GitHub App 설정 → Webhook secret을 새 값으로 저장 ③ Recent Deliveries에 새 전달이 2xx로 보이는지 확인 ④ `GITHUB_WEBHOOK_SECRET_PREVIOUS`를 비우고 app 다시 만들기 |
| GitHub App client secret (로그인) | `app.env` `GITHUB_APP_CLIENT_SECRET` | app | GitHub App 설정 → Client secrets → Generate a new client secret → 파일 수정 → app 다시 만들기 → 로그인 확인 → 옛 secret 삭제 |
| VAPID 키 | `app.env` `WEBPUSH_VAPID_PUBLIC_KEY`, `WEBPUSH_VAPID_PRIVATE_KEY` | app | `npx web-push generate-vapid-keys`로 짝을 새로 만들어 둘 다 바꿔요. 바꾸면 모든 푸시 구독이 무효라 멤버에게 다시 구독하라고 안내해요 (9.6, 5.8). 짝이 맞지 않으면 앱이 뜨지 않아요 |
| 디스코드 웹훅 URL 암호화 키 | `app.env` `DISCORD_WEBHOOK_ENCRYPTION_KEY`, `DISCORD_WEBHOOK_ENCRYPTION_KEY_PREVIOUS` | app (두 번) | 9.6 '디스코드 웹훅 URL 암호화 키'의 4단계 그대로예요: 새 키와 옛 키(`_PREVIOUS`)를 넣고 다시 만들기 → 앱이 다시 암호화 → 로그와 지표 `studybot.notification.discord.rewrapped`·`unreadable` 확인 → `_PREVIOUS`를 비우고 다시 만들기. 새 키는 `openssl rand -base64 32` |
| Cloudflare Tunnel 토큰 | `tunnel.env` `TUNNEL_TOKEN` | cloudflared | Cloudflare Zero Trust의 Tunnel 화면에서 토큰을 새로 발급(교체)해요 → 파일 수정 → cloudflared 다시 만들기. 화면 이름은 Cloudflare가 바꿀 수 있어요 |
| R2 키 (백업 버킷 하나로 좁힘) | `backup.env` `R2_ACCESS_KEY_ID`, `R2_SECRET_ACCESS_KEY` | 없음 | 유출이 의심되면 옛 토큰을 먼저 폐기한 뒤 새로 발급해요(9.6 '폐기 후 재발급', 그동안 백업은 실패해요). 정기 교체는 새 토큰 발급 → 확인 → 옛 토큰 폐기 순서예요. 새 토큰은 권한 Object Read & Write, 백업 버킷 하나로 좁혀요(R2에는 쓰기만 하는 권한이 없어요. 지우기는 버킷 잠금이 막아요). 잠금 규칙은 토큰과 상관없어 다시 걸 필요가 없어요. 발급 뒤 파일 수정 → `sudo systemctl start studybot-backup.service` → 성공 알림 확인 |
| 운영 채널 웹훅 주소 (백업·서버 스크립트) | `ops.env` `OPS_DISCORD_WEBHOOK_URL` | 없음 | 디스코드 채널 설정에서 새 웹훅 만들기 → 파일 수정 → 백업을 한 번 돌려 알림이 오는지 확인 → 옛 웹훅 삭제 |
| 운영 채널 웹훅 주소 (앱) | `app.env` `STUDYBOT_OPS_DISCORD_WEBHOOK_URL` | app | 디스코드 채널 설정에서 앱용 새 웹훅 만들기 → 파일 수정 → app 다시 만들기 → 아래 '확인 방법' → 옛 웹훅 삭제. 비어 있거나 디스코드 웹훅 주소가 아니면 앱이 뜨지 않아요. 옛 웹훅을 먼저 지우면 그동안 생긴 알림은 `FAILED`로 남고 새 주소로 다시 보내지 않아요. 화면 `/admin/ops`의 못 보낸 알림 수로 알 수 있어요 (S24) |
| 운영 채널 웹훅 주소 (외부 헬스체크) | 서버에 없어요. UptimeRobot에만 있어요 | 없음 | 디스코드 채널 설정에서 UptimeRobot용 새 웹훅 만들기 → UptimeRobot의 Integrations & API → Discord에 새 주소를 넣고, 모니터의 알림 대상에서 옛 연동을 빼서 새 연동만 남기기(둘 다 있으면 새 주소가 틀려도 옛 연동의 알림이 와서 맞는 것처럼 보여요) → `deploy/README.md` '처음 적용하기' 16번의 '확인'으로 알림이 오는지 보기(**끝나면 모니터의 주소를 되돌려요**) → 옛 웹훅과 UptimeRobot의 옛 연동 삭제. 알림이 오지 않으면 지우지 말고, 모니터의 주소를 되돌리고 옛 연동을 다시 넣은 뒤 원인부터 고쳐요. 그대로 두면 멈춤 알림이 오지 않아요 |
| 백업 암호화 키 (age) | 서버에는 공개키만: `/etc/studybot/backup-recipients.txt` | 없음 | 오프라인 PC에서 `age-keygen -o 새키.txt`로 새 짝을 만들고, 공개키(`age1…`)를 서버 파일에 넣어요. 옛 백업(최대 30일)은 옛 개인키로만 풀려요. 개인키가 새어 나간 거라면 R2의 옛 백업은 이미 노출된 것으로 보고 지울지 정해요. 29일 안의 백업은 버킷 잠금이 지키고 있어서, 지우려면 대시보드에서 잠금 규칙을 먼저 지우고 지운 뒤 규칙을 다시 걸어요(`deploy/README.md` 처음 적용 10번). 아니면 옛 개인키를 30일 더 보관해요 |
| 카카오 앱 대표 어드민 키 (S29, 선택) | `app.env` `KAKAO_PRIMARY_ADMIN_KEY` | app | 카카오 디벨로퍼스의 [앱] → [어드민 키]에서 대표 키의 [복제 키 생성](사용 가능 API와 호출 허용 IP는 그대로 복제돼요) → 새 키를 대표 키로 바꾸기 → 파일 수정 → app 다시 만들기 → 아래 '확인 방법' → 옛 키 삭제. **유출이 의심되면** 대표 키를 바꾸자마자 옛 키부터 삭제하고 파일을 고쳐요. 대표 키는 지울 수 없어서 바꾸는 것이 먼저예요 (9.6). 대표 키를 바꾼 때부터 app을 다시 만들 때까지의 공유와, 그 전에 받은 카드(2분까지)로 한 공유는 세지 못해요. 방장 공유율만 낮아지고 다른 기능에는 영향이 없어요. 비우면 앱은 뜨고 공유 결과만 받지 않아요 |
| 디스코드 애플리케이션 client secret (S30, 선택) | 서버에 없어요. 명령을 등록할 때 사람이 넣어요 | 없음 | 디스코드 개발자 포털에서 새로 만들어요. 옛 값은 그때부터 못 써요. 앱과 서버는 바꿀 것이 없어요. 유출이 의심되면 새로 만든 뒤 `deploy/scripts/register-discord-commands.sh`를 다시 돌려요. 이 값을 가진 사람은 명령 목록을 바꿀 수 있어요 |
| 디스코드 애플리케이션 공개키 (S30, 선택) | `app.env` `DISCORD_PUBLIC_KEY` | app | 비밀이 아니에요. 애플리케이션을 새로 만들었을 때만 바꿔요 (`deploy/README.md`의 S30 절) |
| 카카오 JavaScript 키 | 프론트 (공개 값) | — | 비밀이 아니에요. 카카오 디벨로퍼스에서 등록 도메인 제한만 확인해요 (9.6) |

## 확인 방법

- **앱이 새 값으로 떴나:** `cd /opt/studybot/repo/deploy && sudo docker compose --env-file /var/lib/studybot/images.env -f compose.yaml exec -T web wget -q -O - http://127.0.0.1:8080/actuator/health`이 `"status":"UP"`이고, `sudo docker compose … logs --since 10m app`에 시작 오류가 없어요. VAPID 키·암호화 키·화면 주소·앱 운영 웹훅 주소가 틀리면 앱이 뜨지 않아요(9.6).
- **DB 비밀번호:** 앱 health가 UP이면 앱 계정은 맞아요. 마이그레이션 계정은 앱 로그의 Flyway 줄(`Successfully validated`)로, 백업 계정은 백업 성공 알림으로 확인해요.
- **GitHub App 키:** 테스트 레포에 커밋을 push해 인증이 되는지(웹훅 처리 중 설치 토큰 발급) 보고, 로그에 GitHub 인증 오류가 없는지 봐요.
- **웹훅 시크릿:** GitHub App 설정 → Advanced → Recent Deliveries에서 교체 뒤 전달이 2xx예요. 401이면 서명이 맞지 않는 거예요.
- **client secret:** 시크릿 창에서 로그인해 봐요.
- **Tunnel 토큰:** 바깥에서 `https://<운영 도메인>/actuator/health`가 UP이고, Cloudflare의 Tunnel 상태가 정상(HEALTHY)이에요.
- **R2 키, 운영 웹훅:** `sudo systemctl start studybot-backup.service` 뒤 운영 채널에 '✅ 백업 성공'이 오고, `journalctl -u studybot-backup -n 50`에 오류가 없어요.
- **앱 운영 웹훅:** 디스코드 채널 설정의 웹훅 목록에서 새 웹훅이 운영 채널에 있는지 보고, 앱 로그에 `운영 채널`로 시작하는 ERROR가 없는지 봐요. 앱은 문제가 있을 때만 보내서 바로 오는 메시지가 없는 게 정상이에요.
- **카카오 대표 어드민 키:** `deploy/README.md`의 S29 절 4·5번과 같아요. [웹훅 테스트]로 보낸 뒤 앱 로그에 `카카오톡 공유 결과를 세지 않아요`가 새로 생기면 맞는 거예요. `401로 거절했어요`가 생기면 키가 달라요.
- **마지막으로:** 옛 값을 폐기했는지(GitHub의 옛 키·secret, R2 옛 토큰, 디스코드 옛 웹훅, 카카오 옛 어드민 키) 다시 봐요.
