-- 계정을 삭제한 사람의 이의를 정리한다 (S22, 5.16, 9.8, 사람이 정함 2026-12-22 S22 세션 "바로 닫기").
--
-- S22 이전 버전으로 롤백했다가 다시 올릴 때와 그때 만든 백업을 복원했을 때만 쓴다. 옛 버전은 이의를 몰라서, 그동안 계정을 삭제한 사람의 사유와
-- 증거 링크가 그대로 남고 열린 이의도 닫히지 않는다. deploy/README.md 'S22 이전 버전으로 롤백할 때'와 docs/ops/runbooks/restore.md 4번에서
-- 마이그레이션 계정으로 돌린다.
--
--   psql "<접속 주소, user=studybot_migrator…>" -v ON_ERROR_STOP=1 -f deploy/db/appeals-erase-deleted-users.sql
--
-- 앱의 계정 삭제(AppealAccountDeletion)와 같은 규칙이다: 신청자나 대상 멤버가 삭제한 열린 이의는 EXPIRED로 닫고, 신청자가 삭제한 이의의 사유와
-- 증거 링크를 지운다. 행과 결정, 판정, 원장은 그대로 둔다. 닫은 시각은 계정을 삭제한 시각이고 신청자에게 알리지는 않는다. 여러 번 돌려도 결과가 같다.
-- src/test/java/com/duskafka/studybot/appeal/AppealAccountDeletionIntegrationTest.java가 이 파일을 그대로 돌려 확인한다.
UPDATE studybot.appeals a
SET status        = CASE WHEN a.status = 'OPEN' THEN 'EXPIRED' ELSE a.status END,
	decided_at    = CASE WHEN a.status = 'OPEN' THEN GREATEST(a.created_at, LEAST(r.deleted_at, t.deleted_at)) ELSE a.decided_at END,
	owner_related = CASE WHEN a.status = 'OPEN' THEN s.owner_id IN (a.requested_by, a.target_user_id) ELSE a.owner_related END,
	reason        = CASE WHEN r.deleted_at IS NOT NULL THEN NULL ELSE a.reason END,
	evidence_url  = CASE WHEN r.deleted_at IS NOT NULL THEN NULL ELSE a.evidence_url END
FROM studybot.users r, studybot.users t, studybot.studies s
WHERE r.id = a.requested_by AND t.id = a.target_user_id AND s.id = a.study_id
	AND ((a.status = 'OPEN' AND (r.deleted_at IS NOT NULL OR t.deleted_at IS NOT NULL))
		OR (r.deleted_at IS NOT NULL AND (a.reason IS NOT NULL OR a.evidence_url IS NOT NULL)));
