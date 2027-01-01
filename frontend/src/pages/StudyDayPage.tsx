import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Link, useParams } from 'react-router';
import { api, ApiError, unwrap, type Schemas } from '../api/client';
import { appealsPath, filingDeadline, isPast } from '../appeals/appealText';
import { useCorrectionDeadline, useDayReports } from '../appeals/queries';
import { useMe } from '../auth/useMe';
import { browser } from '../browser';
import { ExternalLink } from '../components/ExternalLink';
import { ErrorNotice, Loading, StaleNotice } from '../components/Notice';
import { RequireLogin } from '../components/RequireLogin';
import { ContinuationNotice } from '../seasons/ContinuationNotice';
import { problemTitle } from '../solves/solveText';
import { statsPath } from '../stats/queries';
import { ClosingNotice } from '../studies/closing';
import { dayStatusLabel, progressText, recentSolvesCut } from '../studies/myDay';
import { GoalCells } from '../studies/GoalCells';
import { ShareButtons } from '../share/ShareButtons';
import { shareCardQueryKey, studyDayQueryKey, studyDetailQueryKey } from '../studies/queries';
import { StudyHeader } from '../studies/StudyHeader';
import { StudyNotFound } from '../studies/StudyNotFound';
import { useWeek, type WeekDay } from '../studies/week';
import { WeekCells, WeekHead, WeekLegend } from '../studies/WeekRoster';
import { addDays, formatDayClock, formatInstant, formatStudyDay, timeZoneNote } from '../studies/ruleText';
import { myStudiesQueryKey } from './MyStudiesPage';

type Study = Schemas['StudyDetailResponse'];
type Day = Schemas['StudyDayStatusResponse'];
type Member = Schemas['MemberResponse'];
type Solve = Schemas['RecentSolveResponse'];
type Kind = 'today' | 'day';

const TITLES: Record<Kind, string> = { today: '오늘 현황', day: '그날 상세' };
const DATE = /^\d{4}-\d{2}-\d{2}$/;
const won = new Intl.NumberFormat('ko-KR');

/**
 * 오늘 현황 (화면 6, `/studies/{id}/today`)과 그날 상세 (`/studies/{id}/days/{날짜}`, product.md 2.6 화면 경로).
 * 두 API의 응답 모양이 같아 한 화면이 그린다. 멤버별 완료·남음·면제, 최근 풀이, 공유 버튼(방장)을 보여 주고,
 * 멤버 줄에는 그 주 월요일부터의 결과를 출석부처럼 함께 둔다 (시안 '출석부', 사람이 고름 2026-12-31).
 * 오늘이면 내 오늘 칸에 면제권(화면 8)과 수동 인증 링크를 둔다 (사람이 정함 2026-12-12 "면제권은 오늘 현황 안").
 */
export function StudyDayPage({ kind }: { kind: Kind }) {
  return (
    <RequireLogin title={TITLES[kind]} reason="스터디 현황은 멤버만 볼 수 있어요. 먼저 로그인해요.">
      <StudyDay kind={kind} />
    </RequireLogin>
  );
}

function StudyDay({ kind }: { kind: Kind }) {
  const params = useParams();
  const studyId = Number(params.studyId);
  const date = kind === 'today' ? 'today' : (params.date ?? '');
  const valid = Number.isSafeInteger(studyId) && studyId > 0 && (kind === 'today' || DATE.test(date));
  const study = useQuery({
    queryKey: studyDetailQueryKey(studyId),
    queryFn: async () => unwrap(await api.GET('/api/studies/{studyId}', { params: { path: { studyId } } })),
    enabled: valid,
  });
  const day = useQuery({
    queryKey: studyDayQueryKey(studyId, date),
    queryFn: async () =>
      kind === 'today'
        ? unwrap(await api.GET('/api/studies/{studyId}/today', { params: { path: { studyId } } }))
        : unwrap(await api.GET('/api/studies/{studyId}/days/{date}', { params: { path: { studyId, date } } })),
    enabled: valid,
  });

  if (!valid) {
    return <StudyNotFound title={TITLES[kind]} />;
  }
  const failed = study.isLoadingError ? study.error : day.isLoadingError ? day.error : null;
  if (failed !== null) {
    if (failed instanceof ApiError && failed.status === 404) {
      return <StudyNotFound title={TITLES[kind]} />;
    }
    return (
      <section className="page">
        <h1>{TITLES[kind]}</h1>
        <ErrorNotice error={failed} fallback="현황을 불러오지 못했어요. 잠시 뒤 다시 열어 주세요." />
        {kind === 'day' ? (
          // 스터디를 만든 날 전·아직 오지 않은 날은 400이다. 화면의 링크는 그런 날로 가지 않지만 주소를 직접 열 수 있으니 돌아갈 길을 준다 (CodeRabbit 리뷰)
          <p>
            <Link to={`/studies/${String(studyId)}/today`}>오늘 현황으로</Link>
          </p>
        ) : null}
      </section>
    );
  }
  if (study.data === undefined || day.data === undefined) {
    return <Loading />;
  }
  // 받아 둔 현황이 있는데 다시 받기가 실패했다(면제권을 쓴 뒤 등). 옛 내용이 지금처럼 보이지 않게 알린다 (CodeRabbit 리뷰)
  const stale = study.isRefetchError || day.isRefetchError;
  const retry = () => {
    void study.refetch();
    void day.refetch();
  };
  return <StudyDayView kind={kind} study={study.data} day={day.data} stale={stale} onRetry={retry} />;
}

function StudyDayView({
  kind,
  study,
  day,
  stale,
  onRetry,
}: {
  kind: Kind;
  study: Study;
  day: Day;
  stale: boolean;
  onRetry: () => void;
}) {
  const meId = useMe().data?.id;
  const mine = day.members.find((member) => member.userId === meId);
  const clock = (instant: string) => formatDayClock(instant, day.studyDay, study.timezone);
  const { done, remaining, exempt } = day.summary;
  const week = useWeek(study, day);
  // 출석부는 내 줄부터 본다. 나머지는 서버가 준 순서 그대로다
  const members = mine === undefined ? day.members : [mine, ...day.members.filter((member) => member !== mine)];
  // 닫히는 날 뒤의 날인지 (S23). 지난 날 상세는 스터디가 닫혔어도 그날이 닫히는 날까지면 평소대로 보인다
  const over = study.closingDay != null && day.studyDay > study.closingDay;
  return (
    <section className="page study-day">
      <StudyHeader study={study} current={kind}>
        {day.today && !over && study.myRole === 'OWNER' && study.mode === 'GROUP' ? <ShareButtons studyId={study.id} type="today" /> : null}
      </StudyHeader>
      {stale ? (
        <StaleNotice text="현황을 새로 불러오지 못했어요. 아래는 마지막으로 받은 내용이라 지금과 다를 수 있어요." onRetry={onRetry} />
      ) : null}
      <div className="day-lead">
        <h2>{`${TITLES[kind]} · ${formatStudyDay(day.studyDay)}`}</h2>
        <p className="day-times">
          {day.today ? `마감 ${clock(day.endsAt)} · 유예 ${clock(day.graceEndsAt)}까지 ` : `마감 ${clock(day.endsAt)} `}
          <span className="muted">{timeZoneNote(study.timezone)}</span>
        </p>
      </div>
      {day.today || over ? <ClosingNotice study={study} studyDay={day.studyDay} /> : null}
      {day.today ? <ContinuationNotice study={study} /> : null}
      {over ? null : !day.inSeason ? (
        <p className="notice">기수 밖의 날이라 아무도 판정하지 않아요.</p>
      ) : day.restDay ? (
        <p className="notice">쉬는 날이에요. 이날은 아무도 실패로 판정하지 않아요.</p>
      ) : null}
      {study.mode === 'GROUP' && mine?.result === 'FAIL' ? <MyFailure study={study} day={day} mine={mine} /> : null}
      <section className="stack" aria-labelledby="members-heading">
        <div className="section-head">
          <h2 id="members-heading">멤버</h2>
          <p className="day-summary">{`완료 ${String(done)}명 · 남음 ${String(remaining)}명 · 면제 ${String(exempt)}명`}</p>
        </div>
        <WeekHead studyId={study.id} week={week} />
        <ul className="member-list roster" aria-label="멤버별 현황">
          {members.map((member) => (
            <MemberRow key={member.userId} studyId={study.id} member={member} day={day} week={week} isMe={member.userId === meId} />
          ))}
        </ul>
        <WeekLegend week={week} />
      </section>
      {day.today && !over && mine !== undefined ? <MyToday study={study} day={day} mine={mine} stale={stale} /> : null}
      <RecentSolves study={study} day={day} meId={meId} />
      <DayNav studyId={study.id} firstStudyDay={study.firstStudyDay} day={day} />
    </section>
  );
}

function MemberRow({
  studyId,
  member,
  day,
  week,
  isMe,
}: {
  studyId: number;
  member: Member;
  day: Day;
  week: readonly WeekDay[];
  isMe: boolean;
}) {
  const { label, tone, counted } = dayStatusLabel(member);
  const fine = fineText(day.penaltyType, member);
  return (
    <li className={isMe ? 'member roster-row roster-me' : 'member roster-row'}>
      <div className="member-head">
        {/* 나간 멤버의 기록은 볼 수 없다 (S26) */}
        {member.active ? (
          <Link className="member-login" to={isMe ? statsPath(studyId) : statsPath(studyId, member.userId)}>
            {member.login}
          </Link>
        ) : (
          <span className="member-login">{member.login}</span>
        )}
        {isMe ? <span className="badge">나</span> : null}
        {member.role === 'OWNER' ? <span className="badge badge-quiet">방장</span> : null}
      </div>
      <WeekCells week={week} userId={member.userId} />
      <div className="member-facts">
        <span className={`status status-${tone}`}>{label}</span>
        {counted ? <span>{progressText(member.solvedCount, day.dailyGoal)}</span> : null}
        {/* 면제권을 쓰고도 목표를 채우면 상태는 완료다. 면제권을 쓴 사실은 따로 보인다 (S10 exemptionUsed 설명, 5.7) */}
        {member.exemptionUsed && label !== '면제권 사용' ? <span className="badge badge-quiet">면제권 사용</span> : null}
        {fine !== null ? <span className="muted member-fine">{fine}</span> : null}
        {member.selfReportRatio != null ? (
          <span className="muted">{`수동 인증 ${String(Math.round(member.selfReportRatio * 100))}%`}</span>
        ) : null}
      </div>
    </li>
  );
}

/** 그 기수의 실패 횟수와 금액 (api.md 4.4 '현황의 정산 표시'). 벌금 방식이 없거나 기수 밖이면 서버가 null을 준다. */
function fineText(penaltyType: Day['penaltyType'], member: Member): string | null {
  if (member.failCount == null || member.fineTotal == null) {
    return null;
  }
  const amount = `${won.format(member.fineTotal)}원`;
  const count = `실패 ${String(member.failCount)}번`;
  return penaltyType === 'DEPOSIT_REFUND' ? `${count} · 보증금에서 ${amount}` : `${count} · ${amount}`;
}

/** 내 오늘 칸: 내 상태, 면제권(화면 8), 수동 인증 링크. 오늘일 때만 보인다. */
function MyToday({ study, day, mine, stale }: { study: Study; day: Day; mine: Member; stale: boolean }) {
  const { label, tone, counted } = dayStatusLabel(mine);
  // 쉬는 날·판정하지 않는 날(가입한 날, 기수 밖)·판정한 날은 면제권을 쓸 일이 없다 (서버도 400·409)
  const exemptionOpen =
    day.inSeason && !day.restDay && mine.status !== 'NOT_JUDGED' && mine.result == null && mine.exemptionsRemaining != null;
  return (
    <section className="my-today" aria-labelledby="my-today-heading">
      <h2 id="my-today-heading">내 오늘</h2>
      <p className="my-today-status">
        {counted ? <GoalCells solved={mine.solvedCount} goal={day.dailyGoal} large /> : null}
        <span className={`status status-${tone}`}>{label}</span>
        {counted ? <span>{progressText(mine.solvedCount, day.dailyGoal)}</span> : null}
      </p>
      <div className="actions">
        <Link
          className={mine.result == null && mine.status === 'REMAINING' ? 'button button-primary' : 'button button-quiet'}
          to={`/solves?study=${String(study.id)}`}
        >
          수동 인증하기
        </Link>
      </div>
      {exemptionOpen ? (
        <Exemption
          studyId={study.id}
          studyDay={day.studyDay}
          mine={mine}
          perSeason={study.rule.exemptionsPerSeason}
          deadline={formatDayClock(day.endsAt, day.studyDay, study.timezone)}
          stale={stale}
        />
      ) : null}
    </section>
  );
}

/**
 * 면제권 (화면 8, R8·OD-09): 남은 개수, 사용·취소, 마감 시각. 오늘만, 마감 전까지 쓰고 취소할 수 있다.
 * 마감 전에는 취소로 되돌릴 수 있어 쓰기 전에 다시 묻지 않는다. 결과는 현황을 다시 불러와 보여 준다.
 */
function Exemption({
  studyId,
  studyDay,
  mine,
  perSeason,
  deadline,
  stale,
}: {
  studyId: number;
  studyDay: string;
  mine: Member;
  perSeason: number;
  deadline: string;
  /** 현황을 다시 받지 못해 mine이 옛 상태일 수 있다. 그동안 쓰기·취소를 두지 않는다 */
  stale: boolean;
}) {
  const queryClient = useQueryClient();
  // 거절(409: 그새 목표를 채움 등)돼도 지금 상태를 다시 받아 화면을 맞춘다
  const refresh = async () => {
    await Promise.all([
      // 출석부가 받아 둔 지난 날은 면제권과 상관없어 다시 받지 않는다. 오늘은 날짜 주소로도 열 수 있어 둘 다 다시 받는다
      queryClient.invalidateQueries({ queryKey: studyDayQueryKey(studyId, 'today') }),
      queryClient.invalidateQueries({ queryKey: studyDayQueryKey(studyId, studyDay) }),
      queryClient.invalidateQueries({ queryKey: myStudiesQueryKey }),
      // 방장이면 카카오톡 공유가 미리 받아 둔 카드의 면제 수도 바뀐다
      queryClient.invalidateQueries({ queryKey: shareCardQueryKey(studyId, 'today') }),
    ]);
  };
  const use = useMutation({
    mutationFn: async () =>
      unwrap(await api.POST('/api/studies/{studyId}/exemptions', { params: { path: { studyId } }, body: { studyDay } })),
    onSettled: refresh,
  });
  const cancel = useMutation({
    mutationFn: async () =>
      unwrap(await api.DELETE('/api/studies/{studyId}/exemptions/{studyDay}', { params: { path: { studyId, studyDay } } })),
    onSettled: refresh,
  });
  const remaining = mine.exemptionsRemaining ?? 0;
  const canUse = !mine.exemptionUsed && mine.status === 'REMAINING' && remaining > 0;
  const busy = use.isPending || cancel.isPending;
  if (perSeason === 0 && !mine.exemptionUsed) {
    // 이번 기수 규칙의 기수당 면제권이 0개(R1 범위 0~10)면 쓴 적이 없으니 '다 썼다'고 하지 않는다.
    // 기수당 면제권은 다음 기수부터 바뀔 수 있어(R2) 스터디가 아니라 이번 기수를 두고 말한다
    return (
      <div className="exemption">
        <p className="muted">이번 기수에는 면제권이 없어요.</p>
      </div>
    );
  }
  return (
    <div className="exemption">
      <p className="exemption-count">{`남은 면제권 ${String(remaining)}/${String(perSeason)}개`}</p>
      {mine.exemptionUsed ? (
        <>
          <p>오늘 면제권을 썼어요.</p>
          <p className="hint">목표를 채우면 판정 때 성공이 되고 면제권은 돌려받아요.</p>
        </>
      ) : remaining === 0 ? (
        <p className="muted">이번 기수 면제권을 다 썼어요.</p>
      ) : null}
      {!stale && (mine.exemptionUsed || canUse) ? (
        <div className="actions">
          {mine.exemptionUsed ? (
            <button
              type="button"
              className="button button-quiet"
              onClick={() => {
                use.reset();
                cancel.mutate();
              }}
              disabled={busy}
            >
              면제권 취소
            </button>
          ) : (
            <button
              type="button"
              className="button button-quiet"
              onClick={() => {
                cancel.reset();
                use.mutate();
              }}
              disabled={busy}
            >
              면제권 쓰기
            </button>
          )}
          <p className="hint">{`마감(${deadline}) 전까지 쓰고 취소할 수 있어요.`}</p>
        </div>
      ) : null}
      {use.isError ? <ErrorNotice error={use.error} fallback="면제권을 쓰지 못했어요. 다시 눌러 주세요." /> : null}
      {cancel.isError ? <ErrorNotice error={cancel.error} fallback="면제권을 취소하지 못했어요. 다시 눌러 주세요." /> : null}
    </div>
  );
}

/** 내가 실패한 날: 판정이 틀렸을 때 이의를 신청할 길과 기한 (R11, S22 만들 것 10). 기한이 지나면 보이지 않는다. */
function MyFailure({ study, day, mine }: { study: Study; day: Day; mine: Member }) {
  const { deadline, unknown } = useCorrectionDeadline(study.id, day, mine.userId);
  if (unknown) {
    return (
      <p className="notice">
        내 판정은 실패예요. 이의 신청 기한을 확인하지 못했어요. 판정이 틀렸다면{' '}
        <Link to={appealsPath(study.id, { day: day.studyDay })}>이의함에서 신청</Link>해 보세요.
      </p>
    );
  }
  if (deadline === null || isPast(deadline, browser.now())) {
    return null;
  }
  return (
    <p className="notice">
      {`내 판정은 실패예요. 판정이 틀렸다면 ${formatInstant(deadline, study.timezone)}까지 `}
      <Link to={appealsPath(study.id, { day: day.studyDay })}>이의를 신청</Link>할 수 있어요.
    </p>
  );
}

/**
 * 다른 멤버의 수동 인증에 반대하는 링크 (R7). 판정 전에도, 판정하고 3일까지도 낼 수 있다.
 * 혼자 쓰기 스터디와 내 수동 인증에는 두지 않는다 (R15, 4.5 권한 표).
 */
function ObjectLink({ study, day, solve, meId }: { study: Study; day: Day; solve: Solve; meId: number | undefined }) {
  const deadline = filingDeadline(day.members.find((member) => member.userId === solve.userId)?.judgedAt);
  if (
    solve.selfReport == null ||
    study.mode !== 'GROUP' ||
    solve.userId === meId ||
    (deadline !== null && isPast(deadline, browser.now()))
  ) {
    return null;
  }
  return <Link to={appealsPath(study.id, { day: day.studyDay, reportId: solve.selfReport.id })}>반대하기</Link>;
}

/** 풀이 한 줄. 수동 인증은 증거 링크를 모든 멤버가 본다 (사람이 정함 2026-12-22). */
function SolveRow({ study, day, solve, meId }: { study: Study; day: Day; solve: Solve; meId: number | undefined }) {
  return (
    <li className="solve-feed-item">
      <span className="solve-feed-title">{problemTitle(solve.platform, solve.problemNo, solve.title)}</span>
      {solve.source === 'SELF_REPORT' ? <span className="badge badge-quiet">수동 인증</span> : null}
      <span>{solve.login}</span>
      <span className="hint">{formatInstant(solve.receivedAt, study.timezone)}</span>
      {solve.selfReport?.evidenceUrl != null ? <ExternalLink href={solve.selfReport.evidenceUrl}>증거 링크</ExternalLink> : null}
      <ObjectLink study={study} day={day} solve={solve} meId={meId} />
    </li>
  );
}

/** 그날 센 풀이 중 최근 것 (서버가 50개까지, 수신 시각이 늦은 것부터). 다 나오지 않았으면 수동 인증을 모두 볼 길을 준다. */
function RecentSolves({ study, day, meId }: { study: Study; day: Day; meId: number | undefined }) {
  return (
    <section className="stack" aria-labelledby="recent-heading">
      <h2 id="recent-heading">최근 풀이</h2>
      {day.recentSolves.length === 0 ? (
        <p className="muted">아직 센 풀이가 없어요.</p>
      ) : (
        <ul className="solve-feed" aria-label="최근 풀이">
          {day.recentSolves.map((solve) => (
            <SolveRow
              key={`${String(solve.userId)}-${solve.platform}-${solve.problemNo}`}
              study={study}
              day={day}
              solve={solve}
              meId={meId}
            />
          ))}
        </ul>
      )}
      {study.mode === 'GROUP' && recentSolvesCut(day) ? <AllReports key={day.studyDay} study={study} day={day} meId={meId} /> : null}
    </section>
  );
}

/**
 * 최근 풀이에서 빠진 수동 인증에도 반대할 수 있게 (R7) 그날의 수동 인증을 모두 보여 준다. 누르면 불러온다 (사람이 정함 2026-12-22 "S23 전에
 * 작은 PR"). 혼자 쓰는 스터디는 반대가 없어 두지 않는다 (R15).
 */
function AllReports({ study, day, meId }: { study: Study; day: Day; meId: number | undefined }) {
  const [open, setOpen] = useState(false);
  return (
    <>
      <p className="hint">최근 풀이는 일부만 보여요. 수동 인증은 모두 볼 수 있어요.</p>
      <div className="actions">
        <button
          type="button"
          className="button button-quiet"
          aria-expanded={open}
          onClick={() => {
            setOpen(!open);
          }}
        >
          {open ? '수동 인증 접기' : '수동 인증 모두 보기'}
        </button>
      </div>
      {open ? <ReportList study={study} day={day} meId={meId} /> : null}
    </>
  );
}

function ReportList({ study, day, meId }: { study: Study; day: Day; meId: number | undefined }) {
  const reports = useDayReports(study.id, day.studyDay);
  return (
    <>
      {reports.isLoadingError || reports.isRefetchError ? (
        <StaleNotice
          text={
            reports.isLoadingError
              ? '그날의 수동 인증을 불러오지 못했어요.'
              : '수동 인증을 새로 불러오지 못했어요. 아래는 마지막으로 받은 내용이라 지금과 다를 수 있어요.'
          }
          onRetry={() => {
            void reports.refetch();
          }}
          retrying={reports.isFetching}
        />
      ) : null}
      {reports.isPending ? (
        <Loading />
      ) : reports.isLoadingError ? null : reports.data.length === 0 ? (
        <p className="muted">이날 센 수동 인증이 없어요.</p>
      ) : (
        <ul className="solve-feed" aria-label="그날의 수동 인증">
          {reports.data.map((solve) => (
            <SolveRow key={solve.selfReport?.id} study={study} day={day} solve={solve} meId={meId} />
          ))}
        </ul>
      )}
      {reports.hasNextPage ? (
        <div className="more">
          <button
            type="button"
            className="button button-quiet"
            onClick={() => {
              void reports.fetchNextPage();
            }}
            disabled={reports.isFetchingNextPage}
          >
            수동 인증 더 보기
          </button>
          {reports.isFetchNextPageError && !reports.isFetchingNextPage ? (
            <span className="notice-inline" role="alert">
              더 불러오지 못했어요. 수동 인증 더 보기를 다시 눌러 주세요.
            </span>
          ) : null}
        </div>
      ) : null}
    </>
  );
}

/**
 * 앞뒤 날로 가는 링크. 서버는 아직 오지 않은 날에 400을 주니 오늘에서는 다음 날 링크를 두지 않는다.
 * 오늘이 아닌 날은 지난 날이라 다음 날은 늘 오늘이거나 그 전이다.
 * 스터디를 만든 날 전도 400이라 만든 날(`firstStudyDay`)과 그 전에는 전날 링크를 두지 않는다 (api.md 4.4 스터디 상세).
 * 날짜는 yyyy-MM-dd라 글자 비교가 날짜 비교와 같다.
 */
function DayNav({ studyId, firstStudyDay, day }: { studyId: number; firstStudyDay: string; day: Day }) {
  const base = `/studies/${String(studyId)}`;
  const previous = addDays(day.studyDay, -1);
  const next = addDays(day.studyDay, 1);
  return (
    <nav className="day-nav" aria-label="다른 날">
      {day.studyDay > firstStudyDay ? <Link to={`${base}/days/${previous}`}>{`← ${formatStudyDay(previous)}`}</Link> : null}
      {day.today ? null : (
        <>
          <Link to={`${base}/today`}>오늘 현황으로</Link>
          <Link to={`${base}/days/${next}`}>{`${formatStudyDay(next)} →`}</Link>
        </>
      )}
    </nav>
  );
}
