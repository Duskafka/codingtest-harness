import { useState, type SyntheticEvent } from 'react';
import { Link, useParams } from 'react-router';
import { ApiError, type Schemas } from '../api/client';
import { ErrorNotice, Loading, StaleNotice } from '../components/Notice';
import { RequireLogin } from '../components/RequireLogin';
import { isRejected, useLedger, useRecordEntry, type LedgerEntry, type LedgerEntryRequest } from '../ledger/queries';
import { parseStudyId, useStudyDetail } from '../studies/queries';
import { formatInstant, formatStudyDay, formatWon, timeZoneNote } from '../studies/ruleText';
import { StudyNotFound } from '../studies/StudyNotFound';

type Study = Schemas['StudyDetailResponse'];
type Season = Schemas['LedgerSeason'];
type Balance = Schemas['LedgerBalance'];
/** 고를 수 있는 멤버. */
type MemberChoice = Pick<Balance, 'userId' | 'login' | 'active' | 'deleted'>;
type EntryType = LedgerEntry['entryType'];
type OwnerEntryType = LedgerEntryRequest['entryType'];

const TITLE = '정산';

/** 한 줄의 최대 금액과 메모 길이. 서버 검증과 같다 (LedgerEntryRequest). */
const MAX_AMOUNT = 10_000_000;
const MEMO_MAX = 200;

const ENTRY_LABEL: Record<EntryType, string> = {
  CHARGE: '벌금',
  REVERSAL: '벌금 되돌림',
  PAYMENT: '납부',
  DEPOSIT: '보증금 받음',
  REFUND: '환급함',
};

/** 기수의 벌금 방식마다 방장이 적을 수 있는 종류 (사람이 정함 2026-12-21). 서버도 같은 규칙으로 거절한다. */
const RECORDABLE: Record<Season['penaltyType'], readonly OwnerEntryType[]> = {
  NONE: [],
  FINE: ['PAYMENT'],
  DEPOSIT_REFUND: ['DEPOSIT', 'REFUND'],
};

const RECORD_FALLBACK =
  '기록됐는지 확인하지 못했어요. 아래 원장 기록에 보이지 않으면 그대로 다시 눌러 주세요. 같은 내용이면 두 번 기록되지 않아요.';

/**
 * 정산 (화면 11, `/studies/{id}/settlement`, 사람이 정함 2026-12-21): 멤버별 잔액, 방장의 납부·보증금·환급 기록, 원장 줄.
 * 모든 멤버가 모두의 잔액·줄·메모를 본다. 실제 돈은 다루지 않는다 (D6).
 */
export function SettlementPage() {
  return (
    <RequireLogin title={TITLE} reason="정산은 스터디 멤버만 볼 수 있어요. 먼저 로그인해요.">
      <Settlement />
    </RequireLogin>
  );
}

function Settlement() {
  const studyId = parseStudyId(useParams().studyId);
  const detail = useStudyDetail(studyId ?? 0, studyId !== null);
  if (studyId === null || (detail.error instanceof ApiError && detail.error.status === 404)) {
    return <StudyNotFound title={TITLE} />;
  }
  if (detail.isLoadingError) {
    return (
      <section className="page">
        <h1>{TITLE}</h1>
        <ErrorNotice error={detail.error} fallback="스터디 정보를 불러오지 못했어요. 잠시 뒤 다시 열어 주세요." />
      </section>
    );
  }
  if (detail.data === undefined) {
    return <Loading />;
  }
  return <SettlementView study={detail.data} />;
}

function SettlementView({ study }: { study: Study }) {
  const ledger = useLedger(study.id);
  return (
    <section className="page settlement">
      <div className="page-head">
        <div className="title-block">
          <p className="kicker">{TITLE}</p>
          <h1>{study.name}</h1>
        </div>
      </div>
      <p className="study-links">
        <Link to={`/studies/${String(study.id)}/today`}>오늘 현황</Link>
        <Link to={`/studies/${String(study.id)}`}>스터디 정보</Link>
      </p>
      <p className="muted">서비스는 돈을 받거나 보내지 않아요. 멤버끼리 주고받은 돈을 방장이 확인해 적은 기록이에요.</p>
      {ledger.isPending ? (
        <Loading />
      ) : ledger.isLoadingError ? (
        <ErrorNotice error={ledger.error} fallback="원장을 불러오지 못했어요. 잠시 뒤 다시 열어 주세요." />
      ) : (
        <>
          {ledger.isRefetchError ? (
            <StaleNotice
              text="원장을 새로 불러오지 못했어요. 아래는 마지막으로 받은 내용이라 지금과 다를 수 있어요."
              onRetry={() => {
                void ledger.refetch();
              }}
              retrying={ledger.isFetching}
            />
          ) : null}
          <Balances balances={ledger.data.balances} seasons={ledger.data.seasons} />
          {study.myRole === 'OWNER' ? (
            <RecordSection
              study={study}
              seasons={ledger.data.seasons}
              currentSeasonId={ledger.data.currentSeasonId}
              members={[
                ...ledger.data.balances,
                // 줄이 없는 나간 멤버는 잔액에는 없지만, 뒤늦게 받은 돈을 적을 수 있다 (R14)
                ...ledger.data.formerMembers.map((member) => ({ ...member, active: false })),
              ]}
            />
          ) : null}
          <Entries study={study} balances={ledger.data.balances} />
        </>
      )}
    </section>
  );
}

/** 시작했고 방장이 기록할 수 있는 기수. */
function recordableSeasons(seasons: Season[]): Season[] {
  return seasons.filter((season) => season.started && RECORDABLE[season.penaltyType].length > 0);
}

/** 멤버별 잔액 (R12). 벌금 방식 기수의 낼 돈과 보증금 방식 기수의 돌려받을 돈을 따로 보여 준다. 음수도 그대로 보인다 (5.11). */
function Balances({ balances, seasons }: { balances: Balance[]; seasons: Season[] }) {
  const seqOf = new Map(seasons.map((season) => [season.id, season.seq]));
  return (
    <section className="stack" aria-labelledby="balance-heading">
      <h2 id="balance-heading">잔액</h2>
      {recordableSeasons(seasons).length === 0 ? (
        <p className="notice">벌금 방식이 있는 기수가 아직 없어요. 벌금 방식을 정한 기수가 시작되면 멤버마다 금액이 보여요.</p>
      ) : (
        <ul className="member-list">
          {balances.map((balance) => (
            <li key={balance.userId} className="member">
              {balance.avatarUrl != null ? (
                <img className="avatar" src={balance.avatarUrl} alt="" width={32} height={32} />
              ) : (
                <span className="avatar avatar-empty" aria-hidden="true" />
              )}
              <div className="member-main">
                <div className="member-head">
                  <span className="member-login">{nameOf(balance)}</span>
                  {balance.active ? null : <span className="badge badge-quiet">나간 멤버</span>}
                </div>
                <BalanceAmounts balance={balance} />
                {balance.seasons.map((season) => (
                  <span key={season.seasonId} className="hint">
                    {seasonBreakdown(seqOf.get(season.seasonId), season)}
                  </span>
                ))}
              </div>
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}

function BalanceAmounts({ balance: { amountOwed, amountRefundable } }: { balance: Balance }) {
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

/** 왜 그 금액인지: "1기 · 벌금 3,000원 · 되돌린 벌금 1,000원". 0원인 항목은 뺀다. */
function seasonBreakdown(seq: number | undefined, season: Balance['seasons'][number]): string {
  const parts: [string, number][] = [
    ['벌금', season.charged],
    ['되돌린 벌금', season.reversed],
    ['납부', season.paid],
    ['보증금', season.deposited],
    ['환급', season.refunded],
  ];
  const shown = parts.filter(([, amount]) => amount !== 0).map(([label, amount]) => `${label} ${formatWon(amount)}`);
  return [`${String(seq ?? '?')}기`, ...(shown.length === 0 ? ['0원'] : shown)].join(' · ');
}

/** 방장의 기록 (S20 만들 것 4). 기록할 수 있는 기수가 없으면 두지 않는다. */
function RecordSection({
  study,
  seasons,
  currentSeasonId,
  members,
}: {
  study: Study;
  seasons: Season[];
  currentSeasonId: number | undefined;
  members: MemberChoice[];
}) {
  const choices = recordableSeasons(seasons);
  // 기본은 지금 기수다. 지금 기수에 기록할 수 없으면(시작 전, 벌금 없음) 가장 최근 것이다
  const initial = choices.find((season) => season.id === currentSeasonId) ?? choices.at(-1);
  if (initial === undefined) {
    return null;
  }
  return (
    <section className="stack" aria-labelledby="record-heading">
      <h2 id="record-heading">주고받은 돈 기록</h2>
      <p className="muted">실제로 돈을 주고받은 뒤에 적어요. 적은 줄은 고치거나 지울 수 없고, 잘못 적으면 그 줄에서 바로잡아요.</p>
      <RecordForm study={study} seasons={choices} initial={initial} members={members} />
    </section>
  );
}

function RecordForm({
  study,
  seasons,
  initial,
  members,
}: {
  study: Study;
  seasons: Season[];
  initial: Season;
  members: MemberChoice[];
}) {
  const [userId, setUserId] = useState('');
  const [seasonId, setSeasonId] = useState(String(initial.id));
  const [typePick, setTypePick] = useState<OwnerEntryType | null>(null);
  const [amount, setAmount] = useState('');
  const [memo, setMemo] = useState('');
  const [invalid, setInvalid] = useState<string | null>(null);
  const record = useRecordEntry(study.id);

  const season = seasons.find((candidate) => String(candidate.id) === seasonId) ?? initial;
  const types = RECORDABLE[season.penaltyType];
  // 기수를 바꿔 고른 종류가 맞지 않게 되면 그 기수의 첫 종류로 돌아간다
  const entryType = types.find((type) => type === typePick) ?? types[0];

  const picked = members.find((candidate) => String(candidate.userId) === userId);

  const onSubmit = (event: SyntheticEvent<HTMLFormElement>) => {
    event.preventDefault();
    const member = picked;
    const won = parseAmount(amount);
    const note = memo.trim();
    record.reset();
    if (member === undefined || entryType === undefined) {
      setInvalid('멤버를 골라 주세요.');
      return;
    }
    if (won === null) {
      setInvalid('금액을 1원 이상의 정수로 적어 주세요.');
      return;
    }
    if (won > MAX_AMOUNT) {
      setInvalid(`한 번에 ${formatWon(MAX_AMOUNT)}까지 적을 수 있어요.`);
      return;
    }
    setInvalid(null);
    record.mutate(
      { userId: member.userId, seasonId: season.id, entryType, amount: won, ...(note === '' ? {} : { memo: note }) },
      {
        onSuccess: () => {
          setAmount('');
          setMemo('');
        },
      },
    );
  };

  return (
    <form className="form" onSubmit={onSubmit} noValidate>
      <fieldset className="form-lock" disabled={record.isPending}>
        <div className="field">
          <label htmlFor="record-member">멤버</label>
          <select
            id="record-member"
            value={userId}
            onChange={(event) => {
              setUserId(event.target.value);
            }}
          >
            <option value="">멤버를 고르세요</option>
            <MemberOptions members={members} />
          </select>
        </div>
        <div className="field">
          <label htmlFor="record-season">기수</label>
          <select
            id="record-season"
            value={String(season.id)}
            onChange={(event) => {
              setSeasonId(event.target.value);
            }}
          >
            {seasons.map((choice) => (
              <option key={choice.id} value={String(choice.id)}>
                {`${String(choice.seq)}기 (${formatStudyDay(choice.startDay)} ~ ${formatStudyDay(choice.endDay)})`}
              </option>
            ))}
          </select>
        </div>
        {types.length > 1 ? (
          <fieldset className="field">
            <legend>종류</legend>
            <div className="choice-row">
              {types.map((type) => (
                <label key={type}>
                  <input
                    type="radio"
                    name="record-type"
                    checked={entryType === type}
                    onChange={() => {
                      setTypePick(type);
                    }}
                  />{' '}
                  {ENTRY_LABEL[type]}
                </label>
              ))}
            </div>
          </fieldset>
        ) : (
          <p className="hint">이 기수는 벌금 방식이라 낸 벌금(납부)을 적어요.</p>
        )}
        <div className="field">
          <label htmlFor="record-amount">금액 (원)</label>
          <input
            id="record-amount"
            inputMode="numeric"
            autoComplete="off"
            value={amount}
            onChange={(event) => {
              setAmount(event.target.value);
            }}
          />
        </div>
        <div className="field">
          <label htmlFor="record-memo">메모 (선택)</label>
          <input
            id="record-memo"
            maxLength={MEMO_MAX}
            value={memo}
            onChange={(event) => {
              setMemo(event.target.value);
            }}
          />
          <p className="hint">스터디 멤버 모두에게 보여요.</p>
          {picked?.deleted === true ? <DeletedMemoWarning /> : null}
        </div>
      </fieldset>
      {invalid !== null ? (
        <p className="notice-inline" role="alert">
          {invalid}
        </p>
      ) : null}
      <RecordError error={record.error} />
      {record.isSuccess && invalid === null ? (
        <p className="notice notice-good" role="status">
          {recordedText(record.data, study.timezone, members)}
        </p>
      ) : null}
      <div className="actions">
        <button type="submit" className="button button-primary" disabled={record.isPending}>
          기록하기
        </button>
      </div>
    </form>
  );
}

/** 기록 실패. 거절이면 서버의 이유를, 기록됐는지 모르면 다시 눌러도 된다는 안내를 보여 준다. */
function RecordError({ error }: { error: unknown }) {
  if (error === null) {
    return null;
  }
  return <ErrorNotice error={isRejected(error) ? error : undefined} fallback={RECORD_FALLBACK} />;
}

/** 새로 기록했는지, 앞서 보낸 요청으로 이미 기록돼 있던 줄인지(서버가 200으로 답함) 가려 말한다. */
function recordedText(
  { entry, replayed }: { entry: LedgerEntry; replayed: boolean },
  timezone: string,
  members: MemberChoice[],
): string {
  const what = `${nameOf(subjectOf(entry, members))} · ${ENTRY_LABEL[entry.entryType]} ${formatWon(entry.amount)}`;
  return replayed
    ? `${what}은 ${formatInstant(entry.createdAt, timezone)}에 이미 기록돼 있어요. 새로 주고받은 돈이면 한 번 더 기록해 주세요.`
    : `${what}을 기록했어요.`;
}

/** "1,500"이나 "1500"을 1500으로. 1 이상의 정수가 아니면 null이다. */
function parseAmount(text: string): number | null {
  const digits = text.trim().replaceAll(',', '');
  if (!/^[0-9]{1,15}$/.test(digits)) {
    return null;
  }
  const won = Number(digits);
  return won > 0 ? won : null;
}

type Named = Pick<MemberChoice, 'userId' | 'login' | 'deleted'>;

/** 화면에 보이는 이름. 계정을 삭제하면 이름이 모두 같아서 사용자 번호로 구별한다 (사람이 정함 2026-12-22 "번호 붙이기"). */
function nameOf({ userId, login, deleted }: Named): string {
  return deleted ? `${login} #${String(userId)}` : login;
}

/** 원장 줄의 당사자. 줄에는 계정을 삭제했는지가 없어 멤버 목록에서 찾는다. */
function subjectOf({ userId, login }: LedgerEntry, members: MemberChoice[]): Named {
  return { userId, login, deleted: members.some((member) => member.userId === userId && member.deleted) };
}

/** 삭제할 때 메모를 지우지만 그 뒤에 적은 메모는 남는다. 막지 않고 알린다 (사람이 정함 2026-12-22 "화면에 주의 문구"). */
function DeletedMemoWarning() {
  return <p className="hint">계정을 삭제한 사람이에요. 이름 같은 개인정보는 적지 마세요.</p>;
}

function MemberOptions({ members }: { members: MemberChoice[] }) {
  return members.map((member) => (
    <option key={member.userId} value={String(member.userId)}>
      {member.active ? nameOf(member) : `${nameOf(member)} (나간 멤버)`}
    </option>
  ));
}

/** 원장 줄 (S20 만들 것 5). 최근 것부터, 한 사람의 것만 볼 수도 있다. */
function Entries({ study, balances }: { study: Study; balances: Balance[] }) {
  const [filter, setFilter] = useState('');
  const ledger = useLedger(study.id, filter === '' ? null : Number(filter));
  return (
    <section className="stack" aria-labelledby="entries-heading">
      <div className="section-head">
        <h2 id="entries-heading">원장 기록</h2>
        <span className="ledger-filter">
          <label htmlFor="entries-member">누구의 기록</label>
          <select
            id="entries-member"
            value={filter}
            onChange={(event) => {
              setFilter(event.target.value);
            }}
          >
            <option value="">모두</option>
            <MemberOptions members={balances} />
          </select>
        </span>
      </div>
      <p className="muted">{timeZoneNote(study.timezone)}</p>
      {/* '모두'는 위의 잔액과 같은 조회라 그쪽 안내로 충분하다 */}
      {filter !== '' && ledger.isRefetchError ? (
        <StaleNotice
          text="이 목록을 새로 불러오지 못했어요. 아래는 마지막으로 받은 내용이라 지금과 다를 수 있어요."
          onRetry={() => {
            void ledger.refetch();
          }}
          retrying={ledger.isFetching}
        />
      ) : null}
      {ledger.isPending ? (
        <Loading />
      ) : ledger.isLoadingError ? (
        <ErrorNotice error={ledger.error} fallback="원장 기록을 불러오지 못했어요. 잠시 뒤 다시 열어 주세요." />
      ) : ledger.data.entries.length === 0 ? (
        <div className="empty">
          <p>아직 원장 기록이 없어요.</p>
        </div>
      ) : (
        <ul className="commit-list" aria-labelledby="entries-heading">
          {ledger.data.entries.map((entry) => (
            // 거른 답은 위의 잔액보다 나중에 받은 것일 수 있어 삭제 여부는 둘 다에서 찾는다
            <EntryRow key={entry.id} entry={entry} subject={subjectOf(entry, [...balances, ...ledger.data.balances])} study={study} />
          ))}
        </ul>
      )}
      {ledger.hasNextPage ? (
        <div className="more">
          <button
            type="button"
            className="button button-quiet"
            onClick={() => {
              void ledger.fetchNextPage();
            }}
            disabled={ledger.isFetchingNextPage}
          >
            더 보기
          </button>
          {ledger.isFetchNextPageError && !ledger.isFetchingNextPage ? (
            <span className="notice-inline" role="alert">
              더 불러오지 못했어요. 더 보기를 다시 눌러 주세요.
            </span>
          ) : null}
        </div>
      ) : null}
    </section>
  );
}

function EntryRow({ entry, subject, study }: { entry: LedgerEntry; subject: Named; study: Study }) {
  return (
    <li className="commit">
      <div className="commit-head">
        <span className="commit-title">{`${nameOf(subject)} · ${ENTRY_LABEL[entry.entryType]}`}</span>
        <span className="ledger-amount">{formatWon(entry.amount)}</span>
      </div>
      <p className="solve-meta">
        <span className="badge badge-quiet">{`${String(entry.seasonSeq)}기`}</span>
        {entry.amount < 0 ? <span className="badge">정정</span> : null}
        {entry.studyDay != null ? <span className="hint">{`${formatStudyDay(entry.studyDay)} 판정`}</span> : null}
        {entry.recordedBy != null ? <span className="hint">{`${entry.recordedBy} 기록`}</span> : null}
        <span className="hint">{formatInstant(entry.createdAt, study.timezone)}</span>
      </p>
      {entry.memo != null ? <p>{entry.memo}</p> : null}
      {study.myRole === 'OWNER' && isOwnerEntry(entry) ? <CorrectEntry entry={entry} subject={subject} studyId={study.id} /> : null}
    </li>
  );
}

type OwnerEntry = LedgerEntry & { entryType: OwnerEntryType };

/** 방장이 적은 줄인지. 벌금과 되돌림은 판정에서 나온 것이라 방장이 바로잡지 않는다 (R10). */
function isOwnerEntry(entry: LedgerEntry): entry is OwnerEntry {
  return entry.entryType !== 'CHARGE' && entry.entryType !== 'REVERSAL';
}

/**
 * 잘못 적은 줄 바로잡기: 같은 종류의 반대 금액을 한 줄 더 적는다 (R10 '반대 기록으로 바로잡음', 사람이 정함 2026-12-21 "음수는 정정으로 받음").
 * 메모에 이유를 적어야 한다. 맞는 금액은 위의 폼으로 새로 적는다.
 */
function CorrectEntry({ entry, subject, studyId }: { entry: OwnerEntry; subject: Named; studyId: number }) {
  const [open, setOpen] = useState(false);
  const [reason, setReason] = useState('');
  const [invalid, setInvalid] = useState(false);
  const record = useRecordEntry(studyId, entry.id);
  const close = () => {
    setOpen(false);
    setReason('');
    setInvalid(false);
    record.reset();
  };
  if (!open) {
    return (
      <div className="correction">
        <div className="actions">
          <button
            type="button"
            className="button button-quiet"
            onClick={() => {
              setOpen(true);
            }}
          >
            바로잡기
          </button>
        </div>
      </div>
    );
  }
  const onSubmit = (event: SyntheticEvent<HTMLFormElement>) => {
    event.preventDefault();
    const memo = reason.trim();
    setInvalid(memo === '');
    if (memo === '') {
      return;
    }
    record.mutate(
      { userId: entry.userId, seasonId: entry.seasonId, entryType: entry.entryType, amount: -entry.amount, memo },
      { onSuccess: close },
    );
  };
  const reasonId = `correct-${String(entry.id)}`;
  return (
    <form className="correction" onSubmit={onSubmit} noValidate>
      <p>{`이 줄은 그대로 두고 반대 금액 ${formatWon(-entry.amount)}을 한 줄 더 적어요. 맞는 금액은 위에서 새로 기록해 주세요.`}</p>
      <div className="field">
        <label htmlFor={reasonId}>바로잡는 이유</label>
        <input
          id={reasonId}
          maxLength={MEMO_MAX}
          value={reason}
          disabled={record.isPending}
          onChange={(event) => {
            setReason(event.target.value);
          }}
        />
        {subject.deleted ? <DeletedMemoWarning /> : null}
      </div>
      {invalid ? (
        <p className="notice-inline" role="alert">
          바로잡는 이유를 적어 주세요.
        </p>
      ) : null}
      <RecordError error={record.error} />
      <div className="actions">
        <button type="submit" className="button button-quiet" disabled={record.isPending}>
          {`${formatWon(-entry.amount)} 기록하기`}
        </button>
        <button type="button" className="button button-quiet" onClick={close} disabled={record.isPending}>
          그대로 두기
        </button>
      </div>
    </form>
  );
}
