-- 이의 (docs/spec/data-model.md 4.3 `appeals`·`penalty_ledger`·`notifications`, processes 5.12, R7·R11, OD-12, S22). 앱 테이블은 studybot
-- 스키마에 둔다 (결정 제안서 004). 표에 없는 열과 잠금 순서는 결정 제안서 017에 있다.
--
-- type (glossary Appeal)
--   JUDGMENT              본인 판정 정정 요청. 신청자와 대상 멤버가 같다
--   SELF_REPORT_OBJECTION 다른 멤버의 수동 인증에 대한 반대. 대상 멤버는 그 수동 인증을 낸 사람이다
-- status
--   OPEN     결정을 기다림
--   ACCEPTED 방장이 인정. 판정·원장 정정과 같은 트랜잭션에서 바뀐다
--   REJECTED 방장이 기각
--   EXPIRED  신청하고 7일 동안 결정이 없어 자동 기각했거나, 신청자나 대상 멤버가 계정을 삭제해 닫음. 결정한 사람이 없다
-- member_day_id는 두 종류 모두 채운다. 수동 인증은 그날 센 것이라 멤버 일이 늘 있다. 스터디 일은 이 행에서 읽는다.
-- self_report_id는 반대의 대상이다. 대상 멤버가 계정을 삭제하면 수동 인증이 지워져서 비운다 (5.16).
-- reason·evidence_url은 신청자의 자유 글이라 신청자가 계정을 삭제하면 지운다 (9.8).
-- owner_related는 '방장 본인 건'(방장이 신청자이거나 대상)인지다. 열려 있는 동안은 지금 방장으로 계산하고, 닫을 때 그때의 방장으로 정한다
-- (사람이 정함 2026-12-22 S22 세션 "결정한 때의 방장").
-- result_before·result_after는 인정한 이의가 그날 판정에 한 일이다. 판정 전이면 비어 있다. replaced는 뺀 수동 인증 대신 같은 문제의
-- GitHub 풀이를 셌다는 표시다 (사람이 정함 2026-12-22 S22 세션 "GitHub 풀이로 대신 셈").
CREATE TABLE studybot.appeals (
	id             BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
	study_id       BIGINT      NOT NULL REFERENCES studybot.studies (id),
	type           TEXT        NOT NULL,
	-- 외래 키 확인은 만든 순서대로 잠근다. 수동 인증을 멤버 일보다 먼저 잠그는 순서(결정 제안서 017)에 맞춰 이 줄이 먼저다.
	self_report_id BIGINT      REFERENCES studybot.self_reports (id),
	member_day_id  BIGINT      NOT NULL REFERENCES studybot.member_days (id),
	requested_by   BIGINT      NOT NULL REFERENCES studybot.users (id),
	target_user_id BIGINT      NOT NULL REFERENCES studybot.users (id),
	reason         TEXT,
	evidence_url   TEXT,
	status         TEXT        NOT NULL,
	owner_related  BOOLEAN,
	result_before  TEXT,
	result_after   TEXT,
	replaced       BOOLEAN     NOT NULL DEFAULT FALSE,
	created_at     TIMESTAMPTZ NOT NULL,
	decided_by     BIGINT      REFERENCES studybot.users (id),
	decided_at     TIMESTAMPTZ,
	CONSTRAINT appeals_type_ck CHECK (type IN ('JUDGMENT', 'SELF_REPORT_OBJECTION')),
	CONSTRAINT appeals_status_ck CHECK (status IN ('OPEN', 'ACCEPTED', 'REJECTED', 'EXPIRED')),
	-- 판정 정정은 본인 것, 반대는 남의 것이다 (R11, api.md 4.5).
	CONSTRAINT appeals_target_ck CHECK ((type = 'JUDGMENT') = (requested_by = target_user_id)),
	CONSTRAINT appeals_self_report_ck CHECK (CASE WHEN type = 'JUDGMENT' THEN self_report_id IS NULL
		ELSE status <> 'OPEN' OR self_report_id IS NOT NULL END),
	CONSTRAINT appeals_reason_ck CHECK ((status <> 'OPEN' OR reason IS NOT NULL) AND char_length(reason) BETWEEN 1 AND 1000),
	CONSTRAINT appeals_evidence_url_ck CHECK (evidence_url ~* '^https?://' AND char_length(evidence_url) <= 2000),
	-- 닫힌 이의에만, 그리고 늘 닫힌 시각과 방장 본인 건인지가 있다. 결정한 사람은 방장이 결정했을 때만 있다.
	CONSTRAINT appeals_closed_ck CHECK ((status = 'OPEN') = (decided_at IS NULL) AND (status = 'OPEN') = (owner_related IS NULL)),
	CONSTRAINT appeals_decided_by_ck CHECK ((status IN ('ACCEPTED', 'REJECTED')) = (decided_by IS NOT NULL)),
	CONSTRAINT appeals_result_ck CHECK (result_before IN ('SUCCESS', 'FAIL', 'EXEMPT_REST', 'EXEMPT_TICKET')
		AND result_after IN ('SUCCESS', 'FAIL', 'EXEMPT_REST', 'EXEMPT_TICKET')),
	CONSTRAINT appeals_correction_ck CHECK ((result_before IS NULL) = (result_after IS NULL)
		AND (status = 'ACCEPTED' OR (result_before IS NULL AND NOT replaced)))
);

-- 대상별 열린 이의는 하나다 (data-model 4.3).
CREATE UNIQUE INDEX appeals_open_judgment_uk ON studybot.appeals (member_day_id)
	WHERE status = 'OPEN' AND type = 'JUDGMENT';
CREATE UNIQUE INDEX appeals_open_objection_uk ON studybot.appeals (self_report_id)
	WHERE status = 'OPEN' AND type = 'SELF_REPORT_OBJECTION';

-- 이의함: 스터디의 이의를 최근 것부터.
CREATE INDEX appeals_study_ix ON studybot.appeals (study_id, id);
-- 자동 기각할 이의를 찾는다.
CREATE INDEX appeals_open_created_ix ON studybot.appeals (created_at) WHERE status = 'OPEN';
-- 계정 삭제가 그 사람의 이의를 찾는다. 수동 인증을 지울 때 외래 키 확인도 self_report_id로 찾는다.
CREATE INDEX appeals_requested_by_ix ON studybot.appeals (requested_by);
CREATE INDEX appeals_target_user_ix ON studybot.appeals (target_user_id);
CREATE INDEX appeals_self_report_ix ON studybot.appeals (self_report_id) WHERE self_report_id IS NOT NULL;

-- 이의 정정으로 생긴 원장 줄이 그 이의를 가리킨다 (V15가 S22로 미룬 FK). 지금까지는 채운 적이 없다.
ALTER TABLE studybot.penalty_ledger ADD CONSTRAINT penalty_ledger_appeal_id_fk
	FOREIGN KEY (appeal_id) REFERENCES studybot.appeals (id);

-- 알림 종류: S22가 이의(APPEAL)를 더한다. 신청은 방장에게, 결정·자동 기각은 신청자에게 간다 (5.8). 인정된 반대는
-- 대상 멤버에게도 간다 (사람이 정함 2026-12-22 S22 세션 "인정됐을 때만").
ALTER TABLE studybot.notifications DROP CONSTRAINT notifications_type_ck;
ALTER TABLE studybot.notifications ADD CONSTRAINT notifications_type_ck
	CHECK (type IN ('REMINDER', 'SHARE_PROMPT', 'RULE_CHANGED', 'DISCORD_STATUS', 'DAILY_RESULT', 'DISCORD_DISABLED',
		'WEEKLY_SETTLEMENT', 'APPEAL'));
