-- 백업을 복원한 DB에서, 그 백업 뒤에 삭제한 계정을 다시 지운다 (S17 후속, 5.16, 9.8, 사람이 정함 2026-12-26 "다 고치고 받아들여").
--
-- 백업에는 그 시점의 개인정보가 들어 있다. 그대로 앱을 띄우면 이미 계정을 삭제한 사람이 되살아난다. 그래서 스키마를 지우기 전에 삭제한 계정의 목록(사용자 ID,
-- 가입 시각, 삭제 시각)을 뽑아 두고, 복원한 뒤 앱을 띄우기 전에 이 파일을 돌린다. 순서와 명령은 docs/ops/runbooks/restore.md 2-b와 4번에 있다.
--
--   psql "<접속 주소, user=studybot_migrator…>" -v ON_ERROR_STOP=1 -f deploy/db/accounts-erase-deleted-after-backup.sql
--
-- 목록은 /deleted-accounts.csv에서 읽는다. 한 줄에 '사용자 ID,가입 시각,삭제 시각'이다. \copy는 변수를 쓸 수 없어 자리를 정해 둔다.
--
-- 앱의 계정 삭제(AccountDeletionService와 참여자들)와 결과가 같다. 다른 점은 셋이다.
-- * 백업할 때 다른 멤버가 있는 스터디의 방장이었으면, 남은 멤버 가운데 가장 먼저 가입한 사람이 방장이 된다. 앱에서는 넘긴 뒤에만 삭제할 수 있는데, 누구에게
--   넘겼는지는 백업에 없다. 전에 만든 초대는 앱의 위임처럼 철회한다. 바뀐 스터디는 끝에 보여 준다. 새 방장이 화면에서 다시 넘길 수 있다.
--   앱은 이어가기에서 그만하기로 한 멤버에게 넘기지 못하게 하지만(R14), 남은 사람이 그런 멤버뿐이면 그 사람이 맡고 예약은 풀린다. 남은 사람이 있는데
--   방장이 없거나 닫힌 스터디로 두면 남은 날의 판정과 정산이 멈춘다.
-- * 이의가 닫힌 사람에게 알리지 않는다. GitHub App 설치도 지우지 않는다. 처음 삭제할 때 앱이 했다.
-- * 시각은 모두 처음 삭제한 시각이다.
--
-- 목록에 있어도 백업에 없는 사람과 백업에 이미 지워져 있는 사람은 건너뛴다. 복원하면 사용자 번호도 되돌아가 다른 사람이 같은 번호를 받을 수 있으니, 가입 시각까지 같은
-- 사람만 지운다.
--
-- 이 레포의 지금 테이블에 맞춘 파일이다. 더 오래된 백업이면 없는 테이블이나 열 때문에 멈춘다. 그때는 넘어가지 말고 그 백업과 같은 때의 이 파일을 쓴다
-- (restore.md 4번).
-- 한 트랜잭션이라 멈추면 아무것도 바뀌지 않는다. 여러 번 돌려도 결과가 같다.
-- src/test/java/com/duskafka/studybot/DeployRestoreEraseIntegrationTest.java가 이 파일을 그대로 돌려 앱으로 지운 DB와 모든 테이블을 견준다.
\set ON_ERROR_STOP on
BEGIN;

CREATE TEMPORARY TABLE deleted_accounts (
	user_id    BIGINT      NOT NULL,
	created_at TIMESTAMPTZ NOT NULL,
	deleted_at TIMESTAMPTZ NOT NULL
) ON COMMIT DROP;
\copy deleted_accounts FROM '/deleted-accounts.csv' WITH (FORMAT csv)

-- 이번에 지울 사람
CREATE TEMPORARY TABLE erasing ON COMMIT DROP AS
SELECT u.id AS user_id, u.github_id, min(d.deleted_at) AS deleted_at
FROM deleted_accounts d
JOIN studybot.users u ON u.id = d.user_id AND u.created_at = d.created_at
WHERE u.deleted_at IS NULL
GROUP BY u.id, u.github_id;

-- 1. 멤버십. 방장이던 스터디는 새 방장을 정하고, 맡을 사람이 없으면 닫는다 (StudyAccountDeletion, StudySettingsService#delegate).
CREATE TEMPORARY TABLE owned ON COMMIT DROP AS
SELECT m.study_id, m.id AS membership_id, e.deleted_at, next.id AS next_membership_id, next.user_id AS next_owner_id
FROM studybot.memberships m
JOIN erasing e ON e.user_id = m.user_id
LEFT JOIN LATERAL (
	SELECT c.id, c.user_id
	FROM studybot.memberships c
	WHERE c.study_id = m.study_id AND c.id <> m.id
		AND (c.left_at IS NULL OR (c.last_day IS NOT NULL AND c.left_at > now()))
		AND NOT EXISTS (SELECT 1 FROM erasing other WHERE other.user_id = c.user_id)
	ORDER BY c.last_day IS NOT NULL, c.joined_at, c.id
	LIMIT 1
) next ON TRUE
WHERE m.role = 'OWNER' AND m.left_at IS NULL;

UPDATE studybot.memberships m SET role = 'MEMBER'
FROM owned o WHERE m.id = o.membership_id AND o.next_membership_id IS NOT NULL;

UPDATE studybot.memberships m SET role = 'OWNER', left_at = NULL, last_day = NULL
FROM owned o WHERE m.id = o.next_membership_id;

UPDATE studybot.studies s SET owner_id = o.next_owner_id
FROM owned o WHERE s.id = o.study_id AND o.next_owner_id IS NOT NULL;

UPDATE studybot.invitations i SET revoked_at = o.deleted_at
FROM owned o WHERE i.study_id = o.study_id AND o.next_owner_id IS NOT NULL AND i.revoked_at IS NULL;

UPDATE studybot.studies s SET status = 'CLOSED', closing_day = NULL
FROM owned o WHERE s.id = o.study_id AND o.next_owner_id IS NULL AND s.status <> 'CLOSED';

UPDATE studybot.memberships m SET left_at = e.deleted_at, last_day = NULL
FROM erasing e
WHERE m.user_id = e.user_id AND (m.left_at IS NULL OR (m.last_day IS NOT NULL AND m.left_at > e.deleted_at));

-- 2. 사용자 행을 익명으로 바꾼다. 아래에서 부르는 파일들이 deleted_at을 보고 지운다.
UPDATE studybot.users u SET github_id = NULL, github_login = '탈퇴한 사용자', avatar_url = NULL, deleted_at = e.deleted_at
FROM erasing e WHERE u.id = e.user_id;

-- 3. 이의. 닫은 뒤에 곧 지울 수동 인증과의 연결을 비운다 (AppealAccountDeletion).
\ir appeals-erase-deleted-users.sql
UPDATE studybot.appeals a SET self_report_id = NULL
FROM erasing e WHERE a.target_user_id = e.user_id AND a.self_report_id IS NOT NULL;

-- 4. 풀이와 수동 인증 (ProgressAccountDeletion, VerificationAccountDeletion)
DELETE FROM studybot.study_day_solves d USING erasing e WHERE d.user_id = e.user_id;
DELETE FROM studybot.self_reports r USING erasing e WHERE r.user_id = e.user_id;
DELETE FROM studybot.solve_records r USING erasing e WHERE r.user_id = e.user_id;

-- 5. 푸시 구독, 알림 설정, 디스코드 연결, 원장 메모 (NotificationAccountDeletion, DiscordAccountDeletion, LedgerAccountDeletion)
DELETE FROM studybot.push_subscriptions s USING erasing e WHERE s.user_id = e.user_id;
\ir notification-settings-erase-deleted-users.sql
\ir discord-links-erase-deleted-users.sql
\ir ledger-erase-memos.sql

-- 6. GitHub 연결 (GithubAccountDeletion). 가입 전에 설치해 아직 잇지 못한 설치도 이 사람의 것이다. 잇지 못한 채 삭제된 설치는 계정 값만 비운다.
CREATE TEMPORARY TABLE installations ON COMMIT DROP AS
SELECT i.installation_id
FROM studybot.github_installations i
JOIN erasing e ON i.user_id = e.user_id
	OR (i.user_id IS NULL AND i.account_id = e.github_id AND i.account_type = 'User' AND i.installed_by_owner
		AND i.status <> 'DELETED');

UPDATE studybot.github_installations i
SET account_id = NULL, account_login = NULL, account_type = NULL, installed_by_owner = NULL
FROM erasing e WHERE i.user_id IS NULL AND i.status = 'DELETED' AND i.account_id = e.github_id;

DELETE FROM studybot.linked_repositories l
WHERE l.user_id IN (SELECT user_id FROM erasing) OR l.installation_id IN (SELECT installation_id FROM installations);
DELETE FROM studybot.github_installations i USING installations x WHERE i.installation_id = x.installation_id;

-- 7. 로그인 세션 (UserSessions)
DELETE FROM studybot.spring_session s USING erasing e WHERE s.principal_name = e.user_id::text;

SELECT (SELECT count(DISTINCT (user_id, created_at)) FROM deleted_accounts) AS "목록의 계정", count(*) AS "다시 지운 계정" FROM erasing;
SELECT study_id AS "방장이 바뀐 스터디", next_owner_id AS "새 방장의 사용자 ID"
FROM owned WHERE next_owner_id IS NOT NULL ORDER BY study_id;
SELECT study_id AS "맡을 멤버가 없는 스터디(닫힘)" FROM owned WHERE next_owner_id IS NULL ORDER BY study_id;

COMMIT;
