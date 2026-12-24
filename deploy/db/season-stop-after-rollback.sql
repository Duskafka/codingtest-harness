-- S27 이전 버전으로 롤백하며 비운 탈퇴 예약을 응답대로 되살린다 (S27, R14, 결정 제안서 020).
--
-- 롤백했다가 다시 올려 새 버전이 뜬 뒤에 돌린다. 먼저 돌리면, 새 버전이 헬스 검사에 실패해 배포 스크립트가 옛 버전을 다시 띄울 때 그 멤버가 스터디에서
-- 바로 빠진다. 롤백한 동안 만든 백업을 복원하고 S27 이후 버전을 띄울 때는 띄우기 전에 돌린다. deploy/README.md 'S27 이전 버전으로 롤백할 때'와
-- docs/ops/runbooks/restore.md 4번에서 마이그레이션 계정으로 돌린다.
--
--   psql "<접속 주소, user=studybot_migrator…>" -v ON_ERROR_STOP=1 -f deploy/db/season-stop-after-rollback.sql
--
-- '그만'이라고 답한 멤버 중 아래를 뺀 사람을 되살린다. 앱이 닫기 예약을 취소할 때와 같은 기준이다 (StudyClosingService#cancel).
-- * 이미 나갔거나(left_at이 있음) 방장이 된 사람
-- * 닫혔거나 닫기를 예약한 스터디. 다음 기수가 없다
-- * 롤백한 동안 마지막 날이 끝난 기수. 다음 기수로 이어갔고 그 판정과 벌금이 있을 수 있어 사람이 본다
--
-- 앱이 떠 있는 채로 돌려도 된다. 앱처럼 스터디 행을 먼저 잠그고(결정 제안서 006) 그 뒤에 응답과 스터디를 읽는다. 그래서 돌리는 사이 멤버가 답을 바꾸거나 방장이
-- 닫기를 예약해도 서로 기다리고, 나중 것이 앞의 결과를 보고 정한다. 한 트랜잭션이 되도록 DO 하나로 쓴다.
--
-- 탈퇴하는 시각은 마지막 날이 끝나는 시각이다. 앱처럼 마지막 날의 규칙 버전으로 센다 (R2, RuleVersionCalendar#startOf). 서머타임 때문에 그 기준 시각이 없거나
-- 두 번 있으면 시계가 처음으로 기준 시각에 닿거나 지나는 순간이다 (StudyCalendar#boundaryOf). AT TIME ZONE은 이때 다른 순간을 골라서, 그 앞뒤 3시간을 1분씩 보며
-- 찾는다.
--
-- 여러 번 돌려도 결과가 같다. src/test/java/com/duskafka/studybot/judgment/SeasonStopRollbackIntegrationTest.java가 이 파일을 그대로 돌려 확인한다.
DO $$
BEGIN
	PERFORM s.id
	FROM studybot.studies s
	WHERE EXISTS (
		SELECT 1 FROM studybot.season_answers a JOIN studybot.seasons se ON se.id = a.season_id
		WHERE se.study_id = s.id AND a.answer = 'STOP'
	)
	ORDER BY s.id
	FOR NO KEY UPDATE;

	UPDATE studybot.memberships m
	SET left_at = stop.ends_at, last_day = stop.last_day
	FROM (
		SELECT a.membership_id, se.end_day AS last_day, boundary.ends_at
		FROM studybot.season_answers a
		JOIN studybot.seasons se ON se.id = a.season_id
		JOIN studybot.studies s ON s.id = se.study_id
		CROSS JOIN LATERAL (
			SELECT (se.end_day + 1) + r.day_boundary AS clock_time FROM studybot.study_rules r
			WHERE r.study_id = s.id AND r.effective_from <= se.end_day
			ORDER BY r.effective_from DESC LIMIT 1
		) rule
		CROSS JOIN LATERAL (
			SELECT min(t) AS ends_at
			FROM generate_series((rule.clock_time AT TIME ZONE s.timezone) - INTERVAL '3 hours',
				(rule.clock_time AT TIME ZONE s.timezone) + INTERVAL '3 hours', INTERVAL '1 minute') t
			WHERE t AT TIME ZONE s.timezone >= rule.clock_time
		) boundary
		WHERE a.answer = 'STOP' AND s.status = 'ACTIVE' AND s.closing_day IS NULL
	) stop
	WHERE m.id = stop.membership_id AND m.left_at IS NULL AND m.role = 'MEMBER' AND stop.ends_at > clock_timestamp();
END
$$;
