-- 이어가기에서 그만하기로 했고 마지막 날이 아직 끝나지 않은 멤버를 옛 버전이 멤버로 보게 한다 (S27, R14, 결정 제안서 020).
--
-- S27 이전 버전으로 롤백하기 직전에만 쓴다. 옛 버전은 left_at이 있으면 이미 나간 사람으로 봐서, 그 멤버가 마지막 날 전에 스터디에서 바로 빠진다. 앱을
-- 멈춘 채 돌리고, 다시 올린 뒤에 season-stop-after-rollback.sql로 되살린다. 응답(season_answers)은 그대로 둔다. deploy/README.md 'S27 이전
-- 버전으로 롤백할 때'에서 마이그레이션 계정으로 돌린다.
--
--   psql "<접속 주소, user=studybot_migrator…>" -v ON_ERROR_STOP=1 -f deploy/db/season-stop-before-rollback.sql
--
-- 여러 번 돌려도 결과가 같다. src/test/java/com/duskafka/studybot/judgment/SeasonStopRollbackIntegrationTest.java가 이 파일을 그대로 돌려 확인한다.
UPDATE studybot.memberships SET left_at = NULL, last_day = NULL WHERE last_day IS NOT NULL AND left_at > now();
