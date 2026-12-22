-- 빠진 벌금 되돌림(REVERSAL)을 원장에 채운다 (S20, R4 '늦게 처리된 풀이', R10).
--
-- S20 이전 버전으로 롤백했다가 다시 올린 뒤에만 쓴다. 옛 버전은 원장을 몰라서, 그동안 늦게 처리한 풀이로 실패가 성공이 된 날의 벌금이 그대로
-- 남는다. deploy/README.md 'S20 배포 뒤 한 번: 원장 백필'의 확인 쿼리에서 charge_without_fail이 0이 아닐 때 마이그레이션 계정으로 돌린다.
--
--   psql "<접속 주소, user=studybot_migrator…>" -v ON_ERROR_STOP=1 -f deploy/db/ledger-fill-reversals.sql
--
-- 앱의 자동 정정(PenaltyLedger#reverseForLateSolve)과 같은 규칙이다: 그날의 마지막 줄이 CHARGE일 때만 같은 금액으로, 키는 LATE_SOLVE:{CHARGE 줄 ID}.
-- 그래서 여러 번 돌려도, 앱이 떠 있는 동안 돌려도 한 번만 되돌린다. src/test/java/com/duskafka/studybot/judgment/LedgerChargeIntegrationTest.java가
-- 이 파일을 그대로 돌려 확인한다.
--
-- 그사이 정산이 확정된 기수의 날도 되돌린다 (사람이 정함 2026-12-22 S20 세션 "확정된 기수에도 적용해줘"). 옛 버전도 확정된 기수의 판정은 정정하지 않으므로(R4), 여기 걸리는 날은 확정되기 전에 이미 성공으로
-- 정정된 날이다. 판정을 새로 고치는 것이 아니라 그때 남았어야 할 줄을 채운다. 빼면 성공한 날의 벌금이 잔액에 계속 남는다.
INSERT INTO studybot.penalty_ledger (study_id, season_id, user_id, entry_type, amount, member_day_id, created_at, idempotency_key)
SELECT c.study_id, c.season_id, c.user_id, 'REVERSAL', c.amount, c.member_day_id, now(), 'LATE_SOLVE:' || c.id
FROM studybot.penalty_ledger c
	JOIN studybot.member_days md ON md.id = c.member_day_id
WHERE c.entry_type = 'CHARGE' AND md.result = 'SUCCESS' AND md.result_source = 'LATE_SOLVE'
	AND NOT EXISTS (SELECT 1 FROM studybot.penalty_ledger later WHERE later.member_day_id = c.member_day_id AND later.id > c.id)
ORDER BY c.id
ON CONFLICT (idempotency_key) DO NOTHING;
