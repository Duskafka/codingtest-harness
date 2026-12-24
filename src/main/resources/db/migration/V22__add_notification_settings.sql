-- 두 번째 알림과 방해 금지 시간 (docs/spec/processes 5.8, S28). 앱 테이블은 studybot 스키마에 둔다 (결정 제안서 004). 어디에 두고 언제 거는지는 결정 제안서
-- 021에 있다.

-- 사람마다 정하는 알림 설정 (사람이 정함 2026-12-23 "멤버마다 개인 설정"). 사람마다 한 행이고 그 사람의 모든 스터디에 쓴다. 행이 없으면 둘 다 꺼짐이다(기본).
-- 계정을 삭제하면 함께 지운다 (사람이 정함 2026-12-24 S28 세션 "함께 지우기").
CREATE TABLE studybot.notification_settings (
	user_id                 BIGINT PRIMARY KEY REFERENCES studybot.users (id),
	-- 두 번째 알림을 마감 몇 분 전에 보낼지. 비어 있으면 꺼짐이다.
	second_reminder_minutes INTEGER,
	-- 방해 금지 시간 [시작, 끝). 시작이 끝보다 늦으면 자정을 넘긴다. 알림이 속한 스터디의 시간대로 센다. 둘 다 비어 있으면 꺼짐이다.
	quiet_start             TIME,
	quiet_end               TIME,
	updated_at              TIMESTAMPTZ NOT NULL,
	CONSTRAINT notification_settings_second_reminder_ck CHECK (second_reminder_minutes BETWEEN 10 AND 180),
	-- 시작과 끝이 같으면 하루 종일인지 꺼짐인지 알 수 없다.
	CONSTRAINT notification_settings_quiet_ck
		CHECK ((quiet_start IS NULL) = (quiet_end IS NULL) AND quiet_start <> quiet_end)
);

-- 방해 금지 시간에 걸려 미룬 시각. 미룬 적이 없으면 비어 있다. 미룰 때 next_attempt_at도 같은 시각으로 바꾸므로 발송기가 행을 고르는 조건은 그대로다. 이 열은
-- 설정을 바꿨을 때 방해 금지 때문에 기다리는 알림만 골라 다시 보게 한다(재시도 대기나 오전 9시에 보낼 기수 요약은 앞당기지 않는다).
ALTER TABLE studybot.notifications ADD COLUMN held_until TIMESTAMPTZ;
