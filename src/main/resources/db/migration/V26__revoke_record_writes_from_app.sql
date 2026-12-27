-- 앱 역할은 규칙·방장 기록(V25)을 고치거나 지우지 못하고, Flyway 이력은 읽기만 한다 (infra.md 9.4, 사람이 정함 2026-12-27 "여덟가지를 추천대로 해").
-- 기록은 더하기만 하는데 기본 권한(deploy/db/schema.sql)이 UPDATE·DELETE까지 줬다. 원장(V15)처럼 코드와 권한으로 둘 다 막는다.
-- Flyway 이력은 마이그레이션 계정이 쓴다. 앱 계정이 고치면 다음 배포에서 앱이 뜨지 못하거나 마이그레이션을 건너뛸 수 있다.
--
-- 로컬·테스트 DB에는 역할이 없어서 있을 때만 한다. 계정 삭제는 이 테이블들을 바꾸지 않는다(사용자 행이 익명으로 남는다, V25).
-- 백업을 복원하면 기본 권한이 다시 붙고 이 마이그레이션은 다시 돌지 않는다. 그때는 deploy/db/ledger-revoke.sql이 원장과 함께 회수한다
-- (docs/ops/runbooks/restore.md).
DO $$
BEGIN
	IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'studybot_app') THEN
		REVOKE UPDATE, DELETE, TRUNCATE ON studybot.study_rule_changes, studybot.study_owner_changes FROM studybot_app;
		REVOKE INSERT, UPDATE, DELETE, TRUNCATE ON studybot.flyway_schema_history FROM studybot_app;
	END IF;
END
$$;
