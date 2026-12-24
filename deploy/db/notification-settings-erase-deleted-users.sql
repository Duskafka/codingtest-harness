-- 계정을 삭제한 사람의 개인 알림 설정(두 번째 알림, 방해 금지 시간)을 지운다 (S28, 5.16).
--
-- S28 이전 버전으로 롤백했다가 다시 올린 뒤와 그때 만든 백업을 복원했을 때만 쓴다. 옛 버전은 이 설정을 몰라서, 그동안 계정을 삭제한 사람의 설정이
-- 그대로 남는다. deploy/README.md 'S28 이전 버전으로 롤백할 때'와 docs/ops/runbooks/restore.md 4번에서 마이그레이션 계정으로 돌린다.
--
--   psql "<접속 주소, user=studybot_migrator…>" -v ON_ERROR_STOP=1 -f deploy/db/notification-settings-erase-deleted-users.sql
--
-- 앱의 계정 삭제(NotificationAccountDeletion)와 같다. 여러 번 돌려도 결과가 같다.
-- src/test/java/com/duskafka/studybot/auth/AccountDeletionIntegrationTest.java가 이 파일을 그대로 돌려 확인한다.
DELETE FROM studybot.notification_settings s
USING studybot.users u
WHERE u.id = s.user_id AND u.deleted_at IS NOT NULL;
