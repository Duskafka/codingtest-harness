-- 계정을 삭제한 사람의 디스코드 연결(디스코드 사용자 ID)과 아직 쓰지 않은 연결 코드를 지운다 (S30, 5.16, 9.8).
--
-- S30 이전 버전으로 롤백했다가 다시 올린 뒤와 그때 만든 백업을 복원했을 때만 쓴다. 옛 버전은 이 테이블들을 몰라서, 그동안 계정을 삭제한 사람의
-- 연결이 그대로 남는다. deploy/README.md 'S30 이전 버전으로 롤백할 때'와 docs/ops/runbooks/restore.md 4번에서 마이그레이션 계정으로 돌린다.
--
--   psql "<접속 주소, user=studybot_migrator…>" -v ON_ERROR_STOP=1 -f deploy/db/discord-links-erase-deleted-users.sql
--
-- 앱의 계정 삭제(DiscordAccountDeletion)와 같다. 여러 번 돌려도 결과가 같다.
-- src/test/java/com/duskafka/studybot/discord/DiscordAccountDeletionIntegrationTest.java가 이 파일을 그대로 돌려 확인한다.
DELETE FROM studybot.discord_link_codes c
USING studybot.users u
WHERE u.id = c.user_id AND u.deleted_at IS NOT NULL;

DELETE FROM studybot.discord_links l
USING studybot.users u
WHERE u.id = l.user_id AND u.deleted_at IS NOT NULL;
