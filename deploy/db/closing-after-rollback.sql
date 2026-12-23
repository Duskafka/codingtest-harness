-- S23 이전 버전으로 롤백했던 동안 멈춘 스터디 닫기를 이어 준다 (S23, R14, 결정 제안서 018).
--
-- S23 이전 버전으로 롤백했다가 다시 올리기 직전에만 쓴다. 앱을 멈춘 채 돌린다. deploy/README.md 'S23 이전 버전으로 롤백할 때'에서 마이그레이션
-- 계정으로 돌린다.
--
--   psql "<접속 주소, user=studybot_migrator…>" -v ON_ERROR_STOP=1 -f deploy/db/closing-after-rollback.sql
--
-- closing-before-rollback.sql이 바꾼 기수를 다시 취소하고, 롤백한 동안 닫히는 날까지 판정했는데 열려 있는 스터디를 닫는다. 그동안 이미 시작한 기수는
-- 건드리지 않는다. 그 기수에는 판정과 벌금이 있을 수 있어 사람이 본다. 여러 번 돌려도 결과가 같다.
-- src/test/java/com/duskafka/studybot/judgment/StudyClosingRollbackIntegrationTest.java가 이 파일을 그대로 돌려 확인한다.
UPDATE studybot.seasons se
SET status = 'CANCELLED'
FROM studybot.studies s
WHERE s.id = se.study_id AND s.closing_day IS NOT NULL AND se.status = 'SCHEDULED' AND se.start_day > s.closing_day;

UPDATE studybot.studies
SET status = 'CLOSED'
WHERE status = 'ACTIVE' AND closing_day <= last_judged_day;
