-- 계정을 삭제한 사람의 원장 줄에 남은 메모를 지운다 (S20, 5.16, 사람이 정함 2026-12-22 S20 세션 "메모 칸만 지우기").
--
-- S20 이전 버전으로 롤백했다가 다시 올릴 때와 백업을 복원했을 때만 쓴다. 옛 버전은 원장을 몰라서, 그동안 계정을 삭제한 사람의 메모가 그대로 남고
-- 그때 만든 백업에도 들어 있다. deploy/README.md 'S20 배포 뒤 한 번: 원장 백필'의 롤백 문단과 docs/ops/runbooks/restore.md 4번에서
-- 마이그레이션 계정으로 돌린다.
--
--   psql "<접속 주소, user=studybot_migrator…>" -v ON_ERROR_STOP=1 -f deploy/db/ledger-erase-memos.sql
--
-- 앱의 계정 삭제(LedgerAccountDeletion)와 같은 규칙이다: 줄과 금액은 두고 메모만 지우며, 메모가 있어야 하는 음수 정정은 고정 문구로 바꾼다.
-- 삭제한 뒤에 방장이 새로 적은 메모는 앱처럼 그대로 둔다. 여러 번 돌려도 결과가 같다.
-- src/test/java/com/duskafka/studybot/ledger/LedgerAccountDeletionIntegrationTest.java가 이 파일을 그대로 돌려 확인한다.
UPDATE studybot.penalty_ledger l
SET memo = CASE WHEN l.amount < 0 THEN '계정 삭제로 지운 메모' END
FROM studybot.users u
WHERE u.id = l.user_id AND u.deleted_at IS NOT NULL AND l.created_at <= u.deleted_at AND l.memo IS NOT NULL;
