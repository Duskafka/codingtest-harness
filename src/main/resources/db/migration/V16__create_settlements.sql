-- 정산 스냅샷과 주간 정산 알림 (docs/spec/data-model.md 4.3 `settlements`·`notifications`, processes 5.11·5.8, S21). 앱 테이블은 studybot
-- 스키마에 둔다 (결정 제안서 004).
--
-- 원장(penalty_ledger)을 만든 시점에 계산해 고정한 값이다. 한번 넣은 행은 고치지 않는다. 이후의 정정·납부는 다음 스냅샷에 나온다 (5.11).
-- 같은 기간은 한 번만 들어간다. 주간 작업을 다시 돌리거나 겹쳐도 (study_id, period_type, period_start) UNIQUE가 막는다.
--
-- period_type (glossary Settlement)
--   WEEK   스터디 시간대 월요일 09:00에 만드는 앞 주 월~일 스터디 일. period_start는 월요일이다
--   SEASON 기수의 정산이 확정될 때(이의 기간 72시간 뒤). period_start·period_end는 기수의 시작일과 끝 날짜다
-- snapshot에는 사용자 ID와 금액만 있고 이름은 없다. 이름은 보여 줄 때 users에서 찾아, 계정을 삭제하면 지난 정산에서도 익명이 된다 (5.16).
CREATE TABLE studybot.settlements (
	id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
	study_id     BIGINT      NOT NULL REFERENCES studybot.studies (id),
	period_type  TEXT        NOT NULL,
	period_start DATE        NOT NULL,
	period_end   DATE        NOT NULL,
	snapshot     JSONB       NOT NULL,
	created_at   TIMESTAMPTZ NOT NULL,
	CONSTRAINT settlements_study_period_uk UNIQUE (study_id, period_type, period_start),
	CONSTRAINT settlements_period_type_ck CHECK (period_type IN ('WEEK', 'SEASON')),
	CONSTRAINT settlements_period_ck CHECK (period_end >= period_start)
);

-- 알림 종류: S21이 주간 정산(WEEKLY_SETTLEMENT)을 더한다. study_day에는 그 주의 시작일(월요일)이 들어간다.
ALTER TABLE studybot.notifications DROP CONSTRAINT notifications_type_ck;
ALTER TABLE studybot.notifications ADD CONSTRAINT notifications_type_ck
	CHECK (type IN ('REMINDER', 'SHARE_PROMPT', 'RULE_CHANGED', 'DISCORD_STATUS', 'DAILY_RESULT', 'DISCORD_DISABLED',
		'WEEKLY_SETTLEMENT'));
