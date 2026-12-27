-- 앱 역할이 고치거나 지우면 안 되는 테이블에서 쓰기 권한을 회수한다 (infra.md 9.4).
-- - 원장(studybot.penalty_ledger): UPDATE·DELETE (S20, processes 5.11 '원장은 추가만 해요'). 메모 열의 UPDATE만 다시 연다. 계정 삭제가 당사자
--   줄의 메모를 지울 때 쓴다 (사람이 정함 2026-12-22 S20 세션 "메모 칸만 지우기").
-- - 규칙·방장 기록(study_rule_changes, study_owner_changes): UPDATE·DELETE. Flyway 이력(flyway_schema_history): 읽기만 남긴다
--   (S17 후속, 사람이 정함 2026-12-27 "여덟가지를 추천대로 해").
--
-- 평소에는 마이그레이션 V15와 V26이 회수한다. 따로 돌리는 때는 백업을 복원한 뒤뿐이다: 복원은 권한을 빼고(--no-privileges) 테이블을 새로 만들어
-- schema.sql의 기본 권한(UPDATE·DELETE 포함)이 다시 붙고, 두 마이그레이션은 Flyway 이력에 있어 다시 돌지 않는다.
-- 앱을 다시 띄우기 전에 마이그레이션 계정(테이블 소유자)으로 돌린다 (docs/ops/runbooks/restore.md). 여러 번 돌려도 된다.
--
--   psql "<접속 주소, user=studybot_migrator…>" -v ON_ERROR_STOP=1 -f deploy/db/ledger-revoke.sql
--
-- V15보다 오래된 백업에는 원장이, V25보다 오래된 백업에는 기록이 없다. 없는 테이블은 건너뛰고, 앱이 뜰 때 마이그레이션이 테이블을 만들며 회수한다.
DO $$
BEGIN
	IF to_regclass('studybot.penalty_ledger') IS NULL THEN
		RAISE NOTICE '원장 테이블이 없어요. 앱이 뜰 때 마이그레이션 V15가 만들고 권한도 회수해요.';
	ELSE
		-- 테이블의 UPDATE를 회수하면 열 권한도 함께 없어져서, 회수한 다음에 메모 열을 연다.
		REVOKE UPDATE, DELETE, TRUNCATE ON studybot.penalty_ledger FROM studybot_app;
		GRANT UPDATE (memo) ON studybot.penalty_ledger TO studybot_app;
	END IF;

	IF to_regclass('studybot.study_rule_changes') IS NULL THEN
		RAISE NOTICE '규칙·방장 기록 테이블이 없어요. 앱이 뜰 때 마이그레이션 V25가 만들고 V26이 권한을 회수해요.';
	ELSE
		REVOKE UPDATE, DELETE, TRUNCATE ON studybot.study_rule_changes, studybot.study_owner_changes FROM studybot_app;
	END IF;

	REVOKE INSERT, UPDATE, DELETE, TRUNCATE ON studybot.flyway_schema_history FROM studybot_app;
END
$$;
