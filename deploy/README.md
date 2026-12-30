# deploy: 서버에 적용하는 배포 산출물 (S17)

운영 구성은 `docs/spec/infra.md` 9장, 배포 구성을 고른 근거는 결정 제안서 013이에요. 이 디렉터리는 사람이 서버에 적용만 하면 돌게 만든 파일들이에요 (H-07). 에이전트는 실제 서버·계정·비밀값에 손대지 않았어요.

```
GitHub master ─CI─▶ GHCR (studybot:<sha>, studybot-web:<sha>, 둘 다 :prod)
                         ▲ 1분마다 확인 (studybot-deploy.timer → scripts/deploy.sh)
서버: cloudflared ─▶ web(Nginx + 프론트) ─▶ app(Spring) ─▶ Supabase
      매일 04시 studybot-backup.timer → scripts/backup.sh → R2
```

| 파일 | 내용 |
|---|---|
| `compose.yaml` | cloudflared + web + app. 호스트 포트 없음, docker.sock 없음 (9.6 '컨테이너') |
| `env/*.env.example` | 서버 env 파일의 예시. 값은 모두 자리 표시예요. 실제 파일은 레포에 넣지 않아요 |
| `web/` | web 이미지(Nginx + 프론트 빌드)의 Dockerfile과 Nginx 설정. 앱 이미지는 레포 루트 `Dockerfile` |
| `scripts/deploy.sh` | 배포 타이머: prod 태그가 바뀌면 교체, health 확인, 실패하면 직전 버전으로 (9.2) |
| `scripts/backup.sh` | 백업: pg_dump → age → R2 (9.6) |
| `scripts/notify.sh` | 운영 채널(디스코드) 알림. 위 두 스크립트가 써요 |
| `scripts/check-compose.sh` | Compose 구성 검사(CI가 돌림) |
| `scripts/register-discord-commands.sh`, `discord/commands.json` | 디스코드 명령 등록과 명령 정의 (S30). 사람이 자기 PC에서 돌려요 |
| `systemd/studybot-*` | 배포 1분 타이머, 백업 04시 타이머 |
| `systemd/journald-studybot.conf` | 서버 로그의 보관 기간(30일)과 크기 상한 (9.8) |
| `db/roles.sql`, `db/schema.sql` | DB 역할 셋(마이그레이션·앱·백업)과 스키마·기본 권한 (9.4) |

## 서버 파일 위치

| 위치 | 내용 | 권한 |
|---|---|---|
| `/opt/studybot/repo` | 이 레포의 clone. systemd 유닛이 여기의 스크립트를 실행해요 | root |
| `/etc/studybot/app.env` | 앱 환경 변수 (`env/app.env.example`) | 600 root:root |
| `/etc/studybot/tunnel.env` | Tunnel 토큰 (`env/tunnel.env.example`) | 600 root:root |
| `/etc/studybot/ops.env` | 배포·백업 스크립트의 운영 채널 알림 주소 (`env/ops.env.example`) | 600 root:root |
| `/etc/studybot/backup.env` | 백업 스크립트만 읽는 값: 백업 DB 계정, R2 (`env/backup.env.example`) | 600 root:root |
| `/etc/studybot/secrets/github-app-private-key.pem` | GitHub App private key (PKCS#1 PEM 그대로) | 400, 10001:10001 (앱 컨테이너 사용자) |
| `/etc/studybot/secrets/supabase-ca.crt` | Supabase CA 인증서 (`sslmode=verify-full`) | 644 |
| `/etc/studybot/backup-recipients.txt` | 백업 암호화 age 공개키(`age1…`, 한 줄에 하나). 개인키는 오프라인 | 644 |
| `/etc/systemd/journald.conf.d/zz-studybot.conf` | 로그 보관 설정 (`systemd/journald-studybot.conf`) | 644 |
| `/var/lib/studybot/` | 배포 상태(`images.env` 지금 짝, `images.previous.env` 직전 짝, `images.failed.env` 실패한 짝, `images.unverified.env` 서명을 확인하지 못했다고 알린 짝), 잠금 파일 | 700 root |

env 파일을 나눈 건 저마다 자기 비밀만 보게 하려고요. 앱은 백업 계정 비밀번호·R2 키를 보지 못하고, cloudflared는 앱 비밀을 보지 못해요 (사람이 정함, 2026-12-04 S17 세션). 1분마다 도는 배포 작업도 백업의 비밀을 받지 않아요 (사람이 정함, 2026-12-27).

## 처음 적용하기 (H-07)

계정·서버 준비(9.6 '계정', '서버 (OS)': 2단계 인증, SSH 키만, Lightsail 방화벽 22번만, 자동 보안 업데이트, 스왑)는 끝났다고 봐요. Ubuntu 24.04 LTS 기준이에요.

**AWS 예산 알림**은 AWS 계정을 만든 바로 뒤, 서버를 만들기 전에 해요 (월 $15, 9.5). 아직 안 했으면 지금 해요.

- Billing and Cost Management → Budgets → Create budget → **Customize (advanced)** → Cost budget을 골라요.
- Period는 Monthly, Budget renewal type은 Recurring, Budgeting method는 Fixed, 금액은 15예요. 범위(Budget scope)는 바꾸지 않아요.
- Add an alert threshold로 알림을 둘 넣고, 둘 다 받을 메일 주소를 적어요. 하나는 `100` % of budgeted amount에 **Actual**(실제로 넘음), 하나는 `100` % of budgeted amount에 **Forecasted**(넘을 것으로 보임)예요. Forecasted는 사용 기록이 5주쯤 쌓인 뒤부터 와요.
- 동작(actions)은 붙이지 않고 Create budget을 눌러요.
- 만든 예산에서 받을 주소의 상태를 봐요. **Pending이면 확인 메일의 링크를 12시간 안에 열어요.** 그 AWS 계정에 로그인한 브라우저에서 열어야 해요. 확인하지 않은 주소에는 알림이 오지 않아요. 늦었으면 Resend verification으로 다시 받아요. 이 계정에서 이미 확인한 주소에는 메일이 오지 않고 바로 켜져요.
- 알림일 뿐 요금을 막지는 않아요. 예산 정보는 하루에 많아야 세 번 바뀌어서 몇 시간 늦게 올 수 있어요.
- 근거: AWS 문서 [Creating a cost budget](https://docs.aws.amazon.com/cost-management/latest/userguide/create-cost-budget.html), [Adding email recipients](https://docs.aws.amazon.com/cost-management/latest/userguide/budgets-email-recipients.html), [Best practices](https://docs.aws.amazon.com/cost-management/latest/userguide/budgets-best-practices.html)(예측에 필요한 5주), [Managing your costs](https://docs.aws.amazon.com/cost-management/latest/userguide/budgets-managing-costs.html)(하루 세 번)

나머지는 번호 순서대로 해요.

1. **패키지:** Docker Engine과 Compose 플러그인은 Docker 공식 apt 저장소로 설치해요([Install Docker Engine on Ubuntu](https://docs.docker.com/engine/install/ubuntu/)). 나머지는 apt로 설치해요.

   ```bash
   sudo apt-get install -y age curl git
   docker compose version && age --version && curl --version | head -1   # curl 7.75 이상(--aws-sigv4)
   ```

2. **레포 clone:**

   ```bash
   sudo git clone https://github.com/Duskafka/codingtest-harness.git /opt/studybot/repo
   ```

3. **디렉터리:**

   ```bash
   sudo install -d -m 755 /etc/studybot /etc/studybot/secrets
   sudo install -d -m 700 /var/lib/studybot
   ```

4. **Supabase CA 인증서:** Supabase 대시보드의 Database 설정 → SSL Configuration에서 인증서를 내려받아 넣어요. 앱과 아래 DB 역할 작업이 이 인증서로 서버를 확인해요(`sslmode=verify-full`, 9.4).

   ```bash
   sudo install -m 644 <내려받은 인증서>.crt /etc/studybot/secrets/supabase-ca.crt
   ```

5. **DB 역할 (Supabase):** 앱 테이블을 만들기 전, 첫 배포 전에 한 번 해요. 관리 계정(`postgres`)으로 psql에 들어가 `db/roles.sql`을 돌리고, 세 계정의 비밀번호를 `\password`로 넣어요. 비밀번호 셋은 새로 만들어 비밀번호 관리자에 둬요.

   ```bash
   sudo docker run --rm -it -v /opt/studybot/repo/deploy/db:/db:ro \
     -v /etc/studybot/secrets/supabase-ca.crt:/ca.crt:ro postgres:17 \
     psql "host=<Session pooler 호스트> port=5432 dbname=postgres user=postgres.<프로젝트 ref> sslmode=verify-full sslrootcert=/ca.crt"
   ```

   관리 계정 비밀번호는 psql이 물어봐요. 들어가면 차례로 입력해요. `\password`는 입력을 화면에 보이지 않게 두 번 받고 해시만 서버로 보내요. 비밀번호를 SQL 문장이나 명령 인자에 넣지 않아요(서버 로그와 `ps`에 남을 수 있어요, 9.6).

   ```text
   \set ON_ERROR_STOP on
   \i /db/roles.sql
   \password studybot_migrator
   \password studybot_app
   \password studybot_backup
   \q
   ```

   'no privileges were granted' 경고는 괜찮아요(`schema.sql`의 주석). Supabase 쪽 설정(Data API 끄기, SSL 강제, IP 제한)은 9.4와 9.10을 따라요.
6. **GitHub App private key:**

   ```bash
   sudo install -o 10001 -g 10001 -m 400 <내려받은 키>.pem /etc/studybot/secrets/github-app-private-key.pem
   ```

7. **env 파일:** 예시를 복사하고 값을 채워요. 각 값의 뜻은 예시 파일의 주석과 9.6 '비밀 관리'에 있어요. 앱은 VAPID 키, 디스코드 암호화 키, 앱용 운영 채널 웹훅 주소(`STUDYBOT_OPS_DISCORD_WEBHOOK_URL`, S24), 화면 주소가 없거나 틀리면 뜨지 않아요. 카카오 키(`KAKAO_PRIMARY_ADMIN_KEY`, S29)와 디스코드 명령의 공개키(`DISCORD_PUBLIC_KEY`, S30)는 비워 둬도 돼요.

   ```bash
   for f in app tunnel ops backup; do sudo install -m 600 /opt/studybot/repo/deploy/env/$f.env.example /etc/studybot/$f.env; done
   sudoedit /etc/studybot/app.env /etc/studybot/tunnel.env /etc/studybot/ops.env /etc/studybot/backup.env
   ```

8. **백업 암호화 키:** 개인키가 있는 오프라인 PC에서 `age-keygen -o studybot-backup.key`로 짝을 만들고, 출력의 공개키(`age1…`)만 서버에 넣어요. 개인키는 서버에 두지 않아요.

   ```bash
   echo 'age1…' | sudo tee /etc/studybot/backup-recipients.txt
   ```

9. **Cloudflare Tunnel:** Zero Trust에서 Tunnel을 만들고(대시보드 관리 방식) 토큰을 `tunnel.env`에 넣어요. 공개 호스트 이름은 운영 도메인 → 서비스 `http://web:8080`이에요(cloudflared가 같은 Docker 네트워크에서 `web`을 찾아요). `/admin/*`에는 Cloudflare Access를 걸어요(api.md 4.5, 결정 012). 운영 지표 화면 `/admin/ops`도 여기에 들어가요(S24). Bot Fight Mode는 꺼요(9.10, 웹훅이 막혀요).
    - 요청 수 제한 규칙을 하나 걸어요(infra.md 9.5, 무료 플랜은 1개). 도메인의 Security rules → Create rule → Rate limiting rules에서 조건은 URI Path가 `/api/`, `/oauth2/`, `/login/` 중 하나로 시작(뒤의 둘은 GitHub 로그인 주소. 사람이 정함, 2026-12-26), 세는 기준은 IP, 10초에 100번, 넘으면 Block, 막는 시간은 10초예요(사람이 정함, 2026-12-23 "10초에 100번"). 규칙이 하나라 세 경로의 요청을 함께 세요. `/webhooks/*`는 조건에 넣지 않아요(웹훅이 막혀요). 초대 미리보기처럼 로그인 없이 열리는 API의 IP 제한은 이 규칙뿐이에요(security.md 9.7).
    - 조건은 Edit expression을 눌러 아래를 그대로 붙여 넣어요. 저장한 뒤 규칙이 켜져 있는지 봐요.

      ```text
      starts_with(http.request.uri.path, "/api/") or starts_with(http.request.uri.path, "/oauth2/") or starts_with(http.request.uri.path, "/login/")
      ```

    - 근거: Cloudflare 문서 [Create a rate limiting rule in the dashboard](https://developers.cloudflare.com/waf/rate-limiting-rules/create-zone-dashboard/), [Rate limiting rules](https://developers.cloudflare.com/waf/rate-limiting-rules/)의 플랜 표(Free: 규칙 1개, 조건에 Path를 쓸 수 있음, IP로만 셈, 세는 기간과 막는 시간 10초). 조건을 `or`로 잇는 것과 `starts_with()`는 [Operators](https://developers.cloudflare.com/ruleset-engine/rules-language/operators/), [Functions](https://developers.cloudflare.com/ruleset-engine/rules-language/functions/).
    - **Always Use HTTPS를 켜요** (9.5). SSL/TLS → Overview에서 암호화 모드가 Off가 아닌지 보고, SSL/TLS → Edge Certificates에서 켜요. Off면 이 항목이 보이지 않아요. 이 도메인의 하위 도메인 모두에 걸리니, HTTP로만 여는 다른 사이트가 있으면 먼저 HTTPS로 바꿔요. HSTS는 같은 화면에 있지만 HTTPS로 열리는 것을 본 뒤에 켜요(15번). 근거: Cloudflare 문서 [Always Use HTTPS](https://developers.cloudflare.com/ssl/edge-certificates/additional-options/always-use-https/)
10. **R2:** 백업 버킷을 만들고 규칙 두 개를 걸어요. 둘 다 접두사 `studybot/`에 걸어요(사람이 정함, 2026-12-05 "잠금 29일 + 수명 주기 30일").
    - **수명 주기(Object lifecycle rules):** 올린 지 30일 지난 객체를 지워요(9.6). 보통 만료 뒤 24시간 안에 지워져요.
    - **버킷 잠금(Bucket lock rules):** 기간 29일(Age). 이 기간에는 어떤 키로도 객체를 지우거나 덮어쓰지 못하고, 수명 주기보다 우선해요. 잠금을 하루 짧게 둬서 두 규칙이 부딪히지 않아요.
    - **API 토큰:** 그 버킷 하나로 범위를 좁힌 **Object Read & Write**로 만들어 `backup.env`에 넣어요. R2 토큰에는 '쓰기만' 하는 권한이 없어 이 키도 지우기 요청은 보낼 수 있지만, 잠금이 최근 29일치를 지켜요. 잠금 규칙은 버킷 설정이라 대시보드나 Admin Read & Write 토큰(Wrangler·API)으로만 바꿀 수 있어요. 그래서 서버가 털려도 이 키로는 잠금을 풀지 못해요.
    - **확인:** `backup.env`를 채운 뒤 서버에서 아래를 통째로 붙여 넣어요. 시험 파일을 올리고 같은 키로 지워 봐요.
        - `PUT 200`, `DELETE 409`가 나와야 해요. 409(`ObjectLockedByBucketPolicy`)는 잠금이 지우기를 막았다는 뜻이에요.
        - DELETE가 204 같은 2xx면 잠금이 안 걸린 거예요. 규칙과 접두사를 다시 보세요.
        - 403이나 000이면 키나 주소가 틀린 거예요. `backup.env` 값은 예시처럼 따옴표 없이 적었다고 봐요.
        - 시험 파일 이름에 시각을 넣어 다시 돌려도 덮어쓰지 않아요. 덮어쓰기도 잠금이 막아요. 시험 파일은 30일 뒤 수명 주기가 지워요.

      ```bash
      sudo bash <<'EOF'
      v() { grep -m1 "^$1=" /etc/studybot/backup.env | cut -d= -f2-; }
      ep=$(v R2_ENDPOINT); url="${ep%/}/$(v R2_BUCKET)/studybot/lock-check-$(date -u +%Y%m%dT%H%M%SZ).txt"
      r2() { printf 'user = "%s:%s"\n' "$(v R2_ACCESS_KEY_ID)" "$(v R2_SECRET_ACCESS_KEY)" | curl -sS -K - --aws-sigv4 'aws:amz:auto:s3' -o /dev/null -w "$1 %{http_code}\n" "${@:2}"; }
      f=$(mktemp); printf 'bucket lock check\n' > "$f"
      r2 PUT -H "x-amz-content-sha256: $(sha256sum "$f" | cut -d ' ' -f 1)" -T "$f" "$url"
      r2 DELETE -H "x-amz-content-sha256: $(printf '' | sha256sum | cut -d ' ' -f 1)" -X DELETE "$url"
      rm -f "$f"
      EOF
      ```

      `backup.env`는 root만 읽어서 `sudo bash`로 돌려요. 키는 백업 스크립트처럼 curl 설정(`-K -`)으로 넘겨서 명령 인자에 드러나지 않아요. `backup.env`의 다른 값(비밀번호의 특수 문자 등)은 읽지 않아요.
    - **업로드 실패 알림이 왔는데 백업이 있을 때:** 백업 스크립트는 업로드를 3번까지 다시 보내요. 첫 업로드가 저장됐는데 응답만 잃으면, 다시 보낸 업로드가 같은 키를 덮어쓰는 셈이라 잠금에 막혀 409가 나요. 그러면 '❌ 백업 실패 (R2 업로드)'가 와도 백업은 있어요. 이 알림이 오면 먼저 대시보드에서 그 시각의 객체가 있는지 봐요.
    - **버킷을 비우거나 지울 때:** 잠금 규칙이 있으면 버킷을 비우지 못해요. 대시보드에서 잠금 규칙부터 지워요.
    - 근거: Cloudflare 문서 [Bucket locks](https://developers.cloudflare.com/r2/buckets/bucket-locks/)("Bucket lock rules take precedence over lifecycle rules", 막힌 요청은 HTTP 409 `ObjectLockedByBucketPolicy`), [Object lifecycles](https://developers.cloudflare.com/r2/buckets/object-lifecycles/), [API 토큰 권한](https://developers.cloudflare.com/r2/api/tokens/)
11. **GHCR 패키지가 공개인지 확인:** master에 처음 병합되면 CI가 `ghcr.io/duskafka/studybot`과 `ghcr.io/duskafka/studybot-web`을 만들어요. 서버는 로그인하지 않고 받으니 두 패키지의 visibility가 **Public**이어야 해요(사람이 정함, 2026-12-04 S17 세션). 2026-12-05 첫 master 실행에서 두 패키지는 이미 공개로 만들어졌어요. GitHub의 각 패키지 설정에서 Public인지 보고, Private이면 Public으로 바꿔요.
12. **로그 보관과 systemd 타이머:** 컨테이너 로그는 서버의 journald에 모이고, 이 설정이 30일 안에 지워요(security.md 9.8). 타이머가 컨테이너를 띄우기 전에 넣어요. SSH 접속 같은 서버의 다른 시스템 로그도 같은 기간에 지워져요. 파일 이름의 `zz-`를 빼면 우분투의 기본 설정(`syslog.conf`)이 나중에 읽혀서, `/var/log/syslog`에 한 벌이 더 쌓이고 30일을 넘겨 남아요.

    ```bash
    sudo install -D -m 644 /opt/studybot/repo/deploy/systemd/journald-studybot.conf /etc/systemd/journald.conf.d/zz-studybot.conf
    sudo systemctl restart systemd-journald
    systemd-analyze cat-config systemd/journald.conf | grep -E '^(Storage|Max|SystemMaxUse|ForwardToSyslog)'
    ```

    `Storage`, `MaxFileSec`, `MaxRetentionSec`, `SystemMaxUse`가 보이고 **맨 마지막 줄이 `ForwardToSyslog=no`**면 돼요. 이 설정을 넣기 전에 `/var/log/syslog`와 `/var/log/auth.log`에 쌓인 것은 남아요. 컨테이너를 띄우기 전이라 사용자의 정보는 없어요.

    이어서 타이머를 켜요.

    ```bash
    sudo cp /opt/studybot/repo/deploy/systemd/studybot-* /etc/systemd/system/
    sudo systemctl daemon-reload
    sudo systemctl enable --now studybot-deploy.timer studybot-backup.timer
    systemctl list-timers 'studybot-*'
    ```

13. **첫 배포 확인:** 타이머가 1분 안에 prod 태그를 받아 띄워요. 바로 보려면 직접 실행해요.

    ```bash
    sudo systemctl start studybot-deploy.service; journalctl -u studybot-deploy -n 50 --no-pager
    curl -s https://<운영 도메인>/actuator/health
    ```

    운영 채널에 '✅ 배포 성공'이 와요. 첫 배포가 실패하면 되돌릴 버전이 없어서 '❌'와 함께 멈춰요. 컨테이너 로그(아래 '자주 쓰는 명령')를 봐요. '🚨'가 오면 아직 아무것도 뜨지 않은 거예요. 아래 ''CI의 서명을 확인하지 못해 배포하지 않았어요' 알림이 왔을 때'를 따라요.
14. **백업 확인:** `sudo systemctl start studybot-backup.service` 뒤 '✅ 백업 성공'이 오는지, 그 파일이 `docs/ops/runbooks/restore.md`의 연습대로 풀리는지 봐요(9.10).
15. **HSTS:** 13번에서 `https://<운영 도메인>`이 열리는 것을 본 다음에 켜요. 처음에는 한 달로 켜고, 문제가 없으면 12개월로 올려요(9.5, 기간은 사람이 정함 2026-12-29).
    - **켜기 전에** 아래 명령에서 `200` 줄만 나오는지 봐요. `strict-transport-security`도 나오면 앱이 이미 다른 HSTS를 보내고 있는 거예요. 켜지 말고 개발자에게 알려 그것부터 고쳐요. 200이 아니거나 아무것도 나오지 않으면 13번부터 다시 봐요.

      ```bash
      curl -sI https://<운영 도메인>/actuator/health | grep -iE '^(HTTP|strict-transport-security)'
      ```

    - SSL/TLS → Edge Certificates → HTTP Strict Transport Security (HSTS) → **Enable HSTS**. 안내를 읽고 I understand → Next를 눌러요.
    - Max Age Header는 **1개월**(2592000), Apply HSTS policy to subdomains(includeSubDomains)는 **Off**, Preload는 **Off**예요. No-Sniff Header도 Off로 둬요. 같은 헤더를 Nginx가 이미 붙여요. Save를 눌러요.
    - **확인:** 첫 줄은 `https://`로 넘기는 `location`이, 나머지 둘은 `max-age=2592000`만 있는 값이 나와야 해요. 화면(`/`)과 앱(`/actuator/health`)을 따로 봐요. `includeSubDomains`나 `preload`가 보이면 위 설정을 다시 봐요.

      ```bash
      curl -sI http://<운영 도메인>/ | grep -i '^location'
      curl -sI https://<운영 도메인>/ | grep -i '^strict-transport-security'
      curl -sI https://<운영 도메인>/actuator/health | grep -i '^strict-transport-security'
      ```

    - **한 달 뒤 12개월로:** 켠 날짜를 달력에 적어 둬요. 그동안 인증서 오류나 HTTPS로 열리지 않는 문제가 없었으면, 같은 화면에서 Max Age Header만 **12개월**로 바꾸고 위 확인을 다시 해요. `max-age`가 커지고 나머지는 그대로여야 해요. 문제가 있었으면 한 달로 두고 원인부터 고쳐요.
    - **켜 둔 동안 하지 않을 것:** Cloudflare 프록시 끄기(DNS only, Pause), 네임서버를 Cloudflare 밖으로 옮기기, 암호화 모드를 Off로 바꾸기, HTTPS를 HTTP로 넘기기. 한 번 들어온 브라우저는 `max-age` 동안 HTTPS로만 열어서, 그동안 화면이 열리지 않아요. HTTPS를 꺼야 하면 Max Age Header를 0(Disable)으로 바꾸고, 그전 `max-age`만큼 지난 뒤에 꺼요.
    - 근거: Cloudflare 문서 [HTTP Strict Transport Security (HSTS)](https://developers.cloudflare.com/ssl/edge-certificates/additional-options/http-strict-transport-security/)
16. **외부 헬스체크:** UptimeRobot 무료 플랜이 5분마다 바깥에서 보고, 멈추면 운영 채널에 알려요(9.5, 9.9. 서비스와 간격은 사람이 정함 2026-12-29).
    - 디스코드 운영 채널에 UptimeRobot용 웹훅을 하나 더 만들어요. 서버용(`ops.env`), 앱용(`app.env`)과 따로 둬서, 주소가 새면 이것만 지우고 새로 만들어요. 이 주소는 UptimeRobot에만 넣어요.
    - UptimeRobot에 가입하고 Integrations & API → Discord의 **Add**에 웹훅 주소를 붙여 넣어요. 받을 이벤트는 멈춤(Down)과 되살아남(Up)을 골라 저장해요.
    - 새 모니터를 만들어요. 종류는 HTTP(S), 주소는 `https://<운영 도메인>/actuator/health`, 간격은 5분, 알림은 방금 만든 디스코드예요.
    - 이 주소는 로그인 없이 200을 주고, 앱이나 DB가 멈추면 5xx를 줘요. 첫 화면(`/`)은 앱이 멈춰도 Nginx가 200을 주니 쓰지 않아요.
    - **확인:** 모니터가 Up이 되면 주소를 잠깐 `https://<운영 도메인>/actuator/health-test`(없는 주소라 404)로 바꿔요. 다음 확인 때 운영 채널에 멈춤 알림이 와야 해요. 주소를 되돌리면 되살아남 알림이 와요. 서비스를 멈추지 않고 볼 수 있어요. **주소를 꼭 되돌려요.**
    - 배포로 앱이 바뀌는 수십 초와 확인하는 때가 겹치면 멈춤과 되살아남이 잇따라 올 수 있어요. 5분보다 짧은 장애는 놓칠 수 있어요.
    - 근거: UptimeRobot [요금](https://uptimerobot.com/pricing/)(무료: 5분 간격), [연동 안내](https://help.uptimerobot.com/en/articles/11361285-uptimerobot-integrations-basic-information-overview)(무료 플랜에 디스코드 포함), [Discord 연동](https://uptimerobot.com/integrations/discord-integration/). 새 모니터를 만드는 화면의 칸 이름과 404를 멈춤으로 세는 것은 문서에서 찾지 못해 추측이에요.

그다음은 9.10 '운영 시작 전 점검표'를 따라가요.

## 서버 파일 바꾸기

배포 타이머는 이미지(app·web)만 바꿔요. 이 디렉터리의 Compose, 스크립트, systemd 유닛이 바뀌면 사람이 서버에 반영해요 (사람이 정함, 2026-12-04 S17 세션 "사람이 수동 반영"). Nginx 설정은 web 이미지에 들어 있어서 따로 할 일이 없어요.

```bash
sudo systemctl stop studybot-deploy.timer          # 반영하는 동안 배포가 끼어들지 않게
cd /opt/studybot/repo && sudo git pull --ff-only
git log --oneline -5 -- deploy/                    # 무엇이 바뀌었나
# systemd 유닛이 바뀌었으면
sudo cp deploy/systemd/studybot-* /etc/systemd/system/ && sudo systemctl daemon-reload
# journald-studybot.conf가 바뀌었으면 '처음 적용하기' 12번의 로그 보관 명령을 다시
# compose.yaml이 바뀌었으면 지금 짝으로 다시 맞춘다
sudo docker compose --env-file /var/lib/studybot/images.env -f deploy/compose.yaml up -d --remove-orphans
sudo systemctl start studybot-deploy.timer
```

`env/*.env.example`에 새 변수가 생겼으면 서버의 env 파일에도 더한 뒤 해당 컨테이너를 다시 만들어요(`docs/ops/runbooks/secret-rotation.md` '공통' 4번). 새 예시 파일이 생겼으면 유닛을 복사하기 전에 서버에 그 env 파일부터 만들어요. 유닛이 읽을 파일이 없으면 systemd가 스크립트를 시작하지 못해서 실패 알림도 오지 않아요.

## S24 배포 전 한 번: 앱용 운영 채널 웹훅

S24부터 앱이 운영 채널로 직접 알려요 (9.9). 서버를 처음 만들 때는 '처음 적용'의 env 파일(7번)에서 함께 넣으니 이 절은 건너뛰어요. S24 이전 버전이 이미 돌고 있는 서버에서는 **아래를 하지 않고 S24 버전을 배포하면 새 버전이 뜨지 않아서, 배포 타이머가 이전 버전으로 되돌리고 운영 채널에 실패를 알려요.**

1. 운영 채널에 타이머용(`ops.env`)과 따로 웹훅을 하나 더 만들어요 (H-13).
2. 서버의 `app.env`에 `STUDYBOT_OPS_DISCORD_WEBHOOK_URL=<웹훅 주소>`를 더해요. 지금 버전은 이 값을 쓰지 않으니 컨테이너를 다시 만들지 않아도 돼요.
3. S24 버전을 배포하고 배포 성공 알림을 봐요. 이미 배포해서 실패했다면 값을 넣은 뒤 `/var/lib/studybot/images.failed.env`를 지우면 배포 타이머가 다시 시도해요.
4. 관리자 계정으로 `https://<운영 도메인>/admin/ops`를 열어 봐요. 첫 주에는 앱이 재는 지표가 '기록 없음'이에요.

## S29 배포 뒤 아무 때나: 카카오톡 공유 결과 (선택)

방장 공유율을 재고 싶을 때만 해요 (H-16). 하지 않아도 앱은 그대로 뜨고, `/admin/ops`의 방장 공유율이 '측정할 수 없음'으로 보일 뿐이에요.

1. 카카오 디벨로퍼스의 [앱] → [어드민 키]에서 대표 키의 [사용 가능 API]를 가장 좁게 고르고 [호출 허용 IP]에 서버 IP를 넣어요. 앱은 이 키로 카카오 API를 부르지 않아요 (9.6). 이 카카오 앱을 다른 곳에서도 쓰고 있으면, 그쪽에 필요한 API와 IP를 먼저 확인해요. 키가 맞혀 볼 수 없을 만큼 긴 무작위 값인지도 봐요. 토큰의 서명 키를 이 키에서 뽑아요.
2. 서버의 `app.env`에 `KAKAO_PRIMARY_ADMIN_KEY=<대표 어드민 키>`를 넣고 app 컨테이너를 다시 만들어요 (`docs/ops/runbooks/secret-rotation.md` '공통' 3·4번).
3. [앱] → [웹훅] → [카카오톡 공유 웹훅]에 `https://<운영 도메인>/webhooks/kakao-share`를 **POST**로 등록해요. GET으로 등록하면 채팅방 해시와 토큰이 주소에 붙고, 앱은 405로 거절해요.
4. 카카오 디벨로퍼스의 [도구] → [웹훅 테스트]에서 한 번 보내고 앱 로그를 봐요.

   ```bash
   cd /opt/studybot/repo/deploy
   sudo docker compose --env-file /var/lib/studybot/images.env -f compose.yaml logs --since 10m app | grep 카카오톡
   ```

    - `카카오톡 공유 결과를 세지 않아요`: 주소와 키가 맞아요. 테스트 요청에는 앱이 준 토큰이 없어서 세지 않아요. 까닭은 `토큰이 없거나 맞지 않아요`이고, 테스트에서 고른 채팅방이 '나와의 채팅'(`MemoChat`)이면 `나와의 채팅에 보냈어요`예요.
    - `카카오톡 공유 결과 웹훅을 401로 거절했어요`: 키가 달라요. 대표 키가 맞는지 봐요.
    - `카카오톡 공유 결과 웹훅을 400으로 거절했어요`(또는 413): 키는 맞는데 요청의 모양이 카카오 문서와 달라요. 그 로그를 개발자에게 알려요.
    - 아무것도 없음: 등록한 주소가 틀렸거나, POST가 아니라 GET으로 등록했거나(405), 키가 비어 있어서 404로 답한 거예요.
5. 방장이 오늘 현황에서 카카오톡으로 한 번 공유한 뒤, 수신함에 행이 생겼는지 봐요 (`docs/ops/runbooks/webhook-replay.md` '카카오톡 공유 결과 행'). '나와의 채팅'은 세지 않으니 다른 채팅방으로 보내요.

근거: 카카오 문서 [앱 설정](https://developers.kakao.com/docs/ko/app-setting/app)(어드민 키, 웹훅 등록), [카카오톡 공유 웹훅](https://developers.kakao.com/docs/ko/kakaotalk-share/callback), [웹훅 테스트](https://developers.kakao.com/docs/ko/tool/webhook-test)

## S30 배포 뒤 아무 때나: 디스코드 명령 (선택)

디스코드에서 `/현황`, `/면제`, `/연결`을 쓰고 싶을 때만 해요 (H-15). 하지 않아도 앱은 그대로 뜨고, 알림 설정 화면에 '디스코드 명령' 칸이 보이지 않을 뿐이에요. 스터디 채널의 자동 게시(S14)와는 따로예요.

**순서를 지켜요.** 주소를 저장할 때 디스코드가 바로 요청을 보내 확인하니, 서버에 공개키가 먼저 있어야 해요.

1. [디스코드 개발자 포털](https://discord.com/developers/applications)에서 애플리케이션을 만들어요. 이름은 명령 목록에 그대로 보여요. [General Information]의 Application ID와 Public Key를 적어 둬요. 둘 다 비밀이 아니에요.
2. [Installation]에서 Installation Contexts는 Guild Install만 켜고, Default Install Settings의 Scopes는 `applications.commands`만 골라요. `bot`은 필요 없어요.
3. 서버의 `app.env`에 `DISCORD_PUBLIC_KEY=<Public Key>`를 넣고 app 컨테이너를 다시 만들어요 (`docs/ops/runbooks/secret-rotation.md` '공통' 3·4번). 값의 모양이 틀리면 앱이 뜨지 않으니, 다시 만든 뒤 화면이 열리는지 봐요.
4. [General Information]의 Interactions Endpoint URL에 `https://<운영 도메인>/webhooks/discord`를 넣고 저장해요. 저장이 안 되면 앱 로그를 봐요.

   ```bash
   cd /opt/studybot/repo/deploy
   sudo docker compose --env-file /var/lib/studybot/images.env -f compose.yaml logs --since 10m app | grep '디스코드 상호작용'
   ```

    - `디스코드 상호작용을 401로 거절했어요`만 있고 저장도 안 됨: 공개키가 이 애플리케이션의 것이 아니거나 서버 시계가 5분 넘게 틀려요. 저장이 됐으면 이 줄은 정상이에요. 디스코드가 거절하는지 보려고 일부러 틀린 서명을 보내요.
    - 아무것도 없음: 주소가 틀렸거나 `DISCORD_PUBLIC_KEY`가 비어 있어서 404로 답한 거예요.
5. [Installation]의 Install Link를 열어 확인할 디스코드 서버에 설치해요. 그 서버의 '서버 관리' 권한이 있어야 해요.
6. 레포가 있는 PC에서 **그 서버에만** 명령을 등록해요. client secret은 [OAuth2]에 있어요. 스크립트가 물어보면 붙여 넣어요. 서버(`app.env`)나 채팅에는 남기지 않아요. 서버 ID는 디스코드 설정에서 개발자 모드를 켜고 서버 이름을 오른쪽 눌러 복사해요.

   ```bash
   deploy/scripts/register-discord-commands.sh <Application ID> <서버 ID>
   ```

7. 디스코드에서 확인해요. 웹의 알림 설정(`/notifications`)에서 연결 코드를 받아 `/연결`에 넣고, `/현황`과 `/면제`를 쳐 봐요. 답은 나에게만 보여요. `/면제`는 진짜로 면제권을 쓰니, 확인만 하려면 웹의 오늘 현황에서 마감 전에 취소해요.
8. 잘 되면 전역으로 등록하고, 6번에서 등록한 것은 지워요. 지우지 않으면 그 서버에는 같은 명령이 두 개씩 보여요.

   ```bash
   deploy/scripts/register-discord-commands.sh <Application ID>
   deploy/scripts/register-discord-commands.sh --clear <Application ID> <서버 ID>
   ```

그 뒤로는 `deploy/discord/commands.json`이 바뀐 버전을 배포했을 때만 8번의 첫 줄을 다시 돌려요. 다른 스터디의 디스코드 서버에는 5번의 링크로 설치해요.

**끌 때:** `app.env`의 `DISCORD_PUBLIC_KEY`를 비우고 app 컨테이너를 다시 만든 다음, `register-discord-commands.sh --clear <Application ID>`로 명령을 지워요. 지우지 않으면 명령이 계속 보이고, 치면 실패해요. 이미 연결한 사람은 알림 설정 화면에서 해제할 수 있어요.

근거: 디스코드 문서 [Getting Started](https://docs.discord.com/developers/quick-start/getting-started)(개발자 포털의 칸 이름, 설치 권한), [Interactions Overview](https://docs.discord.com/developers/interactions/overview)(주소를 저장할 때의 확인, 일부러 틀린 서명), [Application Commands](https://docs.discord.com/developers/interactions/application-commands)(등록, 서버 단위와 전역, 봇 없이 설치). client secret의 자리와 서버 ID를 복사하는 법은 문서에서 찾지 못해 추측이에요.

## S20 배포 뒤 한 번: 원장 백필

S20(원장)을 배포하기 전의 실패는 원장에 없어요. 배포가 성공한 뒤 관리자가 한 번 불러서 벌금(`CHARGE`)으로 옮겨요 (5.11, 사람이 정함 2026-12-21 S20 세션 "관리자 명령"). 판정할 때 쓴 규칙의 금액을 쓰고, 벌금 방식이 없던 날은 옮기지 않아요. 여러 번 불러도 같은 실패를 두 번 옮기지 않아요(T23).

1. 관리자 계정으로 로그인한 브라우저에서 `https://<운영 도메인>/admin/notifications?size=1`이 열리는지 보고, 그 탭의 개발자 도구 콘솔에서 실행해요 (`docs/ops/runbooks/rejudge.md` 3번과 같은 방법).

   ```js
   const xsrf = decodeURIComponent(document.cookie.split('; ').find((c) => c.startsWith('XSRF-TOKEN='))?.slice(11) ?? '');
   const res = await fetch('/admin/ledger/backfill', { method: 'POST', headers: { 'X-XSRF-TOKEN': xsrf } });
   console.log(res.status, await res.json());   // 200 {charged: 옮긴 수, skipped: 건너뛴 수, failed: 오류 수}
   ```

2. `failed`가 0이 아니면 앱 로그 `실패를 원장으로 옮기다 실패했어요: memberDay=…`를 보고 원인을 고친 뒤 다시 불러요.
3. 한 번 더 불러 `charged`가 0인지 보고, 판정과 원장이 맞는지 확인해요(Supabase SQL 편집기, 조회만). 두 값이 모두 0이에요.

   ```sql
   with charges as (
     select l.id, l.member_day_id,
            exists (select 1 from studybot.penalty_ledger r where r.member_day_id = l.member_day_id
                    and r.entry_type = 'REVERSAL' and r.id > l.id) as reversed
     from studybot.penalty_ledger l where l.entry_type = 'CHARGE')
   select (select count(*) from studybot.member_days md join studybot.study_rules ru on ru.id = md.rule_id
           where md.result = 'FAIL' and ru.penalty_type <> 'NONE'
             and not exists (select 1 from charges c where c.member_day_id = md.id and not c.reversed)) as fail_without_charge,
          (select count(*) from charges c join studybot.member_days md on md.id = c.member_day_id
           where not c.reversed and md.result <> 'FAIL') as charge_without_fail;
   ```

백업을 복원한 뒤에도 이 절을 다시 해요. S20 배포 전이나 백필 전에 만든 백업에는 실패의 벌금이 없어요 (`docs/ops/runbooks/restore.md` 5번).

S20 이전 버전으로 롤백했다가 다시 올릴 때는 순서가 있어요. 옛 버전은 계정을 삭제할 때 원장 메모를 지우지 않으니, 먼저 다시 올리기 직전에 앱을 멈추고 한 번 돌린 다음 prod 태그를 옮겨요. 멈춘 앱은 배포 타이머가 새 버전으로 띄워요. 앱을 켜 둔 채 돌리면 그 뒤에 삭제한 계정의 메모가 새 화면에 보일 수 있어요. 멈춘 동안 화면과 웹훅은 실패해요. 이미 올렸으면 바로 돌려요. 여러 번 돌려도 돼요.

```bash
cd /opt/studybot/repo/deploy
sudo docker compose --env-file /var/lib/studybot/images.env -f compose.yaml stop app
sudo docker run --rm -it -v /opt/studybot/repo/deploy/db:/db:ro \
  -v /etc/studybot/secrets/supabase-ca.crt:/ca.crt:ro postgres:17 \
  psql "host=<Session pooler 호스트> port=5432 dbname=postgres user=studybot_migrator.<프로젝트 ref> sslmode=verify-full sslrootcert=/ca.crt" \
  -v ON_ERROR_STOP=1 -f /db/ledger-erase-memos.sql
```

다시 올린 뒤에는 이 절을 처음부터 다시 해요. 옛 버전은 원장을 모르니, 그동안의 실패는 백필이 옮겨요. 그동안 늦게 처리한 풀이로 성공이 된 날은 벌금이 되돌려지지 않아 `charge_without_fail`에 남아요. 그때는 마이그레이션 계정으로 빠진 되돌림을 채우고 확인 쿼리를 다시 봐요. 여러 번 돌려도 한 번만 되돌려요. 그사이 정산이 확정된 기수에도 채워요 (사람이 정함 2026-12-22 S20 세션 "확정된 기수에도 적용해줘"). 그래도 0이 아니면 개발자에게 알려요. 서버에서 돌리고, 비밀번호는 psql이 물어봐요. 두 SQL 파일이 서버에 없으면 위 '서버 파일 바꾸기'대로 레포부터 받아요.

```bash
sudo docker run --rm -it -v /opt/studybot/repo/deploy/db:/db:ro \
  -v /etc/studybot/secrets/supabase-ca.crt:/ca.crt:ro postgres:17 \
  psql "host=<Session pooler 호스트> port=5432 dbname=postgres user=studybot_migrator.<프로젝트 ref> sslmode=verify-full sslrootcert=/ca.crt" \
  -v ON_ERROR_STOP=1 -f /db/ledger-fill-reversals.sql
```

## 수동 롤백

GHCR에서 되돌릴 커밋의 sha 태그 이미지에 prod 태그를 다시 붙여요 (9.2). **app과 web을 같은 커밋으로 둘 다** 옮겨요. 배포 타이머는 두 이미지의 커밋 라벨이 같을 때만 배포해요.

**먼저 돌거나 대기 중인 master CI가 없는지 GitHub Actions에서 봐요.** 있으면 모두 끝나기를 기다리거나 취소한 뒤에 롤백해요. master 실행은 차례로 돌아서, 앞의 것을 취소하면 대기하던 것이 시작돼요. 롤백한 뒤에 CI가 끝나면 prod를 다시 새 버전으로 옮겨요.

```bash
# 레포 쓰기 권한이 있는 PC에서 (docker login ghcr.io 뒤)
SHA=<되돌릴 커밋 전체 sha>
docker buildx imagetools create --prefer-index=false --tag ghcr.io/duskafka/studybot:prod ghcr.io/duskafka/studybot:$SHA
docker buildx imagetools create --prefer-index=false --tag ghcr.io/duskafka/studybot-web:prod ghcr.io/duskafka/studybot-web:$SHA
```

1분 안에 서버가 바꿔요. `--prefer-index=false`는 빼지 않아요. 빼면 다이제스트가 바뀌어 서버가 CI의 서명을 찾지 못하고 배포하지 않아요. **CI가 서명하기 전에 만든 이미지로는 되돌릴 수 없어요.** 그때는 아래 '서명하기 전 버전으로 되돌릴 때'를 따라요.

그 짝이 전에 실패해 `images.failed.env`에 적혀 있으면 다시 시도하지 않으니 그 파일을 지워요. master에 다음 커밋이 병합되면 CI가 prod를 다시 옮겨요.

롤백과 별개로, **옛 master 실행은 GitHub에서 다시 돌리지 않아요** (전체든 `publish`만이든). prod가 그 옛 커밋으로 되돌아가요. `publish`가 실패해 다시 돌릴 때는 master의 최신 커밋 실행만 골라요.

### 'CI의 서명을 확인하지 못해 배포하지 않았어요' 알림이 왔을 때

서버는 이 레포의 master CI가 서명한 이미지만 배포해요 (9.2). 확인하지 못하면 지금 버전을 그대로 두고 1분마다 다시 확인해요. 알림은 같은 이미지에 한 번만 와요.

1. **배포 성공 알림이 곧 왔으면** 끝이에요. 서명 정보를 받는 곳(Sigstore, `gcr.io`)에 잠깐 닿지 않은 거예요.
2. **아니면 까닭을 봐요.** `sudo journalctl -u studybot-deploy -n 50`에 cosign의 오류가 있어요.
    - `no signatures found`, `no valid bundles exist in registry`, `no matching attestations`, `expected SAN value` 가운데 하나가 있으면 CI가 만든 이미지가 아니에요. GitHub의 두 패키지 화면에서 `prod` 태그가 언제 무엇으로 바뀌었는지 보고, 내가 롤백하며 옮긴 것이 아니면 침해로 보고 GitHub 계정과 토큰부터 확인해요. 롤백하며 `--prefer-index=false`를 뺐거나 서명 전 이미지로 옮겼어도 이렇게 나와요.
    - 연결 오류나 시간 초과면 [Sigstore 상태](https://status.sigstore.dev/)를 봐요. 돌아오면 저절로 배포돼요.
3. **`prod`를 되돌려요.** 위 명령으로 마지막으로 배포된 커밋을 다시 가리키게 해요.

### 서명하기 전 버전으로 되돌릴 때

그 커밋의 master CI 실행에 '이미지 서명' 단계가 없으면 서명하기 전 버전이에요. S30과 그 앞의 버전은 모두 그래요. `prod` 태그를 옮겨도 서버가 배포하지 않으니, **태그 대신 되돌리는 PR을 병합해요.** CI가 옛 코드로 새 이미지를 만들고 서명해요. 이 PR에서 Flyway 마이그레이션 파일, `.github/workflows/ci.yml`, `deploy/`는 되돌리지 않아요. 서명하는 단계와, 되돌렸다가 다시 올릴 때 쓰는 SQL이 거기 있어요. 아래 버전별 절의 '태그를 옮겨요'는 이 PR을 병합하는 것으로 읽어요.

**앱을 멈추고 SQL을 돌리는 절(S27, S23)은 이 순서로 해요.** 앱부터 멈추면 CI가 끝날 때까지 서비스가 멈춰 있어요. 다시 올릴 때 앱을 멈추는 절(S22, S20)도, PR을 병합해 다시 올린다면 같아요.

1. 배포 타이머를 멈춰요: `sudo systemctl stop studybot-deploy.timer`
2. 되돌리는 PR을 병합하고, master CI의 `publish`가 '이미지 서명'과 'prod 태그 이동'까지 **성공한 것을 본 다음에만** 3번으로 가요. 실패했으면 앱을 멈추지 않아요. 멈추면 다시 뜨지 않고 알림도 오지 않아요.
3. 그 절의 명령으로 앱을 멈추고 SQL을 돌려요.
4. 배포 타이머를 다시 켜요: `sudo systemctl start studybot-deploy.timer`. 1분 안에 새 버전이 떠요.

### S30 이전 버전으로 롤백할 때

옛 버전은 디스코드 명령과 계정 연결(`discord_links`, `discord_link_codes`)을 몰라요. 판정·알림·스터디 채널의 자동 게시는 달라지지 않고, 롤백할 때 돌릴 SQL도 없어요. 연결은 남아서 다시 올리면 그대로 써요. `app.env`의 `DISCORD_PUBLIC_KEY`는 그대로 둬요. 롤백한 동안에는 아래가 달라요.

- **디스코드 명령:** 모두 실패로 보여요. 웹에서 하면 돼요. 다시 올린 뒤 개발자 포털의 Interactions Endpoint URL이 비어 있으면 다시 넣어요. 디스코드가 확인 요청에 실패한 주소를 지웠을 수 있어요.
- **계정 연결 해제:** 화면이 없어서 할 수 없어요. 다시 올린 뒤에 해요.
- **계정 삭제:** 그동안 계정을 삭제한 사람의 디스코드 사용자 ID가 남아요. 그 사람은 새 계정에 같은 디스코드 계정을 연결할 수도 없어요. 다시 올린 뒤 바로 아래 SQL을 돌려요. 앱은 멈추지 않아요. 여러 번 돌려도 돼요.

```bash
sudo docker run --rm -it -v /opt/studybot/repo/deploy/db:/db:ro \
  -v /etc/studybot/secrets/supabase-ca.crt:/ca.crt:ro postgres:17 \
  psql "host=<Session pooler 호스트> port=5432 dbname=postgres user=studybot_migrator.<프로젝트 ref> sslmode=verify-full sslrootcert=/ca.crt" \
  -v ON_ERROR_STOP=1 -f /db/discord-links-erase-deleted-users.sql
```

### V26(기록과 Flyway 이력의 앱 권한 회수) 이전 버전으로 롤백할 때

옛 버전도 이 테이블들을 고치거나 지우지 않아서 달라지는 것이 없어요. 돌릴 SQL도 없고, 권한은 회수된 그대로 둬요.

### V25(규칙을 바꾼 사람, 방장 위임 기록) 이전 버전으로 롤백할 때

옛 버전은 `study_rule_changes`와 `study_owner_changes`를 몰라요. 화면·판정·알림은 달라지지 않고, 돌릴 SQL도 없어요. 롤백한 동안의 규칙 변경과 방장 위임은 기록에 없고, 다시 올려도 채워지지 않아요. 그동안 바뀐 규칙은 다시 올린 뒤 처음 바꾼 사람의 줄에서 함께 바뀐 것으로 보여요.

### S29 이전 버전으로 롤백할 때

옛 버전은 카카오톡 공유 결과(`kakao_share_days`)를 몰라요. 사용자 화면·판정·알림은 달라지지 않고, 돌릴 SQL도 없어요. `app.env`의 `KAKAO_PRIMARY_ADMIN_KEY`는 그대로 둬요. 롤백한 동안에는 아래가 달라요.

- **방장 공유율:** '측정할 수 없음'으로 보이고, 그동안의 공유는 세지 못해요. 다시 올려도 채워지지 않아서 그 주의 값은 실제보다 낮아요. `docs/ops/metrics.md`에 옮겨 적을 때 함께 적어요.
- **처리를 기다리던 공유 결과:** 옛 버전이 `DEAD`로 바꾸고 운영 채널에 알려요. 워커가 1초마다 처리해서 거의 없어요. 다시 올린 뒤, 받은 지 14일 안에 `docs/ops/runbooks/webhook-replay.md` 2-b로 다시 처리해요.

### S28 이전 버전으로 롤백할 때

옛 버전은 개인 알림 설정(`notification_settings`)을 몰라요. 판정과 첫 마감 전 알림은 달라지지 않고, 롤백할 때 돌릴 SQL도 없어요. 저장해 둔 설정은 남아서 다시 올리면 그대로 적용돼요. 롤백한 동안에는 아래가 달라요.

- **두 번째 알림:** 새로 만들지 않아요. 롤백할 때 이미 기다리던 것은 옛 버전도 보내요.
- **방해 금지 시간:** 지키지 않아요. 켜 둔 사람에게도 알림이 바로 가요. 롤백하기 전에 미뤄 둔 알림은 미룬 시각에 가요.
- **계정 삭제:** 그동안 계정을 삭제한 사람의 알림 설정이 남아요. 다시 올린 뒤 아래 SQL을 돌려요. 앱은 멈추지 않아요. 여러 번 돌려도 돼요.

```bash
sudo docker run --rm -it -v /opt/studybot/repo/deploy/db:/db:ro \
  -v /etc/studybot/secrets/supabase-ca.crt:/ca.crt:ro postgres:17 \
  psql "host=<Session pooler 호스트> port=5432 dbname=postgres user=studybot_migrator.<프로젝트 ref> sslmode=verify-full sslrootcert=/ca.crt" \
  -v ON_ERROR_STOP=1 -f /db/notification-settings-erase-deleted-users.sql
```

### S27 이전 버전으로 롤백할 때

옛 버전은 이어가기에서 그만하기로 한 멤버를 몰라요. 탈퇴 시각(`left_at`)이 적혀 있으면 이미 나간 사람으로 봐서, **그대로 롤백하면 이번 기수가 끝나기 전인데도 그 멤버가 스터디에서 바로 빠져요.** 될 수 있으면 롤백하지 않고 고친 버전을 올려요.

**롤백할 때:** 위 '서명하기 전 버전으로 되돌릴 때'의 순서대로 해요. 아래는 그 3번의 명령이에요. S23보다 더 앞 버전으로 롤백하면 아래 S23 절의 SQL도 함께 돌려요.

```bash
cd /opt/studybot/repo/deploy
sudo docker compose --env-file /var/lib/studybot/images.env -f compose.yaml stop app
sudo docker run --rm -it -v /opt/studybot/repo/deploy/db:/db:ro \
  -v /etc/studybot/secrets/supabase-ca.crt:/ca.crt:ro postgres:17 \
  psql "host=<Session pooler 호스트> port=5432 dbname=postgres user=studybot_migrator.<프로젝트 ref> sslmode=verify-full sslrootcert=/ca.crt" \
  -v ON_ERROR_STOP=1 -f /db/season-stop-before-rollback.sql
```

**다시 올릴 때:** 태그를 먼저 옮기고, 배포 성공 알림이 오면 바로 아래 SQL을 돌려요. 앱은 멈추지 않아요. 순서를 바꾸면 안 되는 까닭은 S23과 같아요. 새 버전이 헬스 검사에 실패해 옛 버전이 다시 뜨면, 되살린 멤버가 바로 빠져요. SQL이 도는 사이 멤버가 답을 바꾸거나 방장이 닫기를 예약해도 괜찮아요. SQL도 앱처럼 스터디 행을 먼저 잠가서 하나씩 처리돼요.

```bash
sudo docker run --rm -it -v /opt/studybot/repo/deploy/db:/db:ro \
  -v /etc/studybot/secrets/supabase-ca.crt:/ca.crt:ro postgres:17 \
  psql "host=<Session pooler 호스트> port=5432 dbname=postgres user=studybot_migrator.<프로젝트 ref> sslmode=verify-full sslrootcert=/ca.crt" \
  -v ON_ERROR_STOP=1 -f /db/season-stop-after-rollback.sql
```

두 파일 모두 여러 번 돌려도 돼요. 롤백한 동안 만든 백업을 복원할 때는 `docs/ops/runbooks/restore.md` 4번을 따라요.

롤백한 동안에는 아래가 달라요.

- **이어가기 응답:** 받지 않고, 질문과 기수 요약도 새로 만들지 않아요. 이미 보낸 알림의 링크는 옛 화면에 없어요. 기수 요약은 확정한 날 오전 9시까지 기다렸다 가요. 롤백할 때 기다리던 것 중 웹 푸시는 옛 버전도 그대로 보내지만 링크가 옛 화면에 없고, 디스코드 게시는 실패(`UNSUPPORTED_TYPE`)로 끝나요.
- **그사이 기수가 끝난 스터디:** '그만'이라고 답한 멤버도 다음 기수로 이어져 판정과 벌금이 생겨요. 다시 올려도 되살리지 않으니 본인이 탈퇴하거나 방장이 내보내요. 누구인지는 아래 쿼리로 봐요.
- **막 탈퇴한 멤버:** 그만한 기수의 다음 날(다음 기수 첫날)을 옛 버전이 판정하면 그 하루가 더 판정돼요. 벌금이 생겼으면 방장에게 알려요.

```sql
select m.study_id, m.user_id, se.seq, se.end_day
from studybot.season_answers a
join studybot.seasons se on se.id = a.season_id
join studybot.studies s on s.id = se.study_id
join studybot.memberships m on m.id = a.membership_id
where a.answer = 'STOP' and m.left_at is null and m.role = 'MEMBER' and s.closing_day is null and se.end_day < current_date;
```

### S24 이전 버전으로 롤백할 때

옛 버전은 운영 알림(`ops_alerts`)과 하루 합계(`ops_daily_stats`), 초대 링크 연 횟수(`invitation_opens`)를 몰라요. 사용자 화면·판정·알림은 달라지지 않고, 돌릴 SQL도 없어요. `app.env`의 `STUDYBOT_OPS_DISCORD_WEBHOOK_URL`은 그대로 둬요. 롤백한 동안에는 아래가 달라요.

- **운영 채널 알림:** 앱이 보내지 않아요. 다시 올리면 원본이 남은 `DEAD`와 원래 전달이 3일 안인 `GAVE_UP`은 5분 안에 알려요. 판정 오류는 앱 로그에 남지만, 판정 지연과 실패율 급증은 알려 주는 곳이 없어요. 판정이 밀렸는지는 화면의 어제 결과로, 알림 실패는 `GET /admin/notifications?status=FAILED`로 봐요.
- **운영 지표:** 앱이 재는 값(웹훅 지연, 판정 배치, 식별 실패율, 오늘 현황 API, 구독 정리, 초대 링크 열기)은 그동안의 몫이 빠져요. 다시 올려도 채워지지 않아서, 그 주는 건수가 실제보다 작고 비율과 p95는 재고 있던 동안의 값이에요. 깔때기의 로그인 비율은 초대 링크 연 횟수가 빠진 만큼 크게 보여요. `docs/ops/metrics.md`에 옮겨 적을 때 함께 적어요.

### S23 이전 버전으로 롤백할 때

옛 버전은 닫기 예약, 취소한 기수(`CANCELLED`), 내보내기를 몰라요. 될 수 있으면 롤백하지 않고 고친 버전을 올려요. 닫기를 한 번이라도 예약했다면 취소한 기수가 있어서, **그대로 롤백하면 그 스터디의 화면과 판정이 오류로 멈춰요.**

**롤백할 때:** 위 '서명하기 전 버전으로 되돌릴 때'의 순서대로 해요. 아래는 그 3번의 명령이에요. 멈춘 동안 화면과 웹훅은 실패해요.

```bash
cd /opt/studybot/repo/deploy
sudo docker compose --env-file /var/lib/studybot/images.env -f compose.yaml stop app
sudo docker run --rm -it -v /opt/studybot/repo/deploy/db:/db:ro \
  -v /etc/studybot/secrets/supabase-ca.crt:/ca.crt:ro postgres:17 \
  psql "host=<Session pooler 호스트> port=5432 dbname=postgres user=studybot_migrator.<프로젝트 ref> sslmode=verify-full sslrootcert=/ca.crt" \
  -v ON_ERROR_STOP=1 -f /db/closing-before-rollback.sql
```

**다시 올릴 때:** 태그를 먼저 옮기고, 배포 성공 알림이 오면 바로 아래 SQL을 돌려요. 앱은 멈추지 않아요.

- SQL을 먼저 돌리면 안 돼요. 새 버전이 헬스 검사에 실패하면 배포 스크립트가 옛 버전을 다시 띄우는데, 그때 취소한 기수가 있으면 옛 버전이 멈춰요.
- 하루가 바뀌는 때(스터디의 하루 기준 시각, 00:00~06:00)부터 그 전날의 판정이 끝날 때까지는 피해서 낮에 올려요. 태그를 옮기고 SQL을 돌리기 전에 하루가 바뀌거나 판정 배치가 판정하면, 닫던 스터디의 다음 기수가 시작되거나 닫히는 날 뒤의 날이 한 번 판정될 수 있어요.

```bash
sudo docker run --rm -it -v /opt/studybot/repo/deploy/db:/db:ro \
  -v /etc/studybot/secrets/supabase-ca.crt:/ca.crt:ro postgres:17 \
  psql "host=<Session pooler 호스트> port=5432 dbname=postgres user=studybot_migrator.<프로젝트 ref> sslmode=verify-full sslrootcert=/ca.crt" \
  -v ON_ERROR_STOP=1 -f /db/closing-after-rollback.sql
```

두 파일 모두 여러 번 돌려도 돼요. 롤백한 동안 만든 백업을 복원할 때는 `docs/ops/runbooks/restore.md` 4번을 따라요.

롤백한 동안에는 아래가 달라요.

- **닫기를 예약한 스터디:** 닫히는 날이 지나도 닫히지 않아요. 이번 기수는 닫히는 날에 끝나고, 다음 기수의 시작일이 되면 그 기수가 시작돼 판정과 벌금이 생겨요. 다시 올리면 판정 배치나 SQL이 닫지만, 그사이 시작한 기수와 그 벌금은 그대로 남아요. 그런 기수가 있으면 개발자에게 알려요.
- **닫힌 스터디:** 마지막 기수의 정산이 확정되지 않고 기다려요. 다시 올리면 이어서 확정돼요. 마지막 주의 주간 정산은 그 주가 가장 최근 주일 때 다시 올려야 만들어져요.
- **닫힌 스터디의 늦은 풀이:** 옛 버전은 닫힌 스터디의 풀이를 세지 않아요. 롤백한 동안 처리한 풀이는 다시 올려도 저절로 세지 않아요.
- **내보낸 사람:** 초대 링크가 있으면 다시 가입할 수 있어요. 다시 올려도 멤버로 남으니 방장이 다시 내보내요.

### S22 이전 버전으로 롤백할 때

옛 버전은 이의(`appeals`)를 몰라요. 될 수 있으면 롤백하지 않고 고친 버전을 올려요. 이미 정정한 판정과 원장은 롤백해도 남아요. 롤백한 동안에는 아래가 달라요.

- **이의함:** 화면이 없고 새 이의를 받지 않아요. 열린 이의의 7일 기한은 그동안에도 지나서, 다시 올리면 기한이 지난 이의가 자동으로 기각돼요. 3일이 지난 날은 새로 신청할 수 없어요.
- **이의로 성공이 된 날:** 드물지만 그날에 받은 풀이가 롤백한 동안 늦게 처리되면, 센 수가 목표에 못 미칠 때 다시 실패로 바뀔 수 있어요. 원장은 바뀌지 않아요. 그런 날이 있으면 개발자에게 알려요.
- **계정 삭제:** 반대를 받은 적이 있는 수동 인증의 주인은 계정을 삭제하지 못해요. 화면에 오류가 나오고 아무것도 지워지지 않아요. 다시 올린 뒤 다시 삭제하면 돼요.
- **남는 사유:** 그 밖의 사람이 계정을 삭제하면 그 사람이 쓴 이의 사유와 증거 링크가 남아요. 다시 올리기 직전에 앱을 멈추고 아래 SQL을 돌린 다음 prod 태그를 옮겨요. 이미 올렸으면 바로 돌려요. 여러 번 돌려도 돼요.

```bash
cd /opt/studybot/repo/deploy
sudo docker compose --env-file /var/lib/studybot/images.env -f compose.yaml stop app
sudo docker run --rm -it -v /opt/studybot/repo/deploy/db:/db:ro \
  -v /etc/studybot/secrets/supabase-ca.crt:/ca.crt:ro postgres:17 \
  psql "host=<Session pooler 호스트> port=5432 dbname=postgres user=studybot_migrator.<프로젝트 ref> sslmode=verify-full sslrootcert=/ca.crt" \
  -v ON_ERROR_STOP=1 -f /db/appeals-erase-deleted-users.sql
```

### S21 이전 버전으로 롤백할 때

옛 버전은 정산 스냅샷(`settlements`)을 몰라요. 될 수 있으면 롤백하지 않고 고친 버전을 올려요. 롤백했다면 그동안 아래가 빠지고, 다시 올려도 저절로 채워지지 않아요. 원장과 잔액은 S21 때문에 달라지지 않아요 (S20 이전까지 되돌릴 때는 위 'S20 배포 뒤 한 번' 절을 봐요).

- **기수 정산:** 롤백한 동안 확정된 기수는 정산이 없어요. 확정한 때의 금액은 나중에 다시 계산할 수 없어서 채우지 않아요. 화면 11의 '잔액'과 원장 줄로 봐요. 아래 쿼리로 어느 기수인지 봐요(Supabase SQL 편집기, 조회만).
- **주간 정산:** 롤백한 동안의 주는 만들지 않아요. 다시 올리면 가장 최근 주 하나만 만들고, 빠진 주의 변동은 거기에 합쳐요.
- **주간 정산 알림:** 롤백할 때 아직 보내지 않은 디스코드 게시는 실패(`UNSUPPORTED_TYPE`)로 끝나거나, 디스코드가 꺼져 있으면 건너뛰어요. 정산은 화면 11에 남아 있으니 방장이 거기서 공유해요.

```sql
select s.study_id, s.seq, s.start_day, s.end_day
from studybot.seasons s
where s.status = 'CLOSED'
  and s.settling_started_at + interval '72 hours' >= timestamptz '<롤백한 시각, 예: 2027-01-05 09:00+09>'
  and exists (select 1 from studybot.penalty_ledger l where l.season_id = s.id)
  and not exists (select 1 from studybot.settlements t
                  where t.study_id = s.study_id and t.period_type = 'SEASON' and t.period_start = s.start_day);
```

## 자주 쓰는 명령

```bash
cd /opt/studybot/repo/deploy
C="sudo docker compose --env-file /var/lib/studybot/images.env -f compose.yaml"
$C ps                                   # 상태
$C logs --since 1h app                  # 앱 로그 (web, cloudflared도 같음). 지금 도는 컨테이너 것만
sudo journalctl CONTAINER_NAME=studybot-app-1 --since '3 days ago' --no-pager   # 배포로 바뀌기 전 컨테이너 것까지 (30일)
$C exec -T web wget -q -O - http://127.0.0.1:8080/actuator/health
journalctl -u studybot-deploy -n 50     # 배포 타이머 기록 (변경 없으면 아무것도 남기지 않아요)
journalctl -u studybot-backup -n 50
cat /var/lib/studybot/images.env        # 지금 도는 짝(다이제스트)
```

## 문제가 생기면

- 비밀값 교체: `docs/ops/runbooks/secret-rotation.md`
- 백업 복구, 복구 연습: `docs/ops/runbooks/restore.md`
- 웹훅이 빠졌을 때: `docs/ops/runbooks/webhook-replay.md`
- 판정이 빈 날: `docs/ops/runbooks/rejudge.md`
