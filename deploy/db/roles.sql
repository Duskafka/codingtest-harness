-- studybot DB 역할 셋과 권한 (S17, infra.md 9.4 'DB 역할 분리', 결정 제안서 004 '적용 방법'의 역할과 권한).
--
-- 운영 DB(Supabase)에 한 번 적용한다. 사람이 한다 (H-07). 앱 테이블을 만들기 전, 첫 배포 전에 돌린다.
-- 역할을 만들 수 있는 계정(Supabase는 postgres)으로 psql에 들어가 이 파일을 돌리고, 비밀번호는 그다음 \password로 넣는다
-- (자세한 순서는 deploy/README.md '처음 적용하기'의 DB 역할):
--
--   \set ON_ERROR_STOP on
--   \i deploy/db/roles.sql
--   \password studybot_migrator
--   \password studybot_app
--   \password studybot_backup
--
-- 비밀번호를 이 파일(SQL 문장)이나 psql 실행 인자로 넘기지 않는다. CREATE ROLE … PASSWORD는 평문이 서버로 가서 문장 로그에
-- 남을 수 있고(PostgreSQL 문서 CREATE ROLE의 주의), 실행 인자는 실행하는 동안 ps에 보인다 (infra.md 9.6 '로그에 비밀 없음').
-- psql의 \password는 입력을 화면에 보이지 않게 받고 SCRAM 해시만 서버로 보낸다. 비밀번호 교체 런북도 같은 방법이다.
--
-- 역할
-- - studybot_migrator: 스키마 studybot과 그 안의 테이블을 소유한다. 앱이 뜰 때 Flyway만 이 계정을 쓴다(SPRING_FLYWAY_USER).
-- - studybot_app: 앱 실행용. 테이블 조회·쓰기(SELECT·INSERT·UPDATE·DELETE)와 시퀀스 사용만. 테이블을 만들거나 바꾸지 못한다.
-- - studybot_backup: 백업용(pg_dump). 조회만.
--
-- 새 마이그레이션이 만드는 테이블에도 같은 권한이 따라가게 기본 권한(ALTER DEFAULT PRIVILEGES)을 건다.
-- 그래서 마이그레이션은 반드시 studybot_migrator로 돌린다. 다른 계정이 만든 테이블에는 기본 권한이 걸리지 않는다.
-- 원장(penalty_ledger)과 규칙·방장 기록(study_rule_changes, study_owner_changes)은 예외로, 앱 역할에서 UPDATE·DELETE를 회수한다(9.4). Flyway
-- 이력(flyway_schema_history)은 앱 역할이 읽기만 한다. 마이그레이션 V15와 V26이 회수하고, 백업을 복원한 뒤에는
-- 같은 디렉터리의 ledger-revoke.sql로 다시 회수한다(S20). 계정 삭제가 메모를 지울 때 쓰는 원장의 메모 열의 UPDATE만 연다.
--
-- 스키마와 권한은 같은 디렉터리의 schema.sql에 있고 이 파일 끝에서 부른다(psql \ir). 복구할 때는 스키마를 지운 뒤
-- schema.sql만 다시 돌린다(docs/ops/runbooks/restore.md). 그래서 두 파일을 함께 둔다.
--
-- 두 파일은 src/test/java/com/duskafka/studybot/DeployDbRolesIntegrationTest.java가 PostgreSQL 17 컨테이너에서
-- 슈퍼유저가 아닌 관리 계정으로 그대로 돌려 검사한다(앱 계정의 쓰기·DDL 불가, 백업 계정의 조회·pg_dump, 새 테이블의 기본 권한).

-- 비밀번호가 없는 역할은 비밀번호 인증(Supabase는 SCRAM)으로 로그인할 수 없다. \password로 넣은 뒤에야 앱·백업이 접속한다.
CREATE ROLE studybot_migrator LOGIN;
CREATE ROLE studybot_app LOGIN;
CREATE ROLE studybot_backup LOGIN;

\ir schema.sql
