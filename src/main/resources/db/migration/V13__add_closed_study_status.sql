-- 닫힌 스터디 상태 (docs/spec/data-model.md 4.3 `studies`, glossary `StudyStatus`, processes 5.16, R14, S15 후속).
-- 계정 삭제로 마지막 활성 멤버(혼자 남은 방장)가 나간 스터디는 같은 트랜잭션에서 CLOSED가 된다 (사람이 정함 2026-11-29
-- "닫는 상태 CLOSED 추가", "바로 닫고 남은 날은 판정 안 함"). 판정 배치·마감 전 알림은 ACTIVE 스터디만 다룬다.
ALTER TABLE studybot.studies DROP CONSTRAINT studies_status_ck;
ALTER TABLE studybot.studies ADD CONSTRAINT studies_status_ck CHECK (status IN ('ACTIVE', 'CLOSED'));
