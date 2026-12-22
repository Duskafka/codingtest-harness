-- 규칙 항목 '공유 카드 벌금 금액 표시' (docs/spec/domain-rules.md R1·R2, processes 5.9, S21, 사람이 정함 2026-12-17 PR #100).
--
-- 켜면 공유 카드(today·weekly)와 디스코드 게시에 벌금 금액이 들어간다. 기본은 끔이고, 바꾸면 다음 스터디 일 버전부터다.
-- 이미 있는 규칙 버전은 모두 끔이다. DEFAULT를 남겨 두어 이 열을 모르는 옛 버전으로 롤백해도 규칙을 바꿀 수 있다.
ALTER TABLE studybot.study_rules ADD COLUMN show_fine_amount BOOLEAN NOT NULL DEFAULT FALSE;
