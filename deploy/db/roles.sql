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
-- 이 파일은 src/test/java/com/duskafka/studybot/DeployDbRolesIntegrationTest.java가 PostgreSQL 17 컨테이너에서
-- 슈퍼유저가 아닌 관리 계정으로 그대로 돌려 검사한다(앱 계정의 쓰기·DDL 불가, 백업 계정의 조회·pg_dump, 새 테이블의 기본 권한).

CREATE ROLE studybot_migrator LOGIN PASSWORD :'migrator_password';
CREATE ROLE studybot_app LOGIN PASSWORD :'app_password';
CREATE ROLE studybot_backup LOGIN PASSWORD :'backup_password';

-- 스키마를 마이그레이션 역할이 소유하게 만들고, 기본 권한을 그 역할 이름으로 걸려면 지금 계정이 그 역할의 멤버여야 한다.
-- (PostgreSQL 16부터 CREATEROLE 계정은 자기가 만든 역할의 ADMIN 권한을 받아 자기에게 멤버십을 줄 수 있다.)
GRANT studybot_migrator TO CURRENT_USER;

CREATE SCHEMA studybot AUTHORIZATION studybot_migrator;

-- 접속 권한. 데이터베이스 이름은 지금 접속한 DB다.
-- PostgreSQL은 기본으로 PUBLIC에 CONNECT를 준다. 관리 계정이 DB 소유자가 아니면 'no privileges were granted' 경고가 나올 수 있는데,
-- 그 기본 권한이 남아 있으면 접속에는 문제가 없다(경고일 뿐 오류가 아니라 ON_ERROR_STOP에도 멈추지 않는다).
DO $$
BEGIN
    EXECUTE format('GRANT CONNECT ON DATABASE %I TO studybot_migrator, studybot_app, studybot_backup', current_database());
END
$$;

GRANT USAGE ON SCHEMA studybot TO studybot_app, studybot_backup;

-- 마이그레이션 역할이 앞으로 만드는 테이블·시퀀스
ALTER DEFAULT PRIVILEGES FOR ROLE studybot_migrator IN SCHEMA studybot
    GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO studybot_app;
ALTER DEFAULT PRIVILEGES FOR ROLE studybot_migrator IN SCHEMA studybot
    GRANT USAGE, SELECT ON SEQUENCES TO studybot_app;
ALTER DEFAULT PRIVILEGES FOR ROLE studybot_migrator IN SCHEMA studybot
    GRANT SELECT ON TABLES TO studybot_backup;
ALTER DEFAULT PRIVILEGES FOR ROLE studybot_migrator IN SCHEMA studybot
    GRANT SELECT ON SEQUENCES TO studybot_backup;

-- 기본 권한을 걸고 나면 관리 계정의 멤버십은 거둔다. 관리 계정이 마이그레이션 역할로 행동할 이유가 없다.
REVOKE studybot_migrator FROM CURRENT_USER;
