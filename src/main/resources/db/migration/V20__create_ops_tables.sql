-- 운영 알림, 운영 지표의 하루 합계, 초대 링크를 연 횟수 (docs/spec/metrics.md 10장, infra.md 9.9, processes 5.17, S24).
-- 앱 테이블은 studybot 스키마에 둔다 (결정 제안서 004). 세 테이블을 둔 까닭은 결정 제안서 019에 있다.
-- 사람이 정함 (2026-12-23 S24 세션 "새 테이블 ops_alerts", "하루 합계를 DB에", "링크·날짜별, 로그인 전만").
--
-- 세 테이블 모두 개인정보가 없다. 사용자 ID 열도 두지 않는다.

-- 운영 채널(디스코드)로 보낼 알림. 사용자 알림(notifications)과 섞지 않는다: 그쪽은 스터디가 꼭 있고 발송 성공률 지표에 들어간다.
-- 알릴 일이 생긴 트랜잭션(예: 수신함 행이 DEAD가 되는 쓰기)에서 함께 넣어, 상태만 바뀌고 알림이 사라지는 일이 없게 한다.
-- dedupe_key: 같은 일을 두 번 알리지 않는다. DEAD는 수신함 행마다, GAVE_UP은 전달 GUID마다 하나, 이어지는 문제(판정, 급증)는 서울 날짜로 하루에 하나다.
-- message: 채널에 보낼 한 줄. 종류와 행 ID·GUID·스터디 ID·날짜만 담는다. 이름과 오류 원문은 넣지 않는다.
-- status
--   PENDING 보낼 차례 (다시 시도할 것 포함), SENDING 발송기가 가져감 (locked_until까지), SENT 보냄
--   FAILED  웹훅을 쓸 수 없거나 디스코드가 거절해 더 보내지 않음
CREATE TABLE studybot.ops_alerts (
	id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
	kind            TEXT        NOT NULL,
	dedupe_key      TEXT        NOT NULL,
	message         TEXT        NOT NULL,
	status          TEXT        NOT NULL,
	attempts        INTEGER     NOT NULL DEFAULT 0,
	next_attempt_at TIMESTAMPTZ NOT NULL,
	locked_until    TIMESTAMPTZ,
	sent_at         TIMESTAMPTZ,
	last_error      TEXT,
	created_at      TIMESTAMPTZ NOT NULL,
	CONSTRAINT ops_alerts_dedupe_key_uk UNIQUE (dedupe_key),
	CONSTRAINT ops_alerts_kind_ck CHECK (kind IN ('INBOX_DEAD', 'RECOVERY_GAVE_UP', 'JUDGMENT_FAILED', 'JUDGMENT_DELAYED',
		'NOTIFICATION_FAILURES', 'IDENTIFICATION_FAILURES')),
	-- 한 메시지에 여러 알림을 묶는다. 디스코드 임베드 본문 한도(4096자)를 넘지 않게 한 줄의 길이를 묶는다.
	CONSTRAINT ops_alerts_message_ck CHECK (char_length(message) BETWEEN 1 AND 200),
	CONSTRAINT ops_alerts_status_ck CHECK (status IN ('PENDING', 'SENDING', 'SENT', 'FAILED')),
	CONSTRAINT ops_alerts_attempts_ck CHECK (attempts >= 0),
	-- notifications와 같다: 발송 중일 때만 잠금 만료 시각이, 보낸 것만 보낸 시각이 있다.
	CONSTRAINT ops_alerts_locked_until_ck CHECK ((status = 'SENDING') = (locked_until IS NOT NULL)),
	CONSTRAINT ops_alerts_sent_at_ck CHECK ((status = 'SENT') = (sent_at IS NOT NULL))
);

-- 발송기가 보낼 행을 찾는다. 보낸 행은 넣지 않아 작게 유지된다.
CREATE INDEX ops_alerts_unsent_ix ON studybot.ops_alerts (next_attempt_at) WHERE status IN ('PENDING', 'SENDING');

-- 앱이 직접 잰 값의 하루(서울 날짜) 합계. 앱 메모리의 지표(Micrometer)는 배포하면 사라져 주 단위로 볼 수 없어서 둔다.
-- 앱이 메모리에 모았다가 1분마다, 그리고 꺼질 때 더한다. 서버가 갑자기 죽으면 마지막 1분쯤은 빠진다.
-- metric: common.ops.DailyStat의 이름. 값이 늘 때마다 마이그레이션을 더하지 않으려고 CHECK를 두지 않는다.
-- bucket: 시간을 잰 지표는 그 값이 들어가는 구간의 위 끝(ms)이다. p95를 이 구간으로 어림한다. 그 밖의 지표는 0이다.
CREATE TABLE studybot.ops_daily_stats (
	day       DATE   NOT NULL,
	metric    TEXT   NOT NULL,
	bucket    BIGINT NOT NULL,
	count     BIGINT NOT NULL,
	total     BIGINT NOT NULL,
	max_value BIGINT NOT NULL,
	CONSTRAINT ops_daily_stats_pk PRIMARY KEY (metric, day, bucket),
	CONSTRAINT ops_daily_stats_bucket_ck CHECK (bucket >= 0),
	CONSTRAINT ops_daily_stats_count_ck CHECK (count > 0 AND total >= 0 AND max_value >= 0)
);

-- 초대 링크를 연 횟수 (product 2.5 '초대 링크 열기'). 로그인하지 않은 미리보기만 센다. 누가 열었는지는 남기지 않는다.
-- day는 서울 날짜다.
CREATE TABLE studybot.invitation_opens (
	invitation_id BIGINT NOT NULL REFERENCES studybot.invitations (id),
	day           DATE   NOT NULL,
	opens         BIGINT NOT NULL,
	CONSTRAINT invitation_opens_pk PRIMARY KEY (invitation_id, day),
	CONSTRAINT invitation_opens_opens_ck CHECK (opens > 0)
);
