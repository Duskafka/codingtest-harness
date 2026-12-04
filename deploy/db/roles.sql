-- studybot DB 역할 셋과 권한 (S17, infra.md 9.4 'DB 역할 분리', 결정 제안서 004 '적용 방법'의 역할과 권한).
--
-- 운영 DB(Supabase)에 한 번 적용한다. 사람이 한다 (H-07). 앱 테이블을 만들기 전, 첫 배포 전에 돌린다.
-- 역할을 만들 수 있는 계정(Supabase는 postgres)으로 psql에서 돌리고, 비밀번호는 실행 인자로만 넘긴다(이 파일에 적지 않는다):
--
--   psql "<관리 계정 접속 주소>" -v ON_ERROR_STOP=1 \
--        -v migrator_password="…" -v app_password="…" -v backup_password="…" \
--        -f deploy/db/roles.sql
--
-- 역할
-- - studybot_migrator: 스키마 studybot과 그 안의 테이블을 소유한다. 앱이 뜰 때 Flyway만 이 계정을 쓴다(SPRING_FLYWAY_USER).
-- - studybot_app: 앱 실행용. 테이블 조회·쓰기(SELECT·INSERT·UPDATE·DELETE)와 시퀀스 사용만. 테이블을 만들거나 바꾸지 못한다.
-- - studybot_backup: 백업용(pg_dump). 조회만.
--
-- 새 마이그레이션이 만드는 테이블에도 같은 권한이 따라가게 기본 권한(ALTER DEFAULT PRIVILEGES)을 건다.
-- 그래서 마이그레이션은 반드시 studybot_migrator로 돌린다. 다른 계정이 만든 테이블에는 기본 권한이 걸리지 않는다.
-- (P2) 원장 테이블은 앱 역할에서 UPDATE·DELETE를 회수한다(9.4). 원장 마이그레이션에서 REVOKE를 더한다.
--
-- 스키마와 권한은 같은 디렉터리의 schema.sql에 있고 이 파일 끝에서 부른다(psql \ir). 복구할 때는 스키마를 지운 뒤
-- schema.sql만 다시 돌린다(docs/ops/runbooks/restore.md). 그래서 두 파일을 함께 둔다.
--
-- 두 파일은 src/test/java/com/duskafka/studybot/DeployDbRolesIntegrationTest.java가 PostgreSQL 17 컨테이너에서
-- 슈퍼유저가 아닌 관리 계정으로 그대로 돌려 검사한다(앱 계정의 쓰기·DDL 불가, 백업 계정의 조회·pg_dump, 새 테이블의 기본 권한).

CREATE ROLE studybot_migrator LOGIN PASSWORD :'migrator_password';
CREATE ROLE studybot_app LOGIN PASSWORD :'app_password';
CREATE ROLE studybot_backup LOGIN PASSWORD :'backup_password';

\ir schema.sql
