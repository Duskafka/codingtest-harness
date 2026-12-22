import { useState, type SyntheticEvent } from 'react';
import { Link, useParams, useSearchParams } from 'react-router';
import { ApiError, type Schemas } from '../api/client';
import {
  APPEAL_STATUS,
  appealsPath,
  appealTitle,
  correctionDeadlineAfter,
  filingDeadline,
  isPast,
  resultText,
  type Appeal,
} from '../appeals/appealText';
import {
  useAppealDay,
  useAppealDetail,
  useAppeals,
  useCorrectionDeadline,
  useDayReport,
  useDecideAppeal,
  useFileAppeal,
  type Decision,
  type FileAppealRequest,
} from '../appeals/queries';
import { useMe } from '../auth/useMe';
import { browser } from '../browser';
import { ExternalLink } from '../components/ExternalLink';
import { ErrorNotice, Loading, StaleNotice } from '../components/Notice';
import { RequireLogin } from '../components/RequireLogin';
import { HTTP_LINK, LINK_ERROR, LINK_MAX } from '../httpLink';
import { nameOf } from '../ledger/amounts';
import { problemTitle } from '../solves/solveText';
import { hasMoreSolves } from '../studies/myDay';
import { parseStudyId, useStudyDetail } from '../studies/queries';
import { formatInstant, formatStudyDay, timeZoneNote } from '../studies/ruleText';
import { StudyNotFound } from '../studies/StudyNotFound';

type Study = Schemas['StudyDetailResponse'];

const TITLE = '이의함';
const DATE = /^\d{4}-\d{2}-\d{2}$/;

/** 사유의 최대 길이. 서버 검증과 같다 (FileAppealRequest). */
const REASON_MAX = 1000;

/**
 * 이의함 (화면 12, `/studies/{id}/appeals`, 사람이 정함 2026-12-22): 이의 신청, 목록, 방장의 결정.
 * 그날 상세가 `?day=`(내 판정 정정)나 `?day=&report=`(수동 인증 반대)로 대상을 채워 보낸다.
 * 방장은 모두, 다른 멤버는 자기가 신청했거나 대상인 이의와 방장 본인 건을 본다. 가리는 일은 서버가 한다.
 */
export function AppealsPage() {
  return (
    <RequireLogin title={TITLE} reason="이의는 스터디 멤버만 내고 볼 수 있어요. 먼저 로그인해요.">
      <Appeals />
    </RequireLogin>
  );
}

function Appeals() {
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
  const study = detail.data;
  return (
    <section className="page appeals">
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
      {study.mode === 'SOLO' ? <p className="notice">혼자 쓰는 스터디에는 이의가 없어요.</p> : <AppealsView study={study} />}
    </section>
  );
}

function AppealsView({ study }: { study: Study }) {
  // 신청하면 대상이 비워지고, 결정하면 그 줄이 목록 아래로 옮겨 간다. 끝난 일의 안내는 줄이 아니라 화면 위에 둔다
  const [done, setDone] = useState<string | null>(null);
  // 그날 상세에서 대상을 골라 왔으면 신청 칸이 먼저, 알림이나 이의함 링크로 왔으면 목록이 먼저다
  const filing = useSearchParams()[0].has('day');
  const list = <AppealList key="list" study={study} onDone={setDone} />;
  const form = <FileSection key="file" study={study} onDone={setDone} />;
  return (
    <>
      <p className="muted">판정이 틀렸거나 수동 인증이 이상하면 신청해요. 방장이 7일 안에 결정하고, 결정하지 않으면 자동으로 기각돼요.</p>
      {done !== null ? (
        <p className="notice notice-good" role="status">
          {done}
        </p>
      ) : null}
      {filing ? [form, list] : [list, form]}
    </>
  );
}

function AppealList({ study, onDone }: { study: Study; onDone: (message: string) => void }) {
  const appeals = useAppeals(study.id);
  const meId = useMe().data?.id;
  return (
    <section className="stack" aria-labelledby="appeals-heading">
      <h2 id="appeals-heading">이의 목록</h2>
      <p className="muted">{timeZoneNote(study.timezone)}</p>
      {appeals.isRefetchError ? (
        <StaleNotice
          text="이의 목록을 새로 불러오지 못했어요. 아래는 마지막으로 받은 내용이라 지금과 다를 수 있어요."
          onRetry={() => {
            void appeals.refetch();
          }}
          retrying={appeals.isFetching}
        />
      ) : null}
      {appeals.isPending ? (
        <Loading />
      ) : appeals.isLoadingError ? (
        <ErrorNotice error={appeals.error} fallback="이의 목록을 불러오지 못했어요. 잠시 뒤 다시 열어 주세요." />
      ) : appeals.data.length === 0 ? (
        <div className="empty">
          <p>아직 이의가 없어요.</p>
        </div>
      ) : (
        <ul className="commit-list" aria-labelledby="appeals-heading">
          {appeals.data.map((appeal) => (
            <AppealRow key={appeal.id} appeal={appeal} study={study} fileBy={fileByAfter(appeal, appeals.data, meId)} onDone={onDone} />
          ))}
        </ul>
      )}
      {appeals.hasNextPage ? (
        <div className="more">
          <button
            type="button"
            className="button button-quiet"
            onClick={() => {
              void appeals.fetchNextPage();
            }}
            disabled={appeals.isFetchingNextPage}
          >
            더 보기
          </button>
          {appeals.isFetchNextPageError && !appeals.isFetchingNextPage ? (
            <span className="notice-inline" role="alert">
              더 불러오지 못했어요. 더 보기를 다시 눌러 주세요.
            </span>
          ) : null}
        </div>
      ) : null}
    </section>
  );
}

/** 반대가 인정돼 내 판정이 실패로 바뀐 줄이면 정정 신청 기한. 지났거나, 정정을 이미 기다리거나, 바뀐 뒤에 인정받았으면 null이다. */
function fileByAfter(appeal: Appeal, all: Appeal[], meId: number | undefined): string | null {
  const deadline = correctionDeadlineAfter(appeal, meId);
  if (deadline === null || appeal.decidedAt == null || isPast(deadline, browser.now())) {
    return null;
  }
  // 신청한 순서(ID)가 아니라 결정한 순서로 본다. 정정이 먼저 인정된 뒤 이 반대가 인정됐으면 다시 실패다
  const failedAt = Date.parse(appeal.decidedAt);
  const settled = all.some(
    ({ type, target, studyDay, status, decidedAt }) =>
      type === 'JUDGMENT' &&
      target.userId === meId &&
      studyDay === appeal.studyDay &&
      (status === 'OPEN' || (status === 'ACCEPTED' && decidedAt != null && Date.parse(decidedAt) > failedAt)),
  );
  return settled ? null : deadline;
}

function AppealRow({
  appeal,
  study,
  fileBy,
  onDone,
}: {
  appeal: Appeal;
  study: Study;
  fileBy: string | null;
  onDone: (message: string) => void;
}) {
  const { label, tone } = APPEAL_STATUS[appeal.status];
  const at = (instant: string) => formatInstant(instant, study.timezone);
  const result = resultText(appeal);
  const reportEvidence = appeal.selfReport?.evidenceUrl;
  return (
    <li className="commit appeal">
      <div className="commit-head">
        <span className="commit-title">{appealTitle(appeal)}</span>
        <span className={`status status-${tone}`}>{label}</span>
      </div>
      <p className="solve-meta">
        {appeal.ownerRelated ? <span className="badge">방장 본인 건</span> : null}
        <span className="hint">{`${nameOf(appeal.applicant)} 신청`}</span>
        <span className="hint">{at(appeal.createdAt)}</span>
      </p>
      {appeal.reason == null ? (
        <p className="muted">신청자가 계정을 삭제해 사유를 지웠어요.</p>
      ) : (
        <p className="appeal-reason">{appeal.reason}</p>
      )}
      {appeal.evidenceUrl != null || reportEvidence != null ? (
        <p className="appeal-links">
          {appeal.evidenceUrl != null ? <ExternalLink href={appeal.evidenceUrl}>증거 링크</ExternalLink> : null}
          {reportEvidence != null ? <ExternalLink href={reportEvidence}>수동 인증의 증거</ExternalLink> : null}
        </p>
      ) : null}
      {result !== null ? (
        <p>
          {result}{' '}
          <span className="hint">
            {[appeal.decidedBy == null ? null : `${nameOf(appeal.decidedBy)} 결정`, appeal.decidedAt == null ? null : at(appeal.decidedAt)]
              .filter((part) => part !== null)
              .join(' · ')}
          </span>
        </p>
      ) : null}
      {fileBy !== null ? (
        <p>
          {`판정이 틀렸다면 ${at(fileBy)}까지 `}
          <Link to={appealsPath(study.id, { day: appeal.studyDay })}>이의를 신청</Link>할 수 있어요.
        </p>
      ) : null}
      <Evidence appeal={appeal} study={study} />
      {appeal.status === 'OPEN' ? <Pending appeal={appeal} study={study} onDone={onDone} /> : null}
    </li>
  );
}

/** 방장이 판단할 근거. 이의마다 한 번 더 불러야 해서 펼칠 때만 받는다. */
function Evidence({ appeal, study }: { appeal: Appeal; study: Study }) {
  const [open, setOpen] = useState(false);
  const judgment = appeal.type === 'JUDGMENT';
  const what = judgment ? '받은 풀이' : '수동 인증 메모';
  return (
    <div className="correction">
      <div className="actions">
        <button
          type="button"
          className="button button-quiet"
          aria-expanded={open}
          onClick={() => {
            setOpen(!open);
          }}
        >
          {open ? `${what} 접기` : `${what} 보기`}
        </button>
      </div>
      {open ? <EvidenceDetail appeal={appeal} study={study} /> : null}
    </div>
  );
}

function EvidenceDetail({ appeal, study }: { appeal: Appeal; study: Study }) {
  const detail = useAppealDetail(study.id, appeal.id);
  if (detail.isPending) {
    return <Loading />;
  }
  if (detail.isLoadingError) {
    return <ErrorNotice error={detail.error} fallback="자세한 내용을 불러오지 못했어요. 접었다가 다시 펼쳐 주세요." />;
  }
  if (appeal.type === 'SELF_REPORT_OBJECTION') {
    const memo = detail.data.selfReportMemo;
    return memo == null ? <p className="muted">수동 인증에 적은 메모가 없어요.</p> : <p className="appeal-reason">{memo}</p>;
  }
  const solves = detail.data.receivedSolves;
  if (solves.length === 0) {
    return <p className="muted">그날과 다음 날에 GitHub에서 받은 풀이가 없어요.</p>;
  }
  return (
    <>
      <p className="hint">신청자가 그날과 다음 날에 GitHub으로 보낸 풀이예요. 시각은 GitHub에서 처음 받은 때예요. 50개를 넘으면 늦게 받은 것만 보여요.</p>
      <ul className="received-list" aria-label="받은 풀이">
        {solves.map((solve, index) => (
          <li key={index}>
            <span className="solve-feed-title">
              {solve.platform != null && solve.problemNo != null
                ? problemTitle(solve.platform, solve.problemNo, solve.title)
                : '문제를 알아보지 못한 커밋'}
            </span>
            <span className="badge badge-quiet">{solve.source === 'RECOVERY' ? '누락 복구' : 'GitHub'}</span>
            <span className="hint">{formatInstant(solve.receivedAt, study.timezone)}</span>
          </li>
        ))}
      </ul>
    </>
  );
}

/** 결정을 기다리는 이의: 결정 기한과 방장의 결정 (R11). */
function Pending({ appeal, study, onDone }: { appeal: Appeal; study: Study; onDone: (message: string) => void }) {
  if (isPast(appeal.decideBy, browser.now())) {
    return <p className="muted">결정 기한이 지나서 곧 자동으로 기각돼요.</p>;
  }
  return (
    <>
      <p className="muted">{`${formatInstant(appeal.decideBy, study.timezone)}까지 결정하지 않으면 자동으로 기각돼요.`}</p>
      {study.myRole === 'OWNER' ? <Decide appeal={appeal} studyId={study.id} onDone={onDone} /> : null}
    </>
  );
}

const DECISION_TEXT: Record<Decision, { action: string; confirm: string; done: string }> = {
  ACCEPTED: { action: '인정', confirm: '인정하기', done: '이의를 인정했어요.' },
  REJECTED: { action: '기각', confirm: '기각하기', done: '이의를 기각했어요.' },
};

/** 결정하면 무엇이 바뀌는지. 결정은 되돌릴 수 없어 누르기 전에 알린다. */
function effectText(type: Appeal['type'], decision: Decision): string {
  if (decision === 'REJECTED') {
    return '판정은 그대로 둬요. 결정은 되돌릴 수 없어요.';
  }
  return type === 'JUDGMENT'
    ? '실패를 성공으로 고치고, 매긴 벌금이 있으면 되돌려요. 결정은 되돌릴 수 없어요.'
    : '이 수동 인증을 세지 않아요. 목표에 못 미치면 실패가 되고 벌금이 매겨질 수 있어요. 결정은 되돌릴 수 없어요.';
}

function Decide({ appeal, studyId, onDone }: { appeal: Appeal; studyId: number; onDone: (message: string) => void }) {
  const [picked, setPicked] = useState<Decision | null>(null);
  const decide = useDecideAppeal(studyId, appeal.id, (decision) => {
    onDone(`${DECISION_TEXT[decision].done} (${appealTitle(appeal)})`);
  });
  const buttons: Decision[] = ['ACCEPTED', 'REJECTED'];
  return (
    <div className="correction">
      {picked === null ? (
        <div className="actions">
          {buttons.map((decision) => (
            <button
              key={decision}
              type="button"
              className="button button-quiet"
              onClick={() => {
                decide.reset();
                setPicked(decision);
              }}
            >
              {DECISION_TEXT[decision].action}
            </button>
          ))}
        </div>
      ) : (
        <>
          <p>{effectText(appeal.type, picked)}</p>
          <div className="actions">
            <button
              type="button"
              className="button button-primary"
              disabled={decide.isPending}
              onClick={() => {
                decide.mutate(picked);
              }}
            >
              {DECISION_TEXT[picked].confirm}
            </button>
            <button
              type="button"
              className="button button-quiet"
              disabled={decide.isPending}
              onClick={() => {
                decide.reset();
                setPicked(null);
              }}
            >
              그만두기
            </button>
          </div>
        </>
      )}
      {decide.isError ? <ErrorNotice error={decide.error} fallback="결정했는지 확인하지 못했어요. 목록을 확인하고 다시 눌러 주세요." /> : null}
    </div>
  );
}

function FileSection({ study, onDone }: { study: Study; onDone: (message: string) => void }) {
  const [params, setParams] = useSearchParams();
  const dayParam = params.get('day') ?? '';
  const day = DATE.test(dayParam) ? dayParam : null;
  const reportId = Number(params.get('report'));
  const objecting = day !== null && Number.isSafeInteger(reportId) && reportId > 0;
  const filed = () => {
    onDone('이의를 신청했어요. 방장이 7일 안에 결정해요.');
    // 같은 대상에 또 내지 않게 주소의 대상을 비운다
    setParams({}, { replace: true });
  };
  return (
    <section className="stack" aria-labelledby="file-heading">
      <h2 id="file-heading">이의 신청</h2>
      {objecting ? (
        <ObjectionForm key={reportId} study={study} day={day} reportId={reportId} onFiled={filed} />
      ) : (
        <JudgmentForm key={day ?? ''} study={study} initialDay={day ?? ''} onFiled={filed} />
      )}
    </section>
  );
}

/** 내 판정의 정정 (R11). 다른 멤버의 판정은 대신 신청할 수 없다. */
function JudgmentForm({ study, initialDay, onFiled }: { study: Study; initialDay: string; onFiled: () => void }) {
  const [studyDay, setStudyDay] = useState(initialDay);
  const meId = useMe().data?.id;
  const picked = DATE.test(studyDay) ? studyDay : null;
  const day = useAppealDay(study.id, picked);
  const { deadline, loading, unknown } = useCorrectionDeadline(study.id, day.data, meId);
  return (
    <>
      <p className="muted">
        내가 실패로 판정된 날의 정정을 신청해요. 다른 멤버의 수동 인증에 반대하려면 그날 상세의 풀이 줄에서 반대하기를 눌러요.
      </p>
      <AppealForm
        studyId={study.id}
        audience={`${study.myRole === 'OWNER' ? OWNER_AUDIENCE : '방장과 나만 봐요.'} ${RECEIVED_SOLVES_SHOWN}`}
        submitLabel="이의 신청하기"
        target={() => (picked === null ? '정정할 날을 골라 주세요.' : { type: 'JUDGMENT', studyDay: picked })}
        onFiled={() => {
          setStudyDay('');
          onFiled();
        }}
      >
        <div className="field">
          <label htmlFor="appeal-day">정정할 날</label>
          <input
            id="appeal-day"
            type="date"
            value={studyDay}
            onChange={(event) => {
              setStudyDay(event.target.value);
            }}
          />
          {day.data !== undefined && !loading ? <p className="hint">{judgmentHint(day.data.studyDay, { deadline, unknown }, study.timezone)}</p> : null}
        </div>
      </AppealForm>
    </>
  );
}

const OWNER_AUDIENCE = '방장 본인 건이라 스터디 멤버 모두가 봐요.';
/** 판정 정정의 상세에는 신청자가 받은 풀이가 있다. 이 스터디에서 세지 않은 것도 있어서 미리 알린다 (사람이 정함 2026-12-22 "그날 전후에 받은 풀이"). */
const RECEIVED_SOLVES_SHOWN = '내가 그날과 다음 날 GitHub으로 올린 풀이도 함께 보여요.';

/** 고른 날에 신청할 수 있는지와 기한. 거절은 서버가 하고, 화면은 미리 알리기만 한다. */
function judgmentHint(
  studyDay: string,
  { deadline, unknown }: { deadline: string | null; unknown: boolean },
  timeZone: string,
): string {
  const name = formatStudyDay(studyDay);
  if (unknown) {
    return `${name}의 신청 기한을 확인하지 못했어요. 기한이 지났으면 신청할 때 알려 드려요.`;
  }
  if (deadline === null) {
    return `${name}은 실패로 판정된 날이 아니라서 신청할 수 없어요.`;
  }
  const until = formatInstant(deadline, timeZone);
  return isPast(deadline, browser.now())
    ? `${name}의 신청 기한이 ${until}에 끝났어요.`
    : `${name}은 실패로 판정됐어요. ${until}까지 신청할 수 있어요.`;
}

/** 다른 멤버의 수동 인증에 대한 반대 (R7). 대상은 그날 상세에서 고르고, 여기서는 누구의 무엇인지 확인한다. */
function ObjectionForm({ study, day, reportId, onFiled }: { study: Study; day: string; reportId: number; onFiled: () => void }) {
  const status = useAppealDay(study.id, day);
  const recent = status.data?.recentSolves.find((candidate) => candidate.selfReport?.id === reportId);
  // 최근 풀이는 50개까지라 (S10 PR 판단 기록), 센 수가 더 많으면 그날의 수동 인증에서 찾는다
  const lookingFurther = status.data !== undefined && recent === undefined && hasMoreSolves(status.data);
  const older = useDayReport(study.id, day, reportId, lookingFurther);
  if (status.isPending) {
    return <Loading />;
  }
  if (status.isLoadingError) {
    return <ErrorNotice error={status.error} fallback="반대할 수동 인증을 불러오지 못했어요. 잠시 뒤 다시 열어 주세요." />;
  }
  const solve = recent ?? older.data;
  if (solve == null) {
    // 네트워크가 끊겨 멈춰 있어도 아직 찾아보지 못한 것이다
    if (lookingFurther && older.isPending) {
      return <Loading />;
    }
    return (
      <p>
        반대할 수동 인증을 찾지 못했어요.{' '}
        {older.isError
          ? '그날 풀이가 많아 최근 것만 불러와서 빠졌거나, 그사이 철회했을 수 있어요. 잠시 뒤 다시 열어 주세요.'
          : '그사이 철회했거나 반대가 인정돼 세지 않을 수 있어요.'}{' '}
        <Link to={`/studies/${String(study.id)}/days/${day}`}>그날 상세로</Link>
      </p>
    );
  }
  const deadline = filingDeadline(status.data.members.find((member) => member.userId === solve.userId)?.judgedAt);
  const evidenceUrl = solve.selfReport?.evidenceUrl;
  const ownerRelated = study.myRole === 'OWNER' || solve.userId === study.ownerUserId;
  return (
    <>
      <p className="muted">이 수동 인증을 세지 말아 달라고 방장에게 신청해요.</p>
      <div className="notice stack">
        <p>{`${solve.login} · ${formatStudyDay(day)} ${problemTitle(solve.platform, solve.problemNo, solve.title)}`}</p>
        {evidenceUrl != null ? (
          <p>
            <ExternalLink href={evidenceUrl}>수동 인증의 증거</ExternalLink>
          </p>
        ) : (
          <p className="hint">증거 링크가 없는 수동 인증이에요.</p>
        )}
        {deadline !== null ? (
          <p className="hint">
            {isPast(deadline, browser.now())
              ? `반대할 수 있는 기한이 ${formatInstant(deadline, study.timezone)}에 끝났어요.`
              : `${formatInstant(deadline, study.timezone)}까지 반대할 수 있어요.`}
          </p>
        ) : null}
      </div>
      <AppealForm
        studyId={study.id}
        audience={ownerRelated ? OWNER_AUDIENCE : `방장과 ${solve.login}님, 나만 봐요.`}
        submitLabel="반대하기"
        target={() => ({ type: 'SELF_REPORT_OBJECTION', selfReportId: reportId })}
        onFiled={onFiled}
      />
    </>
  );
}

type Target = Pick<FileAppealRequest, 'type' | 'studyDay' | 'selfReportId'>;

/** 두 신청이 함께 쓰는 사유와 증거 링크 칸. */
function AppealForm({
  studyId,
  audience,
  submitLabel,
  target,
  onFiled,
  children,
}: {
  studyId: number;
  /** 누가 이 이의를 보는지 (사람이 정함 2026-12-22 "당사자와 방장만") */
  audience: string;
  submitLabel: string;
  /** 보낼 대상. 아직 고르지 않았으면 안내 문장 */
  target: () => Target | string;
  onFiled: () => void;
  children?: React.ReactNode;
}) {
  const [reason, setReason] = useState('');
  const [evidenceUrl, setEvidenceUrl] = useState('');
  const [invalid, setInvalid] = useState<string | null>(null);
  const file = useFileAppeal(studyId, () => {
    setReason('');
    setEvidenceUrl('');
    onFiled();
  });
  const onSubmit = (event: SyntheticEvent<HTMLFormElement>) => {
    event.preventDefault();
    const chosen = target();
    const why = reason.trim();
    const link = evidenceUrl.trim();
    file.reset();
    if (typeof chosen === 'string') {
      setInvalid(chosen);
      return;
    }
    if (why === '') {
      setInvalid('사유를 적어 주세요.');
      return;
    }
    if (link !== '' && !HTTP_LINK.test(link)) {
      setInvalid(LINK_ERROR);
      return;
    }
    setInvalid(null);
    file.mutate({ ...chosen, reason: why, ...(link === '' ? {} : { evidenceUrl: link }) });
  };
  return (
    <form className="form" onSubmit={onSubmit} noValidate>
      <fieldset className="form-lock" disabled={file.isPending}>
        {children}
        <div className="field">
          <label htmlFor="appeal-reason">사유</label>
          <textarea
            id="appeal-reason"
            rows={3}
            maxLength={REASON_MAX}
            value={reason}
            onChange={(event) => {
              setReason(event.target.value);
            }}
          />
          <p className="hint">{audience}</p>
        </div>
        <div className="field">
          <label htmlFor="appeal-evidence">증거 링크 (선택)</label>
          <input
            id="appeal-evidence"
            type="url"
            maxLength={LINK_MAX}
            placeholder="https://"
            value={evidenceUrl}
            onChange={(event) => {
              setEvidenceUrl(event.target.value);
            }}
          />
        </div>
      </fieldset>
      {invalid !== null ? (
        <p className="notice-inline" role="alert">
          {invalid}
        </p>
      ) : null}
      {file.isError ? (
        <ErrorNotice error={file.error} fallback="신청됐는지 확인하지 못했어요. 이의 목록에 없으면 다시 눌러 주세요." />
      ) : null}
      <div className="actions">
        <button type="submit" className="button button-primary" disabled={file.isPending}>
          {submitLabel}
        </button>
      </div>
    </form>
  );
}
