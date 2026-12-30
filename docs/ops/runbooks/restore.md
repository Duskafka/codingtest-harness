# 백업 복구 (restore)

> S17에서 만든 런북이에요. 백업 방식은 `docs/spec/infra.md` 9.6 '백업'과 결정 제안서 004 '백업과 복구'예요. 백업은 `studybot` 스키마만 담아요. 만드는 쪽은 `deploy/scripts/backup.sh`, 스키마와 권한은 `deploy/db/schema.sql`이에요.

## 언제 쓰나

- **분기 1회 복구 연습** (9.6): 로컬 PostgreSQL에 복원해 백업이 실제로 풀리는지 봐요. 운영 DB는 건드리지 않아요.
- **운영 복구:** 운영 DB의 데이터가 지워졌거나 망가졌을 때, Supabase 프로젝트를 잃어 새로 만들었을 때. 운영 복구는 `studybot` 스키마를 통째로 지우고 백업 시점으로 되돌려요. 백업 뒤에 생긴 데이터는 사라져요. 그 뒤에 계정을 삭제한 사람은 되살아나니, 앱을 띄우기 전에 다시 지워요(2-b의 4번, 4번 끝).

백업 파일은 age로 암호화돼 있고 개인키는 오프라인에만 있어요(서버에는 공개키뿐). 그래서 복원은 개인키가 있는 PC에서 해요. 아래 명령은 그 PC에 Docker가 있다고 보고 `postgres:17` 이미지로 클라이언트를 돌려요.

## 순서

### 1. 백업 파일 받고 풀기 (연습·운영 공통)

1. Cloudflare 대시보드 → R2 → 백업 버킷에서 `studybot/YYYY/MM/studybot-<시각>.dump.age`를 내려받아요. 개인키가 서버에 없으니 서버에서 받아도 풀 수 없어요. 개인키가 있는 PC로 받아요.
2. 레포 밖의 작업 디렉터리에서 풀어요. 평문 덤프가 레포 안에 생기지 않게 해요. 작업이 끝나면 지워요.

   ```bash
   umask 077
   REPO=<레포 clone 경로>          # deploy/db를 쓴다
   DUMP=$HOME/restore/studybot.dump
   DELETED=$HOME/restore/deleted-accounts.csv   # 삭제한 계정의 목록 (2-b의 4번, 4번 끝)
   mkdir -p "$(dirname "$DUMP")"
   [ -e "$DELETED" ] || : > "$DELETED"          # 이미 뽑아 둔 목록이 있으면 지우지 않는다
   age --decrypt -i <오프라인 개인키 파일> -o "$DUMP" studybot-<시각>.dump.age
   docker run --rm -v "$DUMP:/r.dump:ro" postgres:17 pg_restore --list /r.dump | head -20
   ```

   목록에 `SCHEMA - studybot`과 `TABLE DATA studybot …` 줄이 보이면 돼요.

### 2-a. 연습: 로컬 PostgreSQL에 복원

```bash
docker network create restore-practice
docker run -d --name restore-db --network restore-practice -e POSTGRES_PASSWORD=practice postgres:17
# 역할·스키마·기본 권한을 운영과 같게 만든다. 연습 DB라 비밀번호는 연습용 값을 바로 넣는다(운영은 \password, deploy/README.md 처음 적용 5번)
docker run --rm --network restore-practice -e PGPASSWORD=practice -v "$REPO/deploy/db:/db:ro" postgres:17 \
  psql -h restore-db -U postgres -v ON_ERROR_STOP=1 -f /db/roles.sql \
  -c "ALTER ROLE studybot_migrator PASSWORD 'practice'" -c "ALTER ROLE studybot_app PASSWORD 'practice'" \
  -c "ALTER ROLE studybot_backup PASSWORD 'practice'"
```

그다음은 아래 '3. 복원'과 '4. 원장 권한 다시 회수'를 `docker run`에 `--network restore-practice`를 더하고 접속 주소 `postgresql://studybot_migrator:practice@restore-db/postgres`로 해요.

### 2-b. 운영: 앱을 멈추고 스키마 비우기

1. 지금 상태를 먼저 남겨요. DB가 읽히면 `sudo systemctl start studybot-backup.service`로 한 번 더 백업해요(되돌릴 길).
2. 서버에서 배포 타이머와 앱을 멈춰요. 그동안 화면과 웹훅은 실패해요.

   ```bash
   sudo systemctl stop studybot-deploy.timer
   cd /opt/studybot/repo/deploy
   sudo docker compose --env-file /var/lib/studybot/images.env -f compose.yaml stop app
   ```

3. Supabase에서 복원할 PC의 IP를 접속 허용에 잠시 더해요(9.10 'IP 제한'을 켰다면).
4. **삭제한 계정의 목록을 뽑아 둬요.** 백업 뒤에 계정을 삭제한 사람은 복원하면 되살아나요. 스키마를 지우면 누가 삭제했는지도 사라지니 꼭 먼저 해요. 사용자 ID, 가입 시각, 삭제 시각만 담아요.

   ```bash
   docker run --rm -it -v "$(dirname "$DELETED"):/restore" postgres:17 \
     psql "<Session pooler 주소, user=studybot_migrator.<ref>>" -v ON_ERROR_STOP=1 \
     -c "\copy (select id, created_at, deleted_at from studybot.users where deleted_at is not null) to '/restore/deleted-accounts.csv' csv"
   ```

   `COPY` 뒤의 숫자가 삭제한 계정의 수예요. 한 명도 삭제하지 않았으면 0이고 빈 파일로 이어 가면 돼요.

   DB가 읽히지 않거나 `users`가 망가졌으면 두 곳에서 모아 같은 파일에 이어 붙여요. 같은 사람이 두 번 들어가도 돼요.

   - **가장 최근 백업:** 1번처럼 받아서 풀고(`LATEST`), 그 안에서 뽑아요. 복원할 백업이 가장 최근 것이면 건너뛰어요.

     ```bash
     docker run --rm -v "$LATEST:/r.dump:ro" postgres:17 pg_restore --data-only --table=users --file=- /r.dump \
       | awk -F'\t' 'NF == 6 && $6 != "\\N" { print $1 "," $5 "," $6 }' >> "$DELETED"
     ```

     `COPY studybot.users (…)` 줄의 열이 여섯이고 끝의 둘이 `created_at`, `deleted_at`일 때 맞는 명령이에요. 열이 달라졌으면 숫자를 고쳐요.
   - **그 백업 뒤의 앱 로그:** 서버에서 뽑아 PC의 파일에 붙여요. `--since`에는 그 백업의 시각을 넣어요.

     ```bash
     sudo journalctl CONTAINER_NAME=studybot-app-1 --since '<YYYY-MM-DD HH:MM>' --output=cat --no-pager \
       | sed -nE 's/^([^ ]+) .*계정을 삭제했어요: user=([0-9]+), createdAt=([^ ]+)$/\2,\3,\1/p'
     ```

   **전에 한 번 복원한 적이 있으면** 그때 1번에서 남긴 백업(되돌릴 길)에서도 위의 '가장 최근 백업'처럼 뽑아 이어 붙여요. 그 복원으로 DB가 되돌아가면서, 그 전에 삭제한 사람 가운데 지금 DB에 없는 사람이 있을 수 있어요.

   다 모았으면 몇 명인지 세어 **적어 둬요.** 4번 끝에서 견줘요.

   ```bash
   cut -d, -f1 "$DELETED" | sort -u | wc -l
   ```

5. 마이그레이션 계정으로 스키마를 지우고, 관리 계정으로 빈 스키마와 기본 권한을 다시 만들어요. 기본 권한(`ALTER DEFAULT PRIVILEGES`)은 스키마와 함께 지워져서 `schema.sql`이 다시 걸어요.

   ```bash
   docker run --rm -it postgres:17 psql "<Session pooler 주소, user=studybot_migrator.<ref>>" -c 'DROP SCHEMA studybot CASCADE'
   docker run --rm -it -v "$REPO/deploy/db:/db:ro" postgres:17 \
     psql "<Session pooler 주소, user=postgres.<ref>>" -v ON_ERROR_STOP=1 -f /db/schema.sql
   ```

   Supabase 프로젝트를 새로 만들었다면 5번 대신 `deploy/README.md` '처음 적용하기'의 4번(CA 인증서)·5번(`roles.sql` 뒤 `\password`, 새 비밀번호)부터 하고 서버 `app.env`·`backup.env`의 접속값을 바꿔요.

### 3. 복원 (연습·운영 공통)

스키마 항목은 `schema.sql`이 이미 만들었으니 목록에서 빼고, **마이그레이션 계정으로** 복원해요. 그래야 테이블 소유자가 운영과 같고 앱·백업 계정 권한이 기본 권한으로 붙어요.

```bash
docker run --rm -it -v "$DUMP:/r.dump:ro" postgres:17 sh -c '
  pg_restore --list /r.dump | grep -v " SCHEMA - studybot " > /tmp/restore.list &&
  pg_restore --use-list=/tmp/restore.list --no-owner --no-privileges --exit-on-error \
    -d "<접속 주소, user=studybot_migrator…>" /r.dump'
```

`--exit-on-error`라 오류가 하나라도 나면 멈춰요. 멈췄으면 2-b의 5번(스키마 비우기)부터 다시 해요.

### 4. 원장 권한 다시 회수 (연습·운영 공통)

앱 계정은 원장(`penalty_ledger`)을 고치거나 지울 수 없어야 해요 (infra.md 9.4, S20). 계정 삭제가 메모를 지울 때 쓰는 메모 열의 UPDATE만 예외예요. 평소에는 마이그레이션 V15가 권한을 회수하는데, 복원하면 테이블이 새로 만들어져 기본 권한(UPDATE·DELETE 포함)이 다시 붙고 V15는 다시 돌지 않아요. 그래서 **앱을 띄우기 전에** 마이그레이션 계정으로 한 번 더 회수해요. 여러 번 돌려도 돼요.

규칙을 바꾼 기록과 방장 위임 기록(`study_rule_changes`, `study_owner_changes`)을 고치거나 지우는 권한, Flyway 이력(`flyway_schema_history`)에 쓰는 권한도 같은 까닭으로 이 SQL이 함께 회수해요. 평소에는 V26이 회수해요.

```bash
docker run --rm -it -v "$REPO/deploy/db:/db:ro" postgres:17 \
  psql "<접속 주소, user=studybot_migrator…>" -v ON_ERROR_STOP=1 -f /db/ledger-revoke.sql
```

`원장 테이블이 없어요`라는 NOTICE가 나오면 V15보다 오래된 백업이에요. 원장에서 회수할 것은 없어요. 앱이 뜰 때 V15가 테이블을 만들며 회수해요. 다만 그 테이블은 비어 있으니 5번 뒤 원장 백필을 꼭 해요. 아래 메모 지우기는 건너뛰어요. `규칙·방장 기록 테이블이 없어요`라는 NOTICE는 V25보다 오래된 백업이라는 뜻이고, 따로 할 일은 없어요.

이어서 **앱을 띄우기 전에** 계정을 삭제한 사람의 원장 메모를 지워요. S20 이전 버전으로 롤백한 동안 삭제한 계정은 메모가 남아 있고, 그때 만든 백업을 복원하면 다시 멤버에게 보여요. 어느 백업인지 모르면 그냥 돌려요. 여러 번 돌려도 돼요.

```bash
docker run --rm -it -v "$REPO/deploy/db:/db:ro" postgres:17 \
  psql "<접속 주소, user=studybot_migrator…>" -v ON_ERROR_STOP=1 -f /db/ledger-erase-memos.sql
```

계정을 삭제한 사람의 이의 사유도 같은 까닭으로 지워요(S22 이전 버전으로 롤백한 동안 만든 백업). `relation "studybot.appeals" does not exist` 오류가 나오면 S22보다 오래된 백업이라 지울 것이 없으니 다음으로 넘어가요.

```bash
docker run --rm -it -v "$REPO/deploy/db:/db:ro" postgres:17 \
  psql "<접속 주소, user=studybot_migrator…>" -v ON_ERROR_STOP=1 -f /db/appeals-erase-deleted-users.sql
```

S23 이전 버전으로 롤백한 동안 만든 백업이면 멈춰 있던 스터디 닫기도 이어 줘요. 어느 백업인지 모르면 그냥 돌려요. 여러 번 돌려도 돼요. **다만 5번에서 띄울 버전이 아직 S23 이전이면 이 SQL 대신 `closing-before-rollback.sql`을 돌려요.** 옛 버전은 취소한 기수가 있으면 멈춰요. `column s.closing_day does not exist` 오류가 나오면 S23보다 오래된 백업이라 할 일이 없으니 다음으로 넘어가요.

```bash
docker run --rm -it -v "$REPO/deploy/db:/db:ro" postgres:17 \
  psql "<접속 주소, user=studybot_migrator…>" -v ON_ERROR_STOP=1 -f /db/closing-after-rollback.sql
```

S27 이전 버전으로 롤백한 동안 만든 백업이면 이어가기에서 그만하기로 한 멤버의 탈퇴 예약도 되살려요. 어느 백업인지 모르면 그냥 돌려요. 여러 번 돌려도 돼요. **다만 5번에서 띄울 버전이 아직 S27 이전이면 이 SQL 대신 `season-stop-before-rollback.sql`을 돌려요.** 옛 버전은 탈퇴 예약이 있으면 그 멤버를 이미 나간 사람으로 봐요. `relation "studybot.season_answers" does not exist` 오류(`season-stop-before-rollback.sql`이면 `column "last_day" does not exist`)가 나오면 S27보다 오래된 백업이라 할 일이 없으니 다음으로 넘어가요.

```bash
docker run --rm -it -v "$REPO/deploy/db:/db:ro" postgres:17 \
  psql "<접속 주소, user=studybot_migrator…>" -v ON_ERROR_STOP=1 -f /db/season-stop-after-rollback.sql
```

S28 이전 버전으로 롤백한 동안 만든 백업이면 계정을 삭제한 사람의 개인 알림 설정(두 번째 알림, 방해 금지 시간)도 지워요. 어느 백업인지 모르면 그냥 돌려요. 여러 번 돌려도 돼요. `relation "studybot.notification_settings" does not exist` 오류가 나오면 S28보다 오래된 백업이라 지울 것이 없으니 다음으로 넘어가요.

```bash
docker run --rm -it -v "$REPO/deploy/db:/db:ro" postgres:17 \
  psql "<접속 주소, user=studybot_migrator…>" -v ON_ERROR_STOP=1 -f /db/notification-settings-erase-deleted-users.sql
```

S30 이전 버전으로 롤백한 동안 만든 백업이면 계정을 삭제한 사람의 디스코드 연결(디스코드 사용자 ID)도 지워요. 어느 백업인지 모르면 그냥 돌려요. 여러 번 돌려도 돼요. `relation "studybot.discord_link_codes" does not exist` 오류가 나오면 S30보다 오래된 백업이라 지울 것이 없으니 다음으로 넘어가요.

```bash
docker run --rm -it -v "$REPO/deploy/db:/db:ro" postgres:17 \
  psql "<접속 주소, user=studybot_migrator…>" -v ON_ERROR_STOP=1 -f /db/discord-links-erase-deleted-users.sql
```

마지막으로 **백업 뒤에 삭제한 계정을 다시 지워요.** 2-b의 4번에서 뽑은 목록(`$DELETED`)을 읽어요. 연습에서는 1번에서 만든 빈 파일로 돌려 SQL이 도는지만 봐요. 한 트랜잭션이라 멈추면 아무것도 바뀌지 않고, 여러 번 돌려도 돼요.

```bash
docker run --rm -it -v "$REPO/deploy/db:/db:ro" -v "$DELETED:/deleted-accounts.csv:ro" postgres:17 \
  psql "<접속 주소, user=studybot_migrator…>" -v ON_ERROR_STOP=1 -f /db/accounts-erase-deleted-after-backup.sql
```

**위의 다른 SQL과 달리 `does not exist` 오류가 나와도 넘어가면 안 돼요.** 넘어가면 삭제한 계정이 되살아난 채로 앱이 떠요. 이 오류는 백업이 레포의 지금 테이블보다 오래됐다는 뜻이에요. 다음 버전의 마이그레이션이 master에 들어오기 바로 전의 SQL을 레포 기록에서 꺼내 다시 돌려요.

```bash
V=<복원한 DB의 마지막 버전>     # select max(version::int) from studybot.flyway_schema_history
NEXT=$(git -C "$REPO" log --first-parent -m --diff-filter=A --format=%H origin/master -- "src/main/resources/db/migration/V$((V + 1))__*.sql" | tail -1)
git -C "$REPO" worktree add --detach "$HOME/restore/repo-then" "$NEXT^"
docker run --rm -it -v "$HOME/restore/repo-then/deploy/db:/db:ro" -v "$DELETED:/deleted-accounts.csv:ro" postgres:17 \
  psql "<접속 주소, user=studybot_migrator…>" -v ON_ERROR_STOP=1 -f /db/accounts-erase-deleted-after-backup.sql
git -C "$REPO" worktree remove "$HOME/restore/repo-then"
```

SQL이 끝에 보여 주는 것은 이래요.

- `목록의 계정`이 2-b의 4번에서 적어 둔 수보다 **적으면 목록이 비었거나 잘린 거예요. 앱을 띄우지 말아요.** 지금 DB는 이미 복원한 것이라 거기서 다시 뽑으면 안 돼요. 2-b의 1번에서 남긴 백업에서 '가장 최근 백업'처럼 뽑고, 그 백업 뒤의 앱 로그를 이어 붙인 다음 이 SQL을 다시 돌려요.
- `목록의 계정`보다 `다시 지운 계정`이 적은 것은 괜찮아요. 백업할 때 이미 삭제돼 있던 사람과 백업 뒤에 가입한 사람은 지울 것이 없어요.
- `방장이 바뀐 스터디`에 줄이 있으면, 백업할 때 그 사람이 방장이던 스터디예요. 누구에게 넘겼는지는 백업에 없어서 남은 멤버 중 가장 먼저 가입한 사람이 방장이 돼요. 이어가기에서 그만하기로 한 멤버는 다른 사람이 없을 때만 맡고, 그 예약은 풀려요. 그 스터디에 알리고, 맞지 않으면 새 방장이 화면에서 다시 넘겨요. 초대 링크도 새로 만들어야 해요.
- `맡을 멤버가 없는 스터디(닫힘)`는 혼자 하던 스터디이거나, 다른 멤버도 모두 나갔거나 계정을 삭제한 스터디예요. 앱에서 삭제할 때처럼 닫혀요.

### 5. 운영: 앱 다시 띄우기

```bash
cd /opt/studybot/repo/deploy
sudo docker compose --env-file /var/lib/studybot/images.env -f compose.yaml up -d app
sudo systemctl start studybot-deploy.timer
```

백업이 지금 코드보다 오래된 마이그레이션 버전이면 앱이 뜰 때 Flyway가 마이그레이션 계정으로 나머지를 적용해요. 2-b의 3번에서 Supabase에 더한 IP는 지워요. 평문 덤프(`$DUMP`, 받았다면 `$LATEST`)도 지워요. 삭제한 계정의 목록(`$DELETED`)은 아래 확인까지 마친 뒤 지워요.

앱이 뜨면 `deploy/README.md` 'S20 배포 뒤 한 번: 원장 백필'을 다시 해요(백필과 확인 쿼리). S20 배포 전이나 백필 전에 만든 백업에는 실패의 벌금이 원장에 없어서, 빼먹으면 잔액이 틀리게 나와요. 이미 있는 줄은 다시 넣지 않으니 어느 백업이든 돌려도 돼요.

## 확인 방법

- **복원 명령:** `pg_restore`가 0으로 끝났어요(`--exit-on-error`).
- **데이터:** 관리 계정으로 주요 테이블 행 수가 백업 시점과 맞는지 봐요.

  ```sql
  select (select count(*) from studybot.users) as users,
         (select count(*) from studybot.studies) as studies,
         (select max(received_at) from studybot.webhook_inbox) as last_webhook,
         (select count(*) from studybot.penalty_ledger) as ledger_entries,  -- V15보다 오래된 백업이면 이 줄을 빼요
         (select max(installed_rank) from studybot.flyway_schema_history) as migrations;
  ```

- **소유자와 권한:** 아래 네 값이 모두 0이에요. `DeployDbRolesIntegrationTest`가 CI에서 같은 절차를 검사해요.

  ```sql
  -- 마이그레이션 계정이 아닌 계정이 소유한 객체
  select count(*) from pg_class c join pg_namespace n on n.oid = c.relnamespace
  where n.nspname = 'studybot' and pg_get_userbyid(c.relowner) <> 'studybot_migrator';
  -- 앱 계정의 원장 권한 가운데 어긋난 것: 메모 열의 UPDATE만 있어야 해요 (0이 아니면 4번을 안 한 거예요)
  select (select count(*) from pg_attribute a
          where a.attrelid = to_regclass('studybot.penalty_ledger') and a.attnum > 0 and not a.attisdropped
            and has_column_privilege('studybot_app', a.attrelid, a.attnum, 'UPDATE') <> (a.attname = 'memo'))
       + (select count(*) from pg_tables t where t.schemaname = 'studybot' and t.tablename = 'penalty_ledger'
            and has_table_privilege('studybot_app', format('%I.%I', t.schemaname, t.tablename), 'DELETE'));
  -- 앱 계정이 규칙·방장 기록을 고치거나 지우는 권한과 Flyway 이력에 쓰는 권한 (0이 아니면 4번을 안 한 거예요)
  select count(*) from pg_tables t, unnest(array['INSERT','UPDATE','DELETE']) p
  where t.schemaname = 'studybot'
    and (t.tablename in ('study_rule_changes', 'study_owner_changes') and p in ('UPDATE','DELETE')
         or t.tablename = 'flyway_schema_history' and p <> 'SELECT')
    and has_table_privilege('studybot_app', format('%I.%I', t.schemaname, t.tablename), p);
  -- 앱 계정의 쓰기(위에서 일부러 회수한 것은 뺌)·시퀀스 사용, 백업 계정의 조회 가운데 빠진 권한
  select (select count(*) from pg_tables t, unnest(array['SELECT','INSERT','UPDATE','DELETE']) p
          where t.schemaname = 'studybot' and not (t.tablename = 'penalty_ledger' and p in ('UPDATE','DELETE'))
            and not (t.tablename in ('study_rule_changes', 'study_owner_changes') and p in ('UPDATE','DELETE')
                     or t.tablename = 'flyway_schema_history' and p <> 'SELECT')
            and not has_table_privilege('studybot_app', format('%I.%I', t.schemaname, t.tablename), p))
       + (select count(*) from pg_sequences s, unnest(array['USAGE','SELECT']) p
          where s.schemaname = 'studybot' and not has_sequence_privilege('studybot_app', format('%I.%I', s.schemaname, s.sequencename), p))
       + (select count(*) from pg_tables t
          where t.schemaname = 'studybot' and not has_table_privilege('studybot_backup', format('%I.%I', t.schemaname, t.tablename), 'SELECT'))
       + (select count(*) from pg_sequences s
          where s.schemaname = 'studybot' and not has_sequence_privilege('studybot_backup', format('%I.%I', s.schemaname, s.sequencename), 'SELECT'));
  ```

- **삭제한 계정:** 4번 마지막 SQL을 한 번 더 돌리면 `다시 지운 계정`이 0이에요. 확인했으면 `$DELETED`를 지워요.
- **운영:** 앱 로그에 Flyway `Successfully validated`가 있고, health가 UP이고, 로그인과 스터디 화면이 열려요. 다음 날 04시 백업 성공 알림이 와요.
- **연습:** 위 쿼리를 `restore-db`에서 돌려 확인한 뒤 `docker rm -f -v restore-db && docker network rm restore-practice`로 치우고, 연습한 날짜를 `docs/ops/`의 운영 기록에 남겨요(9.10 '백업 복구 연습 1회 성공').
