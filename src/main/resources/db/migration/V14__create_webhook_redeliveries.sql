-- 웹훅 누락 복구 (processes 5.14 처리 순서 1, S19). 앱 테이블은 studybot 스키마에 둔다 (결정 제안서 004).
--
-- GitHub는 실패한 전달을 스스로 다시 보내지 않고, 재전송은 3일 안의 전달만 된다 [S34][S35]. 복구 작업(github.recovery)이 15분마다 앱 웹훅의
-- 전달 목록을 보고 실패한 전달을 재전송 요청한다. 재전송은 원래와 같은 전달 GUID(X-GitHub-Delivery)로 오고 재전송임을 알리는 헤더가 없다.
-- 그래서 요청한 전달을 GUID마다 여기 남기고, 수신함 워커가 처리할 때 GUID로 찾아 원래 전달 시각으로 인정한다 (R3, 출처 RECOVERY).
-- 사람이 정함 (2026-12-20 S19 세션 "새 테이블 둘", "GUID당 3번까지", "처음 3일, 이후 5분 겹침", "요청하지 않음").
--
-- 개인정보는 없다 (GUID, 이벤트 이름, 시각, GitHub 전달 ID만).

-- 재전송 기록: 복구 작업이 본 실패 전달 하나(GUID 하나)가 한 행이다.
-- status
--   PENDING   재전송을 요청할 차례 (아직 요청하지 않았거나, 요청·재전송이 실패해 다시 요청할 차례)
--   REQUESTED 재전송을 요청했고 GitHub가 받아들였다(202). 다시 오기를 기다린다
--   RECEIVED  다시 온 전달을 수신함 워커가 처리했다. 또는 복구 작업이 그 GUID의 수신함 행이 처리를 마친 것(처리함·무시함)을 봤다
--             (received_inbox_id). 수신함 행이 DEAD면 관리자가 다시 처리할 때 바뀐다
--   GAVE_UP   3번 요청해도 메우지 못했거나 원래 전달이 3일을 넘겨 더 요청하지 않는다
-- github_delivery_id는 재전송 요청(POST /app/hook/deliveries/{id}/attempts)에 쓰는 GitHub의 전달 ID(숫자)다. GUID와 다르다.
-- original_delivered_at은 전달 목록에 남은 원래 전달 시각이다. 재전송으로 받은 풀이의 인정 시각이다 (R3).
-- first_requested_at은 처음 요청한 시각이다. 워커는 이 시각 뒤에 받은 수신함 행만 재전송으로 본다.
CREATE TABLE studybot.webhook_redeliveries (
	id                    BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
	delivery_guid         TEXT        NOT NULL,
	event_type            TEXT        NOT NULL,
	github_delivery_id    BIGINT      NOT NULL,
	original_delivered_at TIMESTAMPTZ NOT NULL,
	status                TEXT        NOT NULL,
	request_count         INTEGER     NOT NULL DEFAULT 0,
	first_requested_at    TIMESTAMPTZ,
	last_requested_at     TIMESTAMPTZ,
	last_error            TEXT,
	received_inbox_id     BIGINT      REFERENCES studybot.webhook_inbox (id),
	created_at            TIMESTAMPTZ NOT NULL,
	updated_at            TIMESTAMPTZ NOT NULL,
	CONSTRAINT webhook_redeliveries_guid_uk UNIQUE (delivery_guid),
	CONSTRAINT webhook_redeliveries_guid_ck CHECK (delivery_guid <> ''),
	CONSTRAINT webhook_redeliveries_event_type_ck CHECK (event_type <> ''),
	CONSTRAINT webhook_redeliveries_status_ck CHECK (status IN ('PENDING', 'REQUESTED', 'RECEIVED', 'GAVE_UP')),
	-- GUID당 3번까지 요청한다 (사람이 정함 2026-12-20 S19 세션 "GUID당 3번까지").
	CONSTRAINT webhook_redeliveries_request_count_ck CHECK (request_count BETWEEN 0 AND 3),
	-- 요청한 적이 있으면 처음·마지막 요청 시각이 있고, 없으면 둘 다 없다. REQUESTED는 요청한 뒤다.
	CONSTRAINT webhook_redeliveries_requested_at_ck CHECK ((request_count = 0) = (first_requested_at IS NULL)
		AND (first_requested_at IS NULL) = (last_requested_at IS NULL)),
	CONSTRAINT webhook_redeliveries_requested_ck CHECK (status <> 'REQUESTED' OR request_count > 0),
	CONSTRAINT webhook_redeliveries_received_ck CHECK ((status = 'RECEIVED') = (received_inbox_id IS NOT NULL))
);

-- 복구 작업이 요청할 차례인 행을 찾는다.
CREATE INDEX webhook_redeliveries_pending_idx ON studybot.webhook_redeliveries (id) WHERE status = 'PENDING';

-- 확인 지점: 복구 작업이 전달 목록을 어디까지 봤는지. 한 행만 있다.
-- 다음 실행은 checked_until 5분 앞부터 본다 (늦게 목록에 오른 전달을 놓치지 않게, 요청은 GUID 기록으로 한 번만이라 겹쳐 봐도 된다).
-- 행이 없으면(처음) 재전송할 수 있는 최대 범위인 3일 앞부터 본다.
CREATE TABLE studybot.webhook_recovery_checkpoint (
	id            SMALLINT    PRIMARY KEY,
	checked_until TIMESTAMPTZ NOT NULL,
	updated_at    TIMESTAMPTZ NOT NULL,
	CONSTRAINT webhook_recovery_checkpoint_single_ck CHECK (id = 1)
);
