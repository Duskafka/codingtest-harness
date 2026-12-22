import { useState } from 'react';
import type { Schemas } from '../api/client';
import { ErrorNotice, Loading, StaleNotice } from '../components/Notice';
import { BalanceAmounts, entryParts, nameOf } from '../ledger/amounts';
import { ShareButtons } from '../share/ShareButtons';
import { formatInstant, formatStudyDay, formatWon } from '../studies/ruleText';
import { useSettlements, type Settlement, type SettlementPeriod } from './queries';

type Study = Schemas['StudyDetailResponse'];
type Member = Settlement['members'][number];

const EMPTY: Record<SettlementPeriod, string> = {
  WEEK: '아직 주간 정산이 없어요. 벌금 방식이 있는 기수가 시작되면 월요일 오전 9시에 지난주 정산을 남겨요.',
  SEASON: '아직 확정된 기수 정산이 없어요. 기수가 끝나고 이의 기간 72시간이 지나면 남겨요.',
};

/**
 * 주간·기수 정산 (화면 11, S21, 5.11). 만든 때의 금액을 그대로 보여 준다. 방장은 가장 최근 주간 정산을 단톡방에 보낸다 (5.9). 혼자 쓰기 스터디는
 * 공유가 없다 (R15).
 */
export function Settlements({ study }: { study: Study }) {
  const [period, setPeriod] = useState<SettlementPeriod>('WEEK');
  const settlements = useSettlements(study.id, period);
  const canShare = study.myRole === 'OWNER' && study.mode === 'GROUP' && period === 'WEEK';
  return (
    <section className="stack" aria-labelledby="settlements-heading">
      <div className="section-head">
        <h2 id="settlements-heading">정산 내역</h2>
        <span className="ledger-filter">
          <label htmlFor="settlement-period">정산 종류</label>
          <select
            id="settlement-period"
            value={period}
            onChange={(event) => {
              setPeriod(event.target.value as SettlementPeriod);
            }}
          >
            <option value="WEEK">주간</option>
            <option value="SEASON">기수</option>
          </select>
        </span>
      </div>
      {settlements.isPending ? (
        <Loading />
      ) : settlements.isLoadingError ? (
        <ErrorNotice error={settlements.error} fallback="정산을 불러오지 못했어요. 잠시 뒤 다시 열어 주세요." />
      ) : (
        <>
          {settlements.isRefetchError ? (
            <StaleNotice
              text="정산을 새로 불러오지 못했어요. 아래는 마지막으로 받은 내용이라 지금과 다를 수 있어요."
              onRetry={() => {
                void settlements.refetch();
              }}
              retrying={settlements.isFetching}
            />
          ) : null}
          {settlements.data.length === 0 ? (
            <div className="empty">
              <p>{EMPTY[period]}</p>
            </div>
          ) : (
            <>
              {canShare ? (
                <div className="stack">
                  <p className="muted">가장 최근 주간 정산을 단톡방에 보내요.</p>
                  <ShareButtons studyId={study.id} type="weekly" />
                </div>
              ) : null}
              {settlements.data.map((settlement, index) => (
                <SettlementItem key={`${period}-${settlement.periodStart}`} settlement={settlement} study={study} open={index === 0} />
              ))}
            </>
          )}
        </>
      )}
      {settlements.hasNextPage ? (
        <div className="more">
          <button
            type="button"
            className="button button-quiet"
            onClick={() => {
              void settlements.fetchNextPage();
            }}
            disabled={settlements.isFetchingNextPage}
          >
            정산 더 보기
          </button>
          {settlements.isFetchNextPageError && !settlements.isFetchingNextPage ? (
            <span className="notice-inline" role="alert">
              더 불러오지 못했어요. 정산 더 보기를 다시 눌러 주세요.
            </span>
          ) : null}
        </div>
      ) : null}
    </section>
  );
}

/** 정산 하나. 가장 최근 것만 펼쳐 둔다. */
function SettlementItem({ settlement, study, open }: { settlement: Settlement; study: Study; open: boolean }) {
  const title = titleOf(settlement);
  return (
    <details className="settlement-item" open={open}>
      <summary>{title}</summary>
      <p className="hint">
        {`${formatInstant(settlement.createdAt, study.timezone)}에 만든 값이에요. 그 뒤의 정정과 납부는 다음 주간 정산에 나와요.`}
        {settlement.previousPeriodStart != null
          ? ` 변동은 ${formatStudyDay(settlement.previousPeriodStart)}에 시작한 주의 정산과 견준 금액이에요.`
          : null}
      </p>
      <ul className="member-list" aria-label={`${title} 정산`}>
        {settlement.members.map((member) => (
          <li key={member.userId} className="member">
            <div className="member-main">
              <div className="member-head">
                <span className="member-login">{nameOf(member)}</span>
                {member.active ? null : <span className="badge badge-quiet">나간 멤버</span>}
              </div>
              <BalanceAmounts balance={member} />
              {member.change != null ? (
                <span className="hint">{changeText(member.change, settlement.previousPeriodStart == null)}</span>
              ) : null}
            </div>
          </li>
        ))}
      </ul>
    </details>
  );
}

/** 주간은 "12월 14일 ~ 12월 20일", 기수는 "1기 (12월 7일 ~ 1월 3일)". */
function titleOf({ seasonSeq, periodStart, periodEnd }: Settlement): string {
  const days = `${formatStudyDay(periodStart)} ~ ${formatStudyDay(periodEnd)}`;
  return seasonSeq != null ? `${String(seasonSeq)}기 (${days})` : days;
}

/**
 * 앞 주간 정산 뒤에 바뀐 금액: "지난 정산 뒤 낼 돈 -1,500원 (벌금 5,000원 · 납부 2,500원)". 첫 정산은 견줄 것이 없어 처음부터의 합이다:
 * "처음부터 벌금 4,000원 · 납부 1,500원".
 */
function changeText(change: NonNullable<Member['change']>, first: boolean): string {
  const entries = entryParts(change);
  if (first) {
    return entries.length === 0 ? '아직 원장 기록 없음' : `처음부터 ${entries.join(' · ')}`;
  }
  if (entries.length === 0) {
    return '지난 정산 뒤 변동 없음';
  }
  const balances = [signed('낼 돈', change.owed), signed('돌려받을 돈', change.refundable)].filter((text) => text !== null);
  return balances.length === 0
    ? `지난 정산 뒤 ${entries.join(' · ')}`
    : `지난 정산 뒤 ${balances.join(' · ')} (${entries.join(' · ')})`;
}

/** 바뀐 잔액. 늘었으면 +를 붙인다. 바뀌지 않았으면 말하지 않는다. */
function signed(label: string, amount: number | null | undefined): string | null {
  return amount == null || amount === 0 ? null : `${label} ${amount > 0 ? '+' : ''}${formatWon(amount)}`;
}
