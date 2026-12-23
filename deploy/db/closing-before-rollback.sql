-- 시작하지 않은 채 취소한 기수를 옛 버전이 읽을 수 있는 상태로 바꾼다 (S23, R14, 결정 제안서 018).
--
-- S23 이전 버전으로 롤백하기 직전에만 쓴다. 옛 버전은 기수 상태 CANCELLED를 몰라서, 그 행이 있는 스터디의 화면과 판정이 오류로 멈춘다. 앱을 멈춘 채
-- 돌리고, 다시 올릴 때는 closing-after-rollback.sql로 되돌린다. deploy/README.md 'S23 이전 버전으로 롤백할 때'에서 마이그레이션 계정으로 돌린다.
--
--   psql "<접속 주소, user=studybot_migrator…>" -v ON_ERROR_STOP=1 -f deploy/db/closing-before-rollback.sql
--
-- 여러 번 돌려도 결과가 같다. src/test/java/com/duskafka/studybot/judgment/StudyClosingRollbackIntegrationTest.java가 이 파일을 그대로 돌려 확인한다.
UPDATE studybot.seasons SET status = 'SCHEDULED' WHERE status = 'CANCELLED';
