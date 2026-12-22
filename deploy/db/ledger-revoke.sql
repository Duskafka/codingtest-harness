-- 원장(studybot.penalty_ledger)에서 앱 역할의 UPDATE·DELETE를 회수한다 (S20, infra.md 9.4, processes 5.11 '원장은 추가만 해요').
-- 메모 열의 UPDATE만 다시 연다. 계정 삭제가 당사자 줄의 메모를 지울 때 쓴다 (사람이 정함 2026-12-22 S20 세션 "메모 칸만 지우기").
--
-- 평소에는 마이그레이션 V15가 회수한다. 따로 돌리는 때는 백업을 복원한 뒤뿐이다: 복원은 권한을 빼고(--no-privileges) 테이블을 새로 만들어
-- schema.sql의 기본 권한(UPDATE·DELETE 포함)이 다시 붙고, V15는 Flyway 이력에 있어 다시 돌지 않는다.
-- 앱을 다시 띄우기 전에 마이그레이션 계정(테이블 소유자)으로 돌린다 (docs/ops/runbooks/restore.md). 여러 번 돌려도 된다.
--
--   psql "<접속 주소, user=studybot_migrator…>" -v ON_ERROR_STOP=1 -f deploy/db/ledger-revoke.sql
--
-- V15보다 오래된 백업에는 원장 테이블이 없다. 그때는 아무것도 하지 않고, 앱이 뜰 때 V15가 테이블을 만들며 회수한다.
DO $$
BEGIN
	IF to_regclass('studybot.penalty_ledger') IS NULL THEN
		RAISE NOTICE '원장 테이블이 없어요. 앱이 뜰 때 마이그레이션 V15가 만들고 권한도 회수해요.';
	ELSE
		-- 테이블의 UPDATE를 회수하면 열 권한도 함께 없어져서, 회수한 다음에 메모 열을 연다.
		REVOKE UPDATE, DELETE, TRUNCATE ON studybot.penalty_ledger FROM studybot_app;
		GRANT UPDATE (memo) ON studybot.penalty_ledger TO studybot_app;
	END IF;
END
$$;
