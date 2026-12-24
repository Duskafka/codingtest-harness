import { matchQuery, useInfiniteQuery, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState, type SyntheticEvent } from 'react';
import { Link, useSearchParams } from 'react-router';
import { ApiError, api, unwrap, type Schemas } from '../api/client';
import { appealsPath } from '../appeals/appealText';
import { useMe } from '../auth/useMe';
import { browser } from '../browser';
import { ErrorNotice, Loading, StaleNotice } from '../components/Notice';
import { RequireLogin } from '../components/RequireLogin';
import { HTTP_LINK, LINK_ERROR, LINK_MAX } from '../httpLink';
import {
  isProblemNo,
  PLATFORMS,
  PROBLEM_NO_ERROR,
  PROBLEM_NO_MAX,
  problemTitle,
  SolveErrorNotice,
  SolveStatus,
  solveTitle,
  SOURCE_LABELS,
  type Platform,
} from '../solves/solveText';
import { closingPhase } from '../studies/closing';
import { studyQueryKey } from '../studies/queries';
import { addDays, formatDayClock, formatInstant, formatStudyDay, timeZoneNote } from '../studies/ruleText';
import { myStudiesQueryKey } from './MyStudiesPage';

type Solve = Schemas['MySolveResponse'];
type SolveSelfReport = NonNullable<Solve['selfReport']>;
type MyStudy = Schemas['MyStudyResponse'];
type GraceStudy = Schemas['GraceStudyResponse'];
type SelfReport = Schemas['SelfReportResponse'];
type Filter = 'ALL' | 'PENDING_IDENTIFICATION';

/** 내 풀이 한 페이지의 크기 (서버 기본 20, 최대 50). */
export const SOLVE_PAGE_SIZE = 20;
/** 수동 인증에서 고를 스터디 목록을 받는 한 쪽의 크기. 목록 API 한 쪽의 최대(50)다. */
const STUDY_CHOICES_PAGE = 50;
/** 수동 인증에서 고를 스터디 목록의 조회 키. 내 스터디 목록(화면 2)과 함께 다시 불러온다. */
const studyChoicesQueryKey = [...myStudiesQueryKey, 'choices'] as const;
/** 이어가기에서 그만해 막 나간 스터디의 조회 키. 내 스터디 목록과 함께 다시 불러온다. */
const graceStudiesQueryKey = [...myStudiesQueryKey, 'grace'] as const;

/**
 * 목록 API의 모든 쪽을 받는다. 스터디 수에 상한이 없어 첫 쪽(50개)의 totalPages만큼 나머지 쪽도 받는다 (CodeRabbit 리뷰: 51번째 스터디와 그
 * ?study=). 50개 이하면 요청은 한 번이다.
 */
async function loadAllPages<T>(fetchPage: (page: number) => Promise<{ content: T[]; page: { totalPages: number } }>): Promise<T[]> {
  const first = await fetchPage(0);
  const rest = await Promise.all(Array.from({ length: Math.max(0, first.page.totalPages - 1) }, (_, index) => fetchPage(index + 1)));
  return [first, ...rest].flatMap((page) => page.content);
}

/** 수동 인증에서 고를 스터디: 가입한 스터디. */
function loadStudyChoices(): Promise<MyStudy[]> {
  return loadAllPages(async (page) => unwrap(await api.GET('/api/studies', { params: { query: { page, size: STUDY_CHOICES_PAGE } } })));
}

/** 수동 인증에서 고를 스터디: 이어가기에서 그만해 나갔지만 마지막 날의 유예가 남은 스터디 (S27, R14). */
function loadGraceStudies(): Promise<GraceStudy[]> {
  return loadAllPages(async (page) =>
    unwrap(await api.GET('/api/me/grace-studies', { params: { query: { page, size: STUDY_CHOICES_PAGE } } })),
  );
}

const DAY_CHANGED_NOTICE = '날짜가 바뀌었어요. 날짜를 확인하고 다시 내 주세요.';

/** 화면에 보인 오늘이 끝나 스터디 목록의 오늘이 바뀌었다. 옛 날짜로 내지 않으려고 보내기 전에 멈춘다. */
class StudyDayChanged extends Error {
  constructor() {
    super(DAY_CHANGED_NOTICE);
    this.name = 'StudyDayChanged';
  }
}
const OVER_NOTICE = '닫힌 스터디라 수동 인증을 낼 수 없어요.';
/** 그만해 나간 스터디의 마지막 날로 낼 수 없는 까닭. 서버 안내(409 PREVIOUS_DAY_NOT_OPEN)는 오늘로 내라고 하는데, 나간 스터디에는 오늘이 없다. */
const LAST_DAY_NOT_OPEN = '마지막 날은 이미 목표를 채웠거나, 면제권을 썼거나, 쉬는 날이거나, 판정하지 않는 날이라 더 낼 수 없어요.';
/** 메모 길이 (api.md 4.4 '수동 인증'). */
const MEMO_MAX = 500;

/** 내 풀이 조회의 앞부분. 화면 5의 최근 커밋(['me', 'solves', 'recent'])도 함께 다시 불러온다. */
const solvesQueryKey = ['me', 'solves'] as const;

/**
 * 내 풀이 (화면 7, `/solves`, 사람이 정함 2026-12-12): 목록, 확인 대기 지정, 수동 인증.
 * 오늘 현황의 수동 인증 링크는 `?study={id}`로 그 스터디를 미리 고른다.
 */
export function MySolvesPage() {
  return (
    <RequireLogin title="내 풀이" reason="내 풀이는 로그인해야 볼 수 있어요.">
      <MySolves />
    </RequireLogin>
  );
}

function MySolves() {
  const [searchParams] = useSearchParams();
  const study = Number(searchParams.get('study'));
  const withdrawals = useWithdrawals();
  return (
    <section className="page solves">
      <h1>내 풀이</h1>
      <SelfReportSection preselected={Number.isSafeInteger(study) && study > 0 ? study : null} withdrawals={withdrawals} />
      <SolveHistory withdrawals={withdrawals} />
    </section>
  );
}

/** 이 화면에서 철회에 성공한 수동 인증. */
interface Withdrawals {
  has: (reportId: number) => boolean;
  add: (reportId: number) => void;
}

/**
 * 이 화면에서 철회에 성공한 수동 인증 id를 낸 직후 안내와 아래 목록이 함께 본다 (PR #82 CodeRabbit 리뷰).
 * 같은 인증을 두 곳에서 철회할 수 있어, 한쪽에서 철회하면 다른 쪽도 철회한 것으로 보여 DELETE를 다시 보내지 않게 한다.
 * 204를 받았으면 내 풀이를 다시 받지 못해도 철회한 것으로 둔다. 다른 탭·기기에서 철회한 것은 다시 받은 목록으로만 안다.
 */
function useWithdrawals(): Withdrawals {
  const [ids, setIds] = useState<ReadonlySet<number>>(() => new Set());
  return {
    has: (reportId) => ids.has(reportId),
    add: (reportId) => {
      setIds((current) => (current.has(reportId) ? current : new Set(current).add(reportId)));
    },
  };
}

/** 철회에 성공한 줄은 다시 받기 전에도 서버의 철회 결과처럼 보인다: 풀이는 인증에 쓰지 않음, 수동 인증은 철회함 (SelfReportService#withdraw). */
function asWithdrawn(solve: Solve): Solve {
  return solve.selfReport == null
    ? solve
    : { ...solve, status: 'IGNORED', selfReport: { ...solve.selfReport, status: 'WITHDRAWN' } };
}

/**
 * 풀이·수동 인증이 바뀌면 내 풀이와 스터디 현황(내 스터디 목록 포함)을 다시 불러온다. 나간 스터디 목록은 평소에 비어 있으니 다시 불러오되 기다리지
 * 않는다 (CodeRabbit 리뷰: 이 목록이 늦으면 낸 뒤에도 '수동 인증 내기'가 잠겨 있음).
 */
function useRefreshAfterSolve() {
  const queryClient = useQueryClient();
  const graceStudies = { queryKey: graceStudiesQueryKey };
  return async () => {
    void queryClient.invalidateQueries(graceStudies);
    await Promise.all([
      queryClient.invalidateQueries({ queryKey: solvesQueryKey }),
      queryClient.invalidateQueries({ queryKey: ['studies'], predicate: (query) => !matchQuery(graceStudies, query) }),
    ]);
  };
}

function SelfReportSection({ preselected, withdrawals }: { preselected: number | null; withdrawals: Withdrawals }) {
  const studies = useQuery({ queryKey: studyChoicesQueryKey, queryFn: loadStudyChoices });
  // 그만해 막 나간 스터디는 평소에 비어 있다. 받지 못해도 가입한 스터디에는 낼 수 있게, 다시 시도하지 않고 없는 것으로 둔다
  const grace = useQuery({ queryKey: graceStudiesQueryKey, queryFn: loadGraceStudies, retry: false });
  return (
    <section className="stack self-report" aria-labelledby="self-report-heading">
      <h2 id="self-report-heading">수동 인증</h2>
      <p className="muted">
        GitHub로 올리지 않은 풀이를 직접 알려요. 판정 전까지 낸 직후 안내나 아래 풀이 기록에서 철회할 수 있어요.
      </p>
      {studies.isPending ? (
        <Loading />
      ) : studies.isLoadingError ? (
        <ErrorNotice error={studies.error} fallback="스터디 목록을 불러오지 못했어요. 잠시 뒤 다시 열어 주세요." />
      ) : (
        <>
          {/* 다시 받지 못해도 받아 둔 목록으로 폼을 그대로 둔다. 폼을 안내로 바꾸면 쓰던 내용과 낸 직후 안내(철회)가 사라진다 */}
          {studies.isRefetchError ? (
            <StaleNotice
              text="스터디 목록을 새로 불러오지 못했어요. 아래는 마지막으로 받은 내용이라 지금과 다를 수 있어요."
              onRetry={() => {
                void studies.refetch();
              }}
              retrying={studies.isFetching}
            />
          ) : null}
          <SelfReportForm
            joined={studies.data}
            left={grace.isPending ? null : (grace.data ?? [])}
            preselected={preselected}
            withdrawals={withdrawals}
          />
        </>
      )}
    </section>
  );
}

interface Submitted {
  report: SelfReport;
  studyName: string;
}

/** 낼 수동 인증 하나. 내는 사이 스터디가 목록에서 빠질 수 있어 이름과 종류를 함께 둔다. */
interface Submission {
  id: number;
  name: string;
  body: Schemas['SelfReportRequest'];
  /** 화면에 보인 오늘. 그만해 나간 스터디에는 오늘이 없어 null이다 */
  shown: MyStudy['today'] | null;
}

/**
 * 수동 인증 폼과 그 결과. 고를 스터디가 없어지면 폼 대신 안내를 두고, 방금 낸 결과는 그대로 보여 준다 (CodeRabbit 리뷰: 하나뿐이던 스터디가 거절돼 목록에서
 * 빠지며 까닭도 사라짐).
 *
 * @param joined 가입한 스터디. 닫힌 스터디는 고르지 못하게 뺀다. 닫히는 날의 유예 안에는 그날로 낼 수 있어 다음 날까지는 남긴다 (S23, R7)
 * @param left 이어가기에서 그만해 나갔지만 마지막 날의 유예가 남은 스터디. 가입한 스터디가 없어도 낼 수 있다 (S27, R14). 아직 받는 중이면 null이고,
 * 그동안에도 가입한 스터디에는 낼 수 있다
 */
function SelfReportForm({
  joined,
  left,
  preselected,
  withdrawals,
}: {
  joined: MyStudy[];
  left: GraceStudy[] | null;
  preselected: number | null;
  withdrawals: Withdrawals;
}) {
  const studies = joined.filter((study) => study.closingDay == null || study.today.studyDay <= addDays(study.closingDay, 1));
  // 두 목록을 받는 사이 다시 가입했으면 둘 다에 있을 수 있다. 그러면 가입한 스터디로 본다
  const leftStudies = (left ?? []).filter(({ id }) => !joined.some((study) => study.id === id));
  const choices = [
    ...studies.map(({ id, name }) => ({ id, label: name })),
    ...leftStudies.map(({ id, name, studyDay: lastDay }) => ({ id, label: `${name} (${formatStudyDay(lastDay)}까지)` })),
  ];
  const canPick = (id: string) => choices.some((choice) => String(choice.id) === id);
  const onlyStudyId = choices.length === 1 && choices[0] ? String(choices[0].id) : '';
  const linkedId = preselected === null ? '' : String(preselected);
  // 주소의 스터디가 아직 목록에 없으면 나간 스터디일 수 있다. 다 받을 때까지 다른 스터디를 대신 골라 두지 않는다
  const suggested = canPick(linkedId) ? linkedId : left === null && linkedId !== '' ? '' : onlyStudyId;
  // 직접 고르거나 목록을 다 받기 전에는 null이다. 다 받으면 그때 골라 둔 것으로 정하고, 그 뒤로는 목록이 바뀌어도 그대로 둔다
  const [picked, setPicked] = useState<string | null>(null);
  if (picked === null && left !== null) {
    setPicked(suggested);
  }
  // 고른 스터디가 목록에 없으면(닫혀서 빠짐 등) 하나뿐인 스터디로 두고, 여럿이면 다시 고르게 한다
  const studyId = picked === null ? suggested : canPick(picked) ? picked : onlyStudyId;
  // 고른 어제(유예 중인 전날)의 날짜. 목록을 다시 받아 오늘이 바뀌면 새 어제와 달라져 저절로 오늘로 돌아간다
  const [yesterdayPick, setYesterdayPick] = useState<string | null>(null);
  const [platform, setPlatform] = useState<Platform>('BOJ');
  const [problemNo, setProblemNo] = useState('');
  const [evidenceUrl, setEvidenceUrl] = useState('');
  const [memo, setMemo] = useState('');
  const [invalid, setInvalid] = useState<string | null>(null);
  const [submitted, setSubmitted] = useState<Submitted | null>(null);
  const refresh = useRefreshAfterSolve();
  const queryClient = useQueryClient();

  const selected = studies.find((study) => String(study.id) === studyId);
  const today = selected?.today.studyDay;
  const memberYesterday = useYesterdayOpen(selected);
  // 이어가기에서 그만해 나간 스터디. 현황을 볼 수 없어(404) 그날의 내 상태는 확인하지 못하고, 낼 수 있는지는 서버가 가린다 (S27)
  const leftStudy = leftStudies.find((study) => String(study.id) === studyId);
  const yesterday = leftStudy === undefined ? memberYesterday : { open: true as const, studyDay: leftStudy.studyDay };
  // 닫힌 스터디에는 오늘로 낼 수 없다. 닫히는 날이었던 어제의 유예가 남았으면 어제로만 낸다 (S23). 그만해 나간 스터디도 같다 (S27)
  const over = leftStudy !== undefined || (selected !== undefined && closingPhase(selected, today) === 'CLOSED');
  const studyDay =
    yesterday.open && (over || yesterdayPick === yesterday.studyDay) ? yesterday.studyDay : over ? undefined : today;

  const withdraw = useMutation({
    // 204라 본문이 없다. 성공인지만 본다. 아래 목록의 같은 줄도 다시 받기를 기다리지 않고 철회함이 된다
    mutationFn: async (report: SelfReport) => {
      unwrap(
        await api.DELETE('/api/studies/{studyId}/self-reports/{reportId}', {
          params: { path: { studyId: report.studyId, reportId: report.id } },
        }),
      );
    },
    onSuccess: async (_data, report) => {
      withdrawals.add(report.id);
      await refresh();
    },
  });
  const submit = useMutation({
    mutationFn: async ({ id, body, shown }: Submission) => {
      // 화면에 보인 오늘이 끝났으면(기기 시계 기준) 목록을 다시 받는다. 오늘이 바뀌었으면 옛 날짜로 보내지 않고 새 오늘을 보여 준다.
      // 끝난 날은 '오늘'이라는 이름표와 달리 유예 중인 전날(R7)이라, 낸 사람이 어느 날을 뜻했는지 다시 고르게 한다.
      // 기기 시계가 앞서 오늘이 그대로이거나, 목록에 고른 스터디가 없으면(다른 곳에서 나감 등) 그대로 내서 서버가 가린다 (CodeRabbit 리뷰)
      if (shown !== null && browser.now() >= Date.parse(shown.endsAt)) {
        const fresh = await queryClient.query({
          queryKey: studyChoicesQueryKey,
          queryFn: loadStudyChoices,
          staleTime: 0,
        });
        const current = fresh.find((study) => study.id === id);
        if (current !== undefined && current.today.studyDay !== shown.studyDay) {
          throw new StudyDayChanged();
        }
      }
      return unwrap(await api.POST('/api/studies/{studyId}/self-reports', { params: { path: { studyId: id } }, body }));
    },
    onMutate: () => {
      setSubmitted(null);
      withdraw.reset();
    },
    onSuccess: async (report, { name }) => {
      setSubmitted({ report, studyName: name });
      setProblemNo('');
      setEvidenceUrl('');
      setMemo('');
      setYesterdayPick(null);
      await refresh();
    },
    onError: (error, { id, shown }) => {
      // 전날은 이제 R4가 보내지 않는다(그새 목표를 채움 등). 서버 안내대로 오늘로 돌리고, 어제 선택지를 다시 확인한다 (R7).
      // 안내가 늦지 않게 기다리지 않고, 풀이 목록은 바뀌지 않았으니 어제 확인만 다시 한다
      if (error instanceof ApiError && error.code === 'PREVIOUS_DAY_NOT_OPEN') {
        setYesterdayPick(null);
        void queryClient.invalidateQueries({ queryKey: [...studyQueryKey(id), YESTERDAY_CHECK] });
      }
      // 고른 날로 낼 수 없다는 400(기기 시계가 늦어 하루가 바뀐 줄 모름 등): 목록을 다시 받아 오늘이 바뀌었으면 새 오늘을 보여 준다.
      // 하루는 그대로이고 전날의 유예만 끝난 경우는 어제 선택지가 남는다(기기 시계로 가림, 판단 기록)
      if (error instanceof ApiError && error.status === 400) {
        void queryClient.invalidateQueries({ queryKey: studyChoicesQueryKey });
      }
      // 그만해 나간 스터디의 유예가 끝났다. 더 고르지 못하게 목록을 다시 받는다 (S27)
      if (shown === null && error instanceof ApiError && error.status === 404) {
        void queryClient.invalidateQueries({ queryKey: graceStudiesQueryKey });
      }
    },
  });

  const onSubmit = (event: SyntheticEvent<HTMLFormElement>) => {
    event.preventDefault();
    const link = evidenceUrl.trim();
    const note = memo.trim();
    const target = selected ?? leftStudy;
    if (target === undefined || studyDay === undefined) {
      setInvalid(over ? OVER_NOTICE : '스터디를 골라 주세요.');
      return;
    }
    if (!isProblemNo(problemNo.trim())) {
      setInvalid(PROBLEM_NO_ERROR);
      return;
    }
    if (link !== '' && !HTTP_LINK.test(link)) {
      setInvalid(LINK_ERROR);
      return;
    }
    setInvalid(null);
    submit.mutate({
      id: target.id,
      name: target.name,
      shown: selected?.today ?? null,
      body: {
        studyDay,
        platform,
        problemNo: problemNo.trim(),
        ...(link === '' ? {} : { evidenceUrl: link }),
        ...(note === '' ? {} : { memo: note }),
      },
    });
  };

  const failure = !submit.isError ? null : submit.error instanceof StudyDayChanged ? (
    <p className="notice notice-error" role="alert">
      {DAY_CHANGED_NOTICE}
    </p>
  ) : submit.variables.shown === null && leftErrorText(submit.error, submit.variables.name) !== null ? (
    <p className="notice notice-error" role="alert">
      {leftErrorText(submit.error, submit.variables.name)}
    </p>
  ) : (
    <SolveErrorNotice
      error={submit.error}
      fallback="수동 인증을 내지 못했어요. 다시 눌러 주세요."
      appeal={
        studies.find((study) => study.id === submit.variables.id)?.mode === 'GROUP'
          ? { to: appealsPath(submit.variables.id, { day: submit.variables.body.studyDay }), label: '이의함에서 신청하기' }
          : null
      }
    />
  );

  const result =
    submitted === null ? null : (
      <div className="notice notice-good stack" role="status">
        {withdrawals.has(submitted.report.id) ? (
          <p>수동 인증을 철회했어요.</p>
        ) : (
          <>
            <p>
              {`수동 인증을 냈어요: ${formatStudyDay(submitted.report.studyDay)} · ${submitted.studyName} · ${problemTitle(submitted.report.platform, submitted.report.problemNo, null)}`}
            </p>
            <div className="actions">
              <button
                type="button"
                className="button button-quiet"
                onClick={() => {
                  withdraw.mutate(submitted.report);
                }}
                disabled={withdraw.isPending}
              >
                철회
              </button>
            </div>
          </>
        )}
        {/* 안내에서 실패한 뒤 목록에서 철회했으면 실패 안내는 더 맞지 않는다 */}
        {withdraw.isError && !withdrawals.has(submitted.report.id) ? (
          <ErrorNotice error={withdraw.error} fallback="철회하지 못했어요. 다시 눌러 주세요." />
        ) : null}
      </div>
    );
  if (choices.length === 0) {
    return (
      <>
        {result}
        {failure}
        {left === null ? (
          <Loading />
        ) : joined.length === 0 ? (
          <p>가입한 스터디가 없어요. 스터디에 가입하면 수동 인증을 낼 수 있어요.</p>
        ) : (
          <p>수동 인증을 낼 수 있는 스터디가 없어요. 닫힌 스터디에는 낼 수 없어요.</p>
        )}
      </>
    );
  }
  return (
    <>
      {result}
      <form className="form" onSubmit={onSubmit} noValidate>
        <div className="field">
          <label htmlFor="self-report-study">스터디</label>
          <select
            id="self-report-study"
            value={studyId}
            onChange={(event) => {
              setPicked(event.target.value);
              setYesterdayPick(null);
            }}
          >
            {studyId === '' ? <option value="">스터디를 고르세요</option> : null}
            {choices.map((choice) => (
              <option key={choice.id} value={String(choice.id)}>
                {choice.label}
              </option>
            ))}
            {left === null ? <option disabled>나간 스터디를 확인하는 중…</option> : null}
          </select>
        </div>
        {studyId !== '' ? (
          <fieldset className="field">
            <legend>날짜</legend>
            <div className="choice-row">
              {over || today === undefined ? null : (
                <label>
                  <input
                    type="radio"
                    name="self-report-day"
                    checked={studyDay === today}
                    onChange={() => {
                      setYesterdayPick(null);
                    }}
                  />{' '}
                  {`오늘 (${formatStudyDay(today)})`}
                </label>
              )}
              {over && !yesterday.open ? <p className="muted">{OVER_NOTICE}</p> : null}
              {yesterday.open ? (
                <label>
                  <input
                    type="radio"
                    name="self-report-day"
                    checked={studyDay === yesterday.studyDay}
                    onChange={() => {
                      setYesterdayPick(yesterday.studyDay);
                    }}
                  />{' '}
                  {`어제 (${formatStudyDay(yesterday.studyDay)}, 유예 중)`}
                </label>
              ) : null}
            </div>
            {leftStudy !== undefined ? (
              <p className="hint">
                {`그만해서 나간 스터디예요. 유예 ${formatDayClock(leftStudy.graceEndsAt, leftStudy.studyDay, leftStudy.timezone)}까지 마지막 날로만 낼 수 있어요. ${timeZoneNote(leftStudy.timezone)}`}
              </p>
            ) : null}
          </fieldset>
        ) : null}
        <div className="field-row">
          <div className="field">
            <label htmlFor="self-report-platform">플랫폼</label>
            <select
              id="self-report-platform"
              value={platform}
              onChange={(event) => {
                setPlatform(event.target.value as Platform);
              }}
            >
              {PLATFORMS.map(({ value, label }) => (
                <option key={value} value={value}>
                  {label}
                </option>
              ))}
            </select>
          </div>
          <div className="field">
            <label htmlFor="self-report-problem">문제 번호</label>
            <input
              id="self-report-problem"
              inputMode="numeric"
              maxLength={PROBLEM_NO_MAX}
              value={problemNo}
              onChange={(event) => {
                setProblemNo(event.target.value);
              }}
            />
          </div>
        </div>
        <div className="field">
          <label htmlFor="self-report-evidence">증거 링크 (선택)</label>
          <input
            id="self-report-evidence"
            type="url"
            maxLength={LINK_MAX}
            placeholder="https://"
            value={evidenceUrl}
            onChange={(event) => {
              setEvidenceUrl(event.target.value);
            }}
          />
          <p className="hint">제출 기록 같은 링크예요. 서버는 링크를 열어 보지 않고 보여 주기만 해요. 스터디 멤버 모두에게 보여요.</p>
        </div>
        <div className="field">
          <label htmlFor="self-report-memo">메모 (선택)</label>
          <textarea
            id="self-report-memo"
            rows={2}
            maxLength={MEMO_MAX}
            value={memo}
            onChange={(event) => {
              setMemo(event.target.value);
            }}
          />
        </div>
        {invalid !== null ? (
          <p className="notice-inline" role="alert">
            {invalid}
          </p>
        ) : null}
        {failure}
        <div className="actions">
          <button type="submit" className="button button-primary" disabled={submit.isPending}>
            수동 인증 내기
          </button>
        </div>
      </form>
    </>
  );
}

/**
 * 그만해 나간 스터디에 내지 못한 까닭 중 서버나 공통 안내의 문장이 맞지 않는 것 (S27). 유예가 끝났거나 방장이 계정을 삭제해 스터디가 닫히면 404다. 둘을
 * 가르지 못해 함께 알린다. 이의를 신청하거나 오늘로 낼 수 없다. 나머지는 null이다.
 */
function leftErrorText(error: unknown, studyName: string): string | null {
  if (!(error instanceof ApiError)) {
    return null;
  }
  if (error.status === 404 || error.code === 'STUDY_DAY_JUDGED') {
    return `${studyName}에는 더 낼 수 없어요. 유예가 끝났거나 스터디가 닫혔어요.`;
  }
  return error.code === 'PREVIOUS_DAY_NOT_OPEN' ? LAST_DAY_NOT_OPEN : null;
}

/** 어제 확인 조회 키의 이름. 스터디 키 아래에 둔다. */
const YESTERDAY_CHECK = 'self-report-yesterday';

/**
 * 고른 스터디의 어제(유예 중인 전날)로 낼 수 있는지. 지금이 그날 유예 안이고, 내 그날이 남음·판정 전일 때만 R4가 전날로 보낸다
 * (R7: 판정 대상, 쉬는 날 아님, 판정 전, 면제권 안 씀, 목표 미달). 최종 판단은 서버가 한다(아니면 409 PREVIOUS_DAY_NOT_OPEN).
 * 지금 시각은 조회할 때 기기 시계(browser.now)로 읽는다. 기기 시계가 틀리면 선택지가 잘못 보이거나 숨을 수 있지만 서버가 막는다.
 */
function useYesterdayOpen(study: MyStudy | undefined): { open: false } | { open: true; studyDay: string } {
  const meId = useMe().data?.id;
  const studyId = study?.id ?? 0;
  const studyDay = study ? addDays(study.today.studyDay, -1) : '';
  const check = useQuery({
    queryKey: [...studyQueryKey(studyId), YESTERDAY_CHECK, studyDay],
    queryFn: async () => {
      const day = unwrap(
        await api.GET('/api/studies/{studyId}/days/{date}', { params: { path: { studyId, date: studyDay } } }),
      );
      const mine = day.members.find((member) => member.userId === meId);
      return mine?.status === 'REMAINING' && mine.result == null && browser.now() < Date.parse(day.graceEndsAt);
    },
    enabled: study !== undefined && meId !== undefined,
  });
  return check.data === true ? { open: true, studyDay } : { open: false };
}

function SolveHistory({ withdrawals }: { withdrawals: Withdrawals }) {
  const [filter, setFilter] = useState<Filter>('ALL');
  const solves = useInfiniteQuery({
    queryKey: [...solvesQueryKey, 'list', filter],
    queryFn: async ({ pageParam }) =>
      unwrap(
        await api.GET('/api/me/solves', {
          params: {
            query: { page: pageParam, size: SOLVE_PAGE_SIZE, ...(filter === 'ALL' ? {} : { status: filter }) },
          },
        }),
      ),
    initialPageParam: 0,
    getNextPageParam: (last) => (last.page.number + 1 < last.page.totalPages ? last.page.number + 1 : undefined),
  });
  return (
    <section className="stack" aria-labelledby="history-heading">
      <div className="section-head">
        <h2 id="history-heading">풀이 기록</h2>
        <div className="segmented" role="group" aria-label="보기">
          <button
            type="button"
            aria-pressed={filter === 'ALL'}
            onClick={() => {
              setFilter('ALL');
            }}
          >
            전체
          </button>
          <button
            type="button"
            aria-pressed={filter === 'PENDING_IDENTIFICATION'}
            onClick={() => {
              setFilter('PENDING_IDENTIFICATION');
            }}
          >
            확인 대기만
          </button>
        </div>
      </div>
      <p className="muted">
        GitHub로 받았지만 어떤 문제인지 알아보지 못한 풀이는 확인 대기예요. 문제를 지정하면 받은 시각 기준으로 인증돼요.
      </p>
      {solves.isPending ? (
        <Loading />
      ) : solves.isLoadingError ? (
        <ErrorNotice error={solves.error} fallback="내 풀이를 불러오지 못했어요. 잠시 뒤 다시 열어 주세요." />
      ) : (
        <SolveList
          solves={solves.data.pages.flatMap((page) => page.content)}
          filter={filter}
          withdrawals={withdrawals}
          hasMore={solves.hasNextPage}
          loadingMore={solves.isFetchingNextPage}
          loadMoreFailed={solves.isFetchNextPageError}
          onLoadMore={() => {
            void solves.fetchNextPage();
          }}
        />
      )}
    </section>
  );
}

function SolveList({
  solves,
  filter,
  withdrawals,
  hasMore,
  loadingMore,
  loadMoreFailed,
  onLoadMore,
}: {
  solves: Solve[];
  filter: Filter;
  withdrawals: Withdrawals;
  hasMore: boolean;
  loadingMore: boolean;
  loadMoreFailed: boolean;
  onLoadMore: () => void;
}) {
  if (solves.length === 0) {
    return (
      <div className="empty">
        <p>{filter === 'ALL' ? '아직 받은 풀이가 없어요.' : '확인 대기 중인 풀이가 없어요.'}</p>
      </div>
    );
  }
  const shown = solves.map((solve) =>
    solve.selfReport != null && withdrawals.has(solve.selfReport.id) ? asWithdrawn(solve) : solve,
  );
  return (
    <>
      <ul className="commit-list" aria-label="내 풀이 목록">
        {shown.map((solve) => (
          <li key={solve.id} className="commit">
            <div className="commit-head">
              <span className="commit-title">{solveTitle(solve)}</span>
              <SolveStatus status={solve.status} />
            </div>
            <p className="solve-meta">
              <span className="badge badge-quiet">{SOURCE_LABELS[solve.source]}</span>
              <span className="hint">{formatInstant(solve.receivedAt)}</span>
              {solve.selfReport?.status === 'WITHDRAWN' ? <span className="hint">철회함</span> : null}
              {solve.selfReport?.status === 'REJECTED' ? (
                <Link to={appealsPath(solve.selfReport.studyId)}>반대가 인정돼 세지 않음</Link>
              ) : null}
            </p>
            {solve.status === 'PENDING_IDENTIFICATION' ? <IdentifyForm solve={solve} /> : null}
            {solve.selfReport?.status === 'ACCEPTED' ? (
              <WithdrawSelfReport report={solve.selfReport} onWithdrawn={withdrawals.add} />
            ) : null}
          </li>
        ))}
      </ul>
      {hasMore ? (
        <div className="more">
          <button type="button" className="button button-quiet" onClick={onLoadMore} disabled={loadingMore}>
            더 보기
          </button>
          {loadMoreFailed && !loadingMore ? (
            <span className="notice-inline" role="alert">
              더 불러오지 못했어요. 더 보기를 다시 눌러 주세요.
            </span>
          ) : null}
        </div>
      ) : null}
    </>
  );
}

/**
 * 목록 한 줄에서 수동 인증 철회 (api.md 4.4 내 풀이 `selfReport`, 사람이 정함 2026-12-12 "한 번 더 묻기").
 * 인정된 수동 인증만 철회할 수 있다(아니면 409 SELF_REPORT_NOT_ACCEPTED). 낸 직후와 달리 언제 낸 것인지 한눈에 보이지 않아,
 * 잘못 누르지 않게 그 줄에서 한 번 더 묻는다. 철회한 것도 하루 5건에 센다 (R7).
 * 거절 안내는 서버 detail이다. 판정된 날(SELF_REPORT_DAY_JUDGED)에도 이의 안내를 붙이지 않는다 (api.md 4.4).
 */
function WithdrawSelfReport({ report, onWithdrawn }: { report: SolveSelfReport; onWithdrawn: (reportId: number) => void }) {
  const [confirming, setConfirming] = useState(false);
  const refresh = useRefreshAfterSolve();
  const withdraw = useMutation({
    // 204라 본문이 없다. 성공인지만 본다. 성공하면 다시 받기를 기다리지 않고 이 줄과 낸 직후 안내를 철회함으로 바꾼다
    mutationFn: async () => {
      unwrap(
        await api.DELETE('/api/studies/{studyId}/self-reports/{reportId}', {
          params: { path: { studyId: report.studyId, reportId: report.id } },
        }),
      );
    },
    onSuccess: async () => {
      onWithdrawn(report.id);
      await refresh();
    },
    onError: () => {
      setConfirming(false);
    },
  });
  return (
    <div className="withdraw">
      {confirming ? (
        <div className="withdraw-confirm">
          <p>정말 철회할까요? 철회한 수동 인증도 그날 5건에 세요.</p>
          <div className="actions">
            <button
              type="button"
              className="button button-quiet"
              onClick={() => {
                withdraw.mutate();
              }}
              disabled={withdraw.isPending}
            >
              철회
            </button>
            <button
              type="button"
              className="button button-quiet"
              onClick={() => {
                setConfirming(false);
              }}
              disabled={withdraw.isPending}
            >
              그대로 두기
            </button>
          </div>
        </div>
      ) : (
        <div className="actions">
          <button
            type="button"
            className="button button-quiet"
            onClick={() => {
              withdraw.reset();
              setConfirming(true);
            }}
          >
            철회
          </button>
        </div>
      )}
      {withdraw.isError ? <ErrorNotice error={withdraw.error} fallback="철회하지 못했어요. 다시 눌러 주세요." /> : null}
    </div>
  );
}

/** 확인 대기 풀이에 문제 지정 (R6, `PATCH /api/me/solves/{id}`). 받은 시각으로 배정하고, 그날이 판정됐으면 409다. */
function IdentifyForm({ solve }: { solve: Solve }) {
  const [platform, setPlatform] = useState<Platform>('BOJ');
  const [problemNo, setProblemNo] = useState('');
  const [invalid, setInvalid] = useState(false);
  const refresh = useRefreshAfterSolve();
  const identify = useMutation({
    mutationFn: async (body: Schemas['IdentifyProblemRequest']) =>
      unwrap(await api.PATCH('/api/me/solves/{solveId}', { params: { path: { solveId: solve.id } }, body })),
    onSuccess: refresh,
  });
  const id = `identify-${String(solve.id)}`;
  const onSubmit = (event: SyntheticEvent<HTMLFormElement>) => {
    event.preventDefault();
    const value = problemNo.trim();
    if (!isProblemNo(value)) {
      setInvalid(true);
      return;
    }
    setInvalid(false);
    identify.mutate({ platform, problemNo: value });
  };
  return (
    <form className="identify" onSubmit={onSubmit} noValidate aria-label="문제 지정">
      <div className="identify-row">
        <span className="identify-pair">
          <label htmlFor={`${id}-platform`}>플랫폼</label>
          <select
            id={`${id}-platform`}
            value={platform}
            onChange={(event) => {
              setPlatform(event.target.value as Platform);
            }}
          >
            {PLATFORMS.map(({ value, label }) => (
              <option key={value} value={value}>
                {label}
              </option>
            ))}
          </select>
        </span>
        <span className="identify-pair">
          <label htmlFor={`${id}-problem`}>문제 번호</label>
          <input
            id={`${id}-problem`}
            inputMode="numeric"
            maxLength={PROBLEM_NO_MAX}
            value={problemNo}
            onChange={(event) => {
              setProblemNo(event.target.value);
            }}
          />
        </span>
        <button type="submit" className="button button-quiet" disabled={identify.isPending}>
          지정
        </button>
      </div>
      {invalid ? (
        <p className="notice-inline" role="alert">
          {PROBLEM_NO_ERROR}
        </p>
      ) : null}
      {identify.isError ? (
        // 이 풀이는 여러 스터디의 여러 날에 걸릴 수 있어 어느 이의함인지 모른다. 스터디를 고르는 화면으로 보낸다
        <SolveErrorNotice
          error={identify.error}
          fallback="문제를 지정하지 못했어요. 다시 눌러 주세요."
          appeal={{ to: '/', label: '내 스터디에서 그날을 열어 신청하기' }}
        />
      ) : null}
    </form>
  );
}
