-- 기수 이어가기 (docs/spec/data-model.md 4.3 `memberships`·`seasons`·`notifications`, R13, R14, S27). 앱 테이블은 studybot 스키마에 둔다
-- (결정 제안서 004). 열의 뜻과 잠금은 결정 제안서 020에 있다.

-- 이어가기에서 그만한 멤버의 마지막 날 (R14 '이어가기에서 그만한 멤버'). 그만한 멤버십에만 있고, 스스로 탈퇴했거나 내보낸 행은 비어 있다.
-- 이 값이 있으면 left_at은 마지막 날이 끝나는 시각(다음 기수 첫날이 시작하는 시각)이다. 응답할 때 미리 남겨서 left_at이 지금보다 뒤일 수 있고, 그때까지는 아직
-- 멤버다. 그래서 '지금 멤버'는 left_at이 비었는지가 아니라 지금보다 뒤인지까지 본다.
ALTER TABLE studybot.memberships ADD COLUMN last_day DATE;
-- 방장은 늘 이어가서 그만둘 수 없다 (R13). 위임과 겹쳐도 DB가 막는다.
ALTER TABLE studybot.memberships ADD CONSTRAINT memberships_last_day_ck
	CHECK (last_day IS NULL OR (left_at IS NOT NULL AND NOT removed AND role = 'MEMBER'));

-- 이어가기 응답 (R13 '이어가기 확인'). 기수가 끝나기 전에 받은 마지막 값 하나다. 행이 없으면 답하지 않은 것이고, 답하지 않은 멤버는 이어간다.
-- 사용자 ID를 두지 않아 계정을 삭제해도 멤버십처럼 익명으로 남는다 (5.16).
CREATE TABLE studybot.season_answers (
	season_id     BIGINT      NOT NULL REFERENCES studybot.seasons (id),
	membership_id BIGINT      NOT NULL REFERENCES studybot.memberships (id),
	answer        TEXT        NOT NULL,
	answered_at   TIMESTAMPTZ NOT NULL,
	PRIMARY KEY (season_id, membership_id),
	CONSTRAINT season_answers_answer_ck CHECK (answer IN ('CONTINUE', 'STOP'))
);

-- 알림 종류: S27이 이어가기 질문(SEASON_CONTINUE)과 기수 요약(SEASON_SUMMARY)을 더한다 (5.8, 5.13).
ALTER TABLE studybot.notifications DROP CONSTRAINT notifications_type_ck;
ALTER TABLE studybot.notifications ADD CONSTRAINT notifications_type_ck
	CHECK (type IN ('REMINDER', 'SHARE_PROMPT', 'RULE_CHANGED', 'DISCORD_STATUS', 'DAILY_RESULT', 'DISCORD_DISABLED',
		'WEEKLY_SETTLEMENT', 'APPEAL', 'SEASON_CONTINUE', 'SEASON_SUMMARY'));
