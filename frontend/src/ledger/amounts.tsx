import type { Schemas } from '../api/client';
import { formatWon } from '../studies/ruleText';

export type Named = Pick<Schemas['LedgerBalance'], 'userId' | 'login' | 'deleted'>;

/** 화면에 보이는 이름. 계정을 삭제하면 이름이 모두 같아서 사용자 번호로 구별한다 (사람이 정함 2026-12-22 "번호 붙이기"). */
export function nameOf({ userId, login, deleted }: Named): string {
  return deleted ? `${login} #${String(userId)}` : login;
}

/** 낼 돈과 돌려받을 돈 (R12). 음수도 그대로 보이고, 무슨 뜻인지 덧붙인다 (5.11). 원장의 잔액과 정산 스냅샷이 함께 쓴다. */
export function BalanceAmounts({
  balance: { amountOwed, amountRefundable },
}: {
  balance: Pick<Schemas['LedgerBalance'], 'amountOwed' | 'amountRefundable'>;
}) {
  return (
    <div className="member-facts">
      {amountOwed != null ? (
        <span>
          낼 돈 <span className="ledger-amount">{formatWon(amountOwed)}</span>
          {amountOwed < 0 ? <span className="hint">{` (${formatWon(-amountOwed)} 더 냈어요)`}</span> : null}
        </span>
      ) : null}
      {amountRefundable != null ? (
        <span>
          돌려받을 돈 <span className="ledger-amount">{formatWon(amountRefundable)}</span>
          {amountRefundable < 0 ? <span className="hint">{` (${formatWon(-amountRefundable)} 모자라요)`}</span> : null}
        </span>
      ) : null}
    </div>
  );
}

/** 원장 종류마다의 합 중 0원이 아닌 것: "벌금 3,000원", "되돌린 벌금 1,000원". */
export function entryParts(
  sums: Pick<Schemas['LedgerSeasonBalance'], 'charged' | 'reversed' | 'paid' | 'deposited' | 'refunded'>,
): string[] {
  const parts: [string, number][] = [
    ['벌금', sums.charged],
    ['되돌린 벌금', sums.reversed],
    ['납부', sums.paid],
    ['보증금', sums.deposited],
    ['환급', sums.refunded],
  ];
  return parts.filter(([, amount]) => amount !== 0).map(([label, amount]) => `${label} ${formatWon(amount)}`);
}
