-- S23 이전 버전으로 롤백했던 동안 멈춘 스터디 닫기를 이어 준다 (S23, R14, 결정 제안서 018).
--
-- S23 이전 버전으로 롤백했다가 다시 올려 새 버전이 뜬 뒤에 돌린다. 먼저 돌리면, 새 버전이 헬스 검사에 실패해 배포 스크립트가 옛 버전을 다시 띄울
-- 때 옛 버전이 CANCELLED를 읽고 멈춘다. 롤백한 동안 만든 백업을 복원하고 S23 이후 버전을 띄울 때는 띄우기 전에 돌린다. deploy/README.md 'S23 이전 버전으로 롤백할
-- 때'와 docs/ops/runbooks/restore.md 4번에서 마이그레이션 계정으로 돌린다.
--
--   psql "<접속 주소, user=studybot_migrator…>" -v ON_ERROR_STOP=1 -f deploy/db/closing-after-rollback.sql
--
-- 1. closing-before-rollback.sql이 바꾼 기수를 다시 취소한다. 그동안 이미 시작한 기수는 건드리지 않는다. 그 기수에는 판정과 벌금이 있을 수 있어
--    사람이 본다.
-- 2. 닫히는 날을 판정하기 전에 닫힌 스터디의 예약을 지운다. 그동안 마지막 멤버가 계정을 삭제한 것이라 예약으로 닫힌 것이 아니다 (R14 예외, 5.16).
--    옛 버전은 상태만 바꾸고 예약은 남겨 둔다.
-- 3. 닫히는 날까지 판정했는데 열려 있는 스터디를 닫는다.
--
-- 여러 번 돌려도 결과가 같다.
-- src/test/java/com/duskafka/studybot/judgment/StudyClosingRollbackIntegrationTest.java가 이 파일을 그대로 돌려 확인한다.
UPDATE studybot.seasons se
SET status = 'CANCELLED'
FROM studybot.studies s
WHERE s.id = se.study_id AND s.closing_day IS NOT NULL AND se.status = 'SCHEDULED' AND se.start_day > s.closing_day;

UPDATE studybot.studies
SET closing_day = NULL
WHERE status = 'CLOSED' AND closing_day IS NOT NULL AND (last_judged_day IS NULL OR last_judged_day < closing_day);

UPDATE studybot.studies
SET status = 'CLOSED'
WHERE status = 'ACTIVE' AND closing_day <= last_judged_day;
