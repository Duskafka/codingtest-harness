import { Link, useParams, useSearchParams } from 'react-router';
import { ApiError, type Schemas } from '../api/client';
import { ErrorNotice, Loading, STALE_DETAIL, StaleNotice } from '../components/Notice';
import { RequireLogin } from '../components/RequireLogin';
import { BalanceAmounts, nameOf } from '../ledger/amounts';
import {
  seasonPath,
  useConfirmNextSeason,
  useSeasonSummary,
  type ContinuationAnswer,
  type SeasonSummary,
} from '../seasons/queries';
import { statsPath } from '../stats/queries';
import { ClosingNotice, closingPhase } from '../studies/closing';
import { parseStudyId, useStudyDetail } from '../studies/queries';
import { formatDayClock, formatInstant, formatStudyDay, timeZoneNote } from '../studies/ruleText';
import { StudyNotFound } from '../studies/StudyNotFound';

type Study = Schemas['StudyDetailResponse'];
type Continuation = NonNullable<Study['continuation']>;

const TITLE = '기수 요약';

/**
 * 기수 요약 (화면 14, `/studies/{id}/season`, 지난 기수는 `?seq={번호}`. 경로는 사람이 정함 2026-12-24 S27 세션): 다음 기수 이어가기(R13)와
 * 정산이 확정된 기수의 요약(5.13). 진행 중인 기수의 중간 값은 보이지 않는다 (판단 기록).
 */
export function SeasonPage() {
  return (
    <RequireLogin title={TITLE} reason="기수 요약은 스터디 멤버만 볼 수 있어요. 먼저 로그인해요.">
      <Season />
    </RequireLogin>
  );
}

function Season() {
  const studyId = parseStudyId(useParams().studyId);
  const seq = useSearchParams()[0].get('seq');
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
  return (
    <SeasonView
      study={detail.data}
      seq={seq}
      stale={detail.isRefetchError}
      onRetry={() => {
        void detail.refetch();
      }}
      retrying={detail.isFetching}
    />
  );
}

function SeasonView({
  study,
  seq,
  stale,
  onRetry,
  retrying,
}: {
  study: Study;
  seq: string | null;
  stale: boolean;
  onRetry: () => void;
  retrying: boolean;
}) {
  // 답하는 사이 마지막 날이 끝나거나 닫기를 예약하면 질문이 사라진다. 실패한 까닭이 함께 사라지지 않게 여기에 둔다
  const confirm = useConfirmNextSeason(study.id);
  // 닫기를 예약했거나 닫힌 스터디에는 이어갈 다음 기수가 없다 (R14)
  const nextSeason =
    closingPhase(study) === 'OPEN' ? (
      <NextSeason
        study={study}
        busy={confirm.isPending}
        onAnswer={(seasonSeq, answer) => {
          confirm.mutate({ seasonSeq, answer });
        }}
      />
    ) : null;
  // 답할 것이 있을 때만 요약보다 먼저 둔다
  const asked = study.continuation != null || confirm.isError;
  const studyPath = `/studies/${String(study.id)}`;
  return (
    <section className="page season">
      <div className="page-head">
        <div className="title-block">
          <p className="kicker">{TITLE}</p>
          <h1>{study.name}</h1>
        </div>
      </div>
      <p className="study-links">
        <Link to={`${studyPath}/today`}>오늘 현황</Link>
        <Link to={studyPath}>스터디 정보</Link>
        <Link to={statsPath(study.id)}>기록</Link>
        <Link to={`${studyPath}/settlement`}>정산</Link>
      </p>
      {stale ? <StaleNotice text={STALE_DETAIL} onRetry={onRetry} retrying={retrying} /> : null}
      <ClosingNotice study={study} />
      {asked ? nextSeason : null}
      {confirm.isError ? <ErrorNotice error={confirm.error} fallback="답을 보내지 못했어요. 다시 눌러 주세요." /> : null}
      <Summary study={study} seq={seq} />
      {asked ? null : nextSeason}
    </section>
  );
}

/** 다음 기수 이어가기 (R13). 질문 기간의 멤버는 답하고, 방장과 혼자 쓰기 스터디에는 묻지 않아 그만하는 법을 안내한다. */
function NextSeason({
  study,
  busy,
  onAnswer,
}: {
  study: Study;
  busy: boolean;
  onAnswer: (seasonSeq: number, answer: ContinuationAnswer) => void;
}) {
  const { continuation } = study;
  return (
    <section className="stack" aria-labelledby="next-season-heading">
      <h2 id="next-season-heading">다음 기수 이어가기</h2>
      {continuation != null ? (
        <Question
          continuation={continuation}
          timezone={study.timezone}
          busy={busy}
          onAnswer={(answer) => {
            onAnswer(continuation.seasonSeq, answer);
          }}
        />
      ) : study.myRole === 'OWNER' ? (
        <OwnerGuide study={study} />
      ) : (
        <p>
          기수가 끝나기 7일 전부터 여기서 다음 기수를 이어갈지 답할 수 있어요. 그날 마감 전 알림 시각에 열리고, 답하지 않으면 이어가요.
        </p>
      )}
    </section>
  );
}

function Question({
  continuation: { seasonSeq, lastDay, closesAt, answer },
  timezone,
  busy,
  onAnswer,
}: {
  continuation: Continuation;
  timezone: string;
  busy: boolean;
  onAnswer: (answer: ContinuationAnswer) => void;
}) {
  const day = formatStudyDay(lastDay);
  const button = (value: ContinuationAnswer, label: string) => (
    <button
      type="button"
      aria-pressed={answer === value}
      onClick={() => {
        // 다른 기기에서 바꿨을 수 있어, 눌린 답을 다시 눌러도 보낸다
        onAnswer(value);
      }}
      disabled={busy}
    >
      {label}
    </button>
  );
  return (
    <>
      <p>{`${String(seasonSeq)}기는 ${day}에 끝나요. 다음 기수도 이어갈까요?`}</p>
      <div className="segmented season-answer" role="group" aria-labelledby="next-season-heading">
        {button('CONTINUE', '이어가기')}
        {button('STOP', '그만하기')}
      </div>
      <p role="status">{answerText(answer, day)}</p>
      <p className="hint">
        {`그만하면 ${day}이 끝나는 대로 스터디에서 나가요. 다시 들어오려면 초대 링크가 필요해요. 답은 ${day} ${formatDayClock(closesAt, lastDay, timezone)}까지 몇 번이든 바꿀 수 있어요. ${timeZoneNote(timezone)}`}
      </p>
    </>
  );
}

function answerText(answer: Continuation['answer'], lastDay: string): string {
  switch (answer) {
    case 'CONTINUE':
      return '이어가기로 했어요.';
    case 'STOP':
      return `그만하기로 했어요. ${lastDay}까지는 평소대로 풀이를 세고 판정해요. 나간 뒤에는 이 스터디의 현황과 정산을 볼 수 없고, 이의도 신청할 수 없어요.`;
    default:
      return '아직 답하지 않았어요. 답하지 않으면 이어가요.';
  }
}

/** 방장은 늘 이어간다 (R13). 혼자 쓰기 스터디에는 방장을 넘길 사람이 없어 닫기만 안내한다 (R15). */
function OwnerGuide({ study }: { study: Study }) {
  const settings = <Link to={`/studies/${String(study.id)}/settings`}>스터디 설정</Link>;
  return study.mode === 'SOLO' ? (
    <p>혼자 쓰기 스터디는 늘 다음 기수로 이어가요. 그만하려면 {settings}에서 닫기를 예약해 주세요.</p>
  ) : (
    <p>
      방장은 늘 다음 기수로 이어가요. 그만하려면 {settings}에서 다른 멤버에게 방장을 넘긴 뒤 나가거나, 스터디 닫기를 예약해 주세요.
    </p>
  );
}

/**
 * 정산이 확정된 기수의 요약. 주소에 기수가 없으면 가장 최근 것이다.
 *
 * @param seq 주소의 기수. 양의 정수가 아니면 조회하지 않고 없는 기수로 본다
 */
function Summary({ study, seq: raw }: { study: Study; seq: string | null }) {
  // 기수 번호도 스터디 번호처럼 양의 정수다
  const seq = raw === null ? null : parseStudyId(raw);
  const known = raw === null || seq !== null;
  const summary = useSeasonSummary(study.id, seq, known);
  const latest = (
    <p>
      <Link to={seasonPath(study.id)}>가장 최근 기수 보기</Link>
    </p>
  );
  // 요약이 없다고 받아 둔 것도 그새 달라졌을 수 있어, 다시 받지 못했으면 똑같이 알린다 (CodeRabbit 리뷰)
  const stale = summary.isRefetchError ? (
    <StaleNotice
      text="기수 요약을 새로 불러오지 못했어요. 아래는 마지막으로 받은 내용이라 지금과 다를 수 있어요."
      onRetry={() => {
        void summary.refetch();
      }}
      retrying={summary.isFetching}
    />
  ) : null;
  if (!known || summary.data === null) {
    return (
      <>
        {stale}
        <div className="empty">
          {raw === null ? (
            <p>아직 요약할 기수가 없어요. 기수가 끝나고 이의 기간 72시간이 지나 정산이 확정되면 여기서 볼 수 있어요.</p>
          ) : (
            <>
              <p>그 기수의 요약이 없어요. 정산이 확정된 기수만 볼 수 있어요.</p>
              {latest}
            </>
          )}
        </div>
      </>
    );
  }
  if (summary.isLoadingError) {
    return (
      <>
        <ErrorNotice error={summary.error} fallback="기수 요약을 불러오지 못했어요. 잠시 뒤 다시 열어 주세요." />
        {raw === null ? null : latest}
      </>
    );
  }
  if (summary.data === undefined) {
    return <Loading />;
  }
  return (
    <>
      {stale}
      <SummaryView study={study} summary={summary.data} />
    </>
  );
}

function SummaryView({ study, summary }: { study: Study; summary: SeasonSummary }) {
  const { seq, startedMembers, completedMembers, myLongestStreak, previousSeq, nextSeq } = summary;
  return (
    <section className="stack" aria-labelledby="summary-heading">
      <h2 id="summary-heading">{`${String(seq)}기 요약`}</h2>
      <p>{`${formatStudyDay(summary.startDay)} ~ ${formatStudyDay(summary.endDay)}`}</p>
      <dl className="streaks season-facts">
        <div>
          <dt>완주율</dt>
          <dd>
            {`${String(summary.completionPercent)}%`}
            <span className="hint">{`${String(startedMembers)}명 중 ${String(completedMembers)}명`}</span>
          </dd>
        </div>
        <div>
          <dt>총 풀이</dt>
          <dd>{`${summary.totalSolves.toLocaleString('ko-KR')}개`}</dd>
        </div>
        <div>
          <dt>스터디 가장 긴 스트릭</dt>
          <dd>{`${String(summary.longestStreak)}일`}</dd>
        </div>
        <div>
          <dt>내 가장 긴 스트릭</dt>
          <dd>{myLongestStreak == null ? '기록 없음' : `${String(myLongestStreak)}일`}</dd>
        </div>
      </dl>
      <p className="muted">
        완주율은 첫날 멤버 중 마지막 날까지 남은 사람의 비율이에요. 총 풀이는 이 스터디에서 센 풀이이고, 인정된 수동 인증도 들어가요. 스트릭은 이
        기수의 날만 세요.
      </p>
      <SeasonSettlement study={study} summary={summary} />
      {previousSeq != null || nextSeq != null ? (
        <nav className="day-nav" aria-label="다른 기수">
          {previousSeq != null ? <Link to={seasonPath(study.id, previousSeq)}>{`← ${String(previousSeq)}기`}</Link> : <span />}
          {nextSeq != null ? <Link to={seasonPath(study.id, nextSeq)}>{`${String(nextSeq)}기 →`}</Link> : null}
        </nav>
      ) : null}
    </section>
  );
}

/** 확정할 때 남긴 기수 정산 (5.11). 정산 화면의 기수 정산과 같은 금액이다. */
function SeasonSettlement({ study, summary: { seq, settlement } }: { study: Study; summary: SeasonSummary }) {
  return (
    <>
      <h3>정산</h3>
      {settlement == null ? (
        <p className="muted">이 기수에는 남긴 정산이 없어요. 벌금 방식이 있던 기수만 남겨요.</p>
      ) : (
        <>
          <p className="hint">
            {`${formatInstant(settlement.createdAt, study.timezone)}에 확정한 값이에요. 서비스는 돈을 받거나 보내지 않아요. 그 뒤의 정정과 납부는 `}
            <Link to={`/studies/${String(study.id)}/settlement`}>정산</Link>에서 봐요.
          </p>
          <ul className="member-list" aria-label={`${String(seq)}기 정산`}>
            {settlement.members.map((member) => (
              <li key={member.userId} className="member">
                <div className="member-main">
                  <div className="member-head">
                    <span className="member-login">{nameOf(member)}</span>
                    {member.active ? null : <span className="badge badge-quiet">나간 멤버</span>}
                  </div>
                  <BalanceAmounts balance={member} />
                </div>
              </li>
            ))}
          </ul>
        </>
      )}
    </>
  );
}
