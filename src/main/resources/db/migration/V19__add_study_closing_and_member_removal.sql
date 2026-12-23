-- 멤버 내보내기와 스터디 닫기 예약 (docs/spec/data-model.md 4.3 `studies`·`memberships`·`seasons`, R13, R14, S23). 앱 테이블은 studybot 스키마에
-- 둔다 (결정 제안서 004). 열의 뜻과 잠금은 결정 제안서 018에 있다.

-- 닫히는 날: 방장이 닫기를 누른 시각이 속한 스터디 일. 판정 배치가 이날을 판정한 뒤 status를 CLOSED로 바꾼다. 그날이 끝나기 전에 취소하면 비운다.
-- CLOSED인데 비어 있으면 예약 없이 닫힌 것(계정 삭제로 마지막 멤버가 나감, 5.16)이다. 그 스터디의 남은 날은 판정하지 않는다 (R14 예외).
ALTER TABLE studybot.studies ADD COLUMN closing_day DATE;

-- 방장이 내보낸 멤버십 (R14). 이 표시가 있으면 그 스터디에 다시 가입할 수 없다. 스스로 탈퇴했거나 계정을 삭제한 행은 FALSE다.
ALTER TABLE studybot.memberships ADD COLUMN removed BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE studybot.memberships ADD CONSTRAINT memberships_removed_ck CHECK (NOT removed OR left_at IS NOT NULL);

-- CANCELLED: 스터디를 닫아서 시작하지 않는 예정 기수 (사람이 정함 2026-12-23 S23 세션 "끝 날짜 고침 + 취소 상태"). 예약을 취소하면 SCHEDULED로 돌아간다.
ALTER TABLE studybot.seasons DROP CONSTRAINT seasons_status_ck;
ALTER TABLE studybot.seasons ADD CONSTRAINT seasons_status_ck
	CHECK (status IN ('SCHEDULED', 'ACTIVE', 'SETTLING', 'CLOSED', 'CANCELLED'));
