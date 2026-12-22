-- 원장 (docs/spec/data-model.md 4.3 `penalty_ledger`, processes 5.11, R10, S20). 앱 테이블은 studybot 스키마에 둔다 (결정 제안서 004).
--
-- 벌금·정정·납부·보증금·환급을 한 줄씩 추가만 한다. 잘못된 줄은 고치지 않고 반대 기록으로 바로잡는다 (R10). 잔액은 저장하지 않고 줄의 합으로
-- 계산한다 (R12, 결정 제안서 016). 실제 돈은 다루지 않는다 (D6).
--
-- entry_type (glossary LedgerEntry)
--   CHARGE   판정 실패의 벌금. 판정 배치·관리자 다시 판정·P1 백필이 넣는다. 금액은 그날 규칙의 금액이다 (0원 규칙이면 0)
--   REVERSAL 판정 정정(실패 → 성공)으로 되돌린 CHARGE. 금액은 그 CHARGE와 같다
--   PAYMENT  방장이 적은 납부 (벌금 방식 기수)
--   DEPOSIT  방장이 적은 받은 보증금 (보증금 방식 기수)
--   REFUND   방장이 적은 환급 (보증금 방식 기수)
-- amount는 원 단위 정수다 (5.11). 방장 기록은 0이 아니고, 음수는 잘못 적은 기록의 정정이라 메모가 있어야 한다
-- (사람이 정함 2026-12-21 S20 세션 "0은 거절, 음수는 정정으로 받음").
-- idempotency_key는 같은 일을 두 번 넣지 못하게 막는다 (T9, T23).
--   JUDGE:{member_days.id}            판정의 CHARGE (판정과 백필이 같은 키를 쓴다)
--   LATE_SOLVE:{penalty_ledger.id}    늦게 처리한 풀이의 자동 정정 REVERSAL. 되돌리는 CHARGE 줄의 ID다
--   {UUID}                            방장 기록. 요청 헤더 Idempotency-Key
-- created_by는 방장 기록을 적은 사람이다. 서비스가 넣은 줄은 비어 있다. 계정을 삭제해도 줄은 남고 사용자 행만 익명이 된다 (R14, 5.16).
-- memo는 자유 글이라 개인정보가 들어갈 수 있어서, user_id의 계정을 삭제하면 지운다 (사람이 정함 2026-12-22 S20 세션 "메모 칸만 지우기").
-- 음수 정정은 메모가 있어야 해서 고정 문구로 바꾼다. 줄에서 바뀌는 것은 이 하나뿐이다.
-- appeal_id는 이의 정정(S22)이 채운다. appeals 테이블이 생기는 S22에서 FK를 건다.
CREATE TABLE studybot.penalty_ledger (
	id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
	study_id        BIGINT      NOT NULL REFERENCES studybot.studies (id),
	season_id       BIGINT      NOT NULL REFERENCES studybot.seasons (id),
	user_id         BIGINT      NOT NULL REFERENCES studybot.users (id),
	entry_type      TEXT        NOT NULL,
	amount          INTEGER     NOT NULL,
	member_day_id   BIGINT      REFERENCES studybot.member_days (id),
	appeal_id       BIGINT,
	memo            TEXT,
	created_by      BIGINT      REFERENCES studybot.users (id),
	created_at      TIMESTAMPTZ NOT NULL,
	idempotency_key TEXT        NOT NULL,
	CONSTRAINT penalty_ledger_idempotency_key_uk UNIQUE (idempotency_key),
	CONSTRAINT penalty_ledger_idempotency_key_ck CHECK (idempotency_key <> ''),
	CONSTRAINT penalty_ledger_entry_type_ck CHECK (entry_type IN ('CHARGE', 'REVERSAL', 'PAYMENT', 'DEPOSIT', 'REFUND')),
	-- 판정에서 나온 줄은 멤버 일이 있고 금액이 음수가 아니다. 방장 기록은 적은 사람이 있고 0이 아니며, 음수면 메모가 있다.
	CONSTRAINT penalty_ledger_judgment_ck CHECK (entry_type NOT IN ('CHARGE', 'REVERSAL')
		OR (member_day_id IS NOT NULL AND amount >= 0)),
	CONSTRAINT penalty_ledger_owner_entry_ck CHECK (entry_type NOT IN ('PAYMENT', 'DEPOSIT', 'REFUND')
		OR (created_by IS NOT NULL AND member_day_id IS NULL AND amount <> 0 AND (amount > 0 OR memo IS NOT NULL)))
);

-- 정산: 스터디의 잔액과 한 사람의 줄 (data-model.md '인덱스 (먼저 만들 것)').
CREATE INDEX penalty_ledger_study_user_ix ON studybot.penalty_ledger (study_id, user_id);

-- 판정 정정이 그날의 CHARGE를 찾고, 백필이 이미 옮긴 날을 거른다.
CREATE INDEX penalty_ledger_member_day_ix ON studybot.penalty_ledger (member_day_id) WHERE member_day_id IS NOT NULL;

-- 앱 역할은 원장을 고치거나 지우지 못한다. 계정 삭제가 쓰는 메모 열의 UPDATE만 연다 (infra.md 9.4, 사람이 정함 2026-12-21 S20 세션 "마이그레이션 + 테스트 수정 승인").
-- 테이블의 UPDATE를 회수하면 열 권한도 함께 없어져서, 회수한 다음에 메모 열을 연다.
-- 기본 권한(deploy/db/schema.sql)이 새 테이블에 UPDATE·DELETE까지 주므로 여기서 회수한다. 로컬·테스트 DB에는 역할이 없어서 있을 때만 한다.
-- 백업을 복원하면 기본 권한이 다시 붙고 이 마이그레이션은 다시 돌지 않는다. 그때는 deploy/db/ledger-revoke.sql을 돌린다
-- (docs/ops/runbooks/restore.md).
DO $$
BEGIN
	IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'studybot_app') THEN
		REVOKE UPDATE, DELETE, TRUNCATE ON studybot.penalty_ledger FROM studybot_app;
		GRANT UPDATE (memo) ON studybot.penalty_ledger TO studybot_app;
	END IF;
END
$$;
