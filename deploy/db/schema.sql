-- studybot 스키마와 역할별 권한 (S17, infra.md 9.4, 결정 제안서 004 '적용 방법').
--
-- roles.sql이 역할을 만든 뒤 부른다. 따로 돌리는 때는 복구뿐이다: 마이그레이션 계정으로 스키마를 지운 뒤
-- 관리 계정으로 이 파일을 돌려 빈 스키마와 기본 권한을 다시 만든다 (docs/ops/runbooks/restore.md).
--
--   psql "<관리 계정 접속 주소>" -v ON_ERROR_STOP=1 -f deploy/db/schema.sql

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
