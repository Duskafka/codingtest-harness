import { keepPreviousData, useInfiniteQuery, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Link, useSearchParams } from 'react-router';
import { ApiError, api, unwrap, type Schemas } from '../api/client';
import { ErrorNotice, Loading, StaleNotice } from '../components/Notice';
import { RequireLogin } from '../components/RequireLogin';
import { addDays, formatInstant, formatStudyDay } from '../studies/ruleText';

type Metrics = Schemas['OpsMetricsResponse'];
type Metric = Schemas['OpsMetric'];
type MetricKey = Metric['key'];
type Step = Schemas['Step'];
type FailedNotification = Schemas['NotificationStatusItem'];

const TITLE = '운영 지표';
const PATH = '/admin/ops';
const FAILED_PAGE_SIZE = 20;
const failedQueryKey = ['admin', 'notifications', 'FAILED'] as const;

/**
 * 운영 지표와 전환 깔때기, 실패한 알림 다시 보내기 (S24, metrics.md 10장, product.md 2.5). 관리자만 본다.
 * 관리자인지는 서버가 정하고(403) 화면은 안내만 한다. 주소는 사람이 정함 2026-12-23 "프론트 /admin/ops".
 */
export function AdminOpsPage() {
  return (
    <RequireLogin title={TITLE} reason="운영 지표는 관리자만 볼 수 있어요. 먼저 로그인해요.">
      <Ops />
    </RequireLogin>
  );
}

function Ops() {
  const [params] = useSearchParams();
  const week = params.get('week');
  const metrics = useQuery({
    queryKey: ['admin', 'metrics', week],
    queryFn: async () =>
      unwrap(await api.GET('/admin/metrics', { params: { query: week === null ? {} : { week } } })),
    // 주를 넘기는 동안 앞의 주를 흐리게 두어 화면이 깜빡이지 않게 한다
    placeholderData: keepPreviousData,
  });
  if (metrics.isLoadingError) {
    return (
      <section className="page ops">
        <h1>{TITLE}</h1>
        {metrics.error instanceof ApiError && metrics.error.status === 403 ? (
          <p className="notice">관리자만 볼 수 있어요.</p>
        ) : (
          <>
            <ErrorNotice error={metrics.error} fallback="운영 지표를 불러오지 못했어요. 잠시 뒤 다시 열어 주세요." />
            {week === null ? null : (
              <p>
                <Link to={PATH}>끝난 마지막 주 보기</Link>
              </p>
            )}
          </>
        )}
      </section>
    );
  }
  if (metrics.data === undefined) {
    return <Loading />;
  }
  return (
    <section className="page ops">
      <h1>{TITLE}</h1>
      {metrics.isRefetchError ? (
        <StaleNotice
          text="지표를 새로 불러오지 못했어요. 아래는 마지막으로 받은 값이에요."
          onRetry={() => {
            void metrics.refetch();
          }}
          retrying={metrics.isFetching}
        />
      ) : null}
      <WeekView metrics={metrics.data} loading={metrics.isPlaceholderData} />
      <FailedNotifications />
    </section>
  );
}

function WeekView({ metrics, loading }: { metrics: Metrics; loading: boolean }) {
  const byKey = new Map(metrics.metrics.map((metric) => [metric.key, metric]));
  return (
    <div className={loading ? 'ops-week ops-week-loading' : 'ops-week'} aria-busy={loading}>
      <nav className="day-nav" aria-label="주 고르기">
        <Link to={`${PATH}?week=${addDays(metrics.weekStart, -7)}`}>이전 주</Link>
        <span>
          {formatStudyDay(metrics.weekStart)} ~ {formatStudyDay(metrics.weekEnd)}
        </span>
        {metrics.complete ? (
          <Link to={`${PATH}?week=${addDays(metrics.weekStart, 7)}`}>다음 주</Link>
        ) : (
          <span className="muted">이번 주</span>
        )}
      </nav>
      {metrics.complete ? null : <p className="notice">아직 끝나지 않은 주예요. 지금까지의 값이에요.</p>}
      {metrics.unsentAlerts > 0 ? (
        <p className="notice notice-warn">
          운영 채널로 보내지 못한 알림이 {String(metrics.unsentAlerts)}건 있어요. 조금 뒤에도 그대로면 앱의 운영 채널 웹훅
          주소와 로그를 확인해 주세요.
        </p>
      ) : null}
      <MetricSection id="product-metrics" title="제품 지표" rows={PRODUCT_ROWS} metrics={byKey} />
      <MetricSection id="tech-metrics" title="기술 지표" rows={TECH_ROWS} metrics={byKey} />
      <FunnelSection funnel={metrics.funnel} weekEnd={metrics.weekEnd} />
      <p className="hint">
        한 주는 서울 시각으로 월요일부터 일요일까지예요. 판정과 마감 전 알림은 그 주의 스터디 일로 세요. p95는 시간
        구간으로 어림한 값이에요. &lsquo;기록 없음&rsquo;은 재기 시작하기 전이거나 90일이 지나 알림 기록을 지운 주예요.
        &lsquo;측정할 수 없음&rsquo;은 카카오톡 공유 결과를 아직 재지 않은 주예요.
      </p>
    </div>
  );
}

interface Row {
  key: MetricKey;
  label: string;
  format: (value: number) => string;
  /** 값 아래에 작게 보이는 근거. */
  detail?: (metric: Metric) => string | null;
}

const count = (unit: string) => (value: number) => `${value.toLocaleString('ko-KR')}${unit}`;

function percent(value: number): string {
  return `${(value * 100).toLocaleString('ko-KR', { maximumFractionDigits: 1 })}%`;
}

function millis(value: number): string {
  return value < 1000 ? `${value.toLocaleString('ko-KR')}ms` : `${(value / 1000).toLocaleString('ko-KR', { maximumFractionDigits: 1 })}초`;
}

/** 비율의 근거: 전체 가운데 몇 건인지. */
const outOf = (whole: string, unit: string) => (metric: Metric) =>
  metric.denominator == null || metric.numerator == null
    ? null
    : `${whole} ${count(unit)(metric.denominator)} 중 ${count(unit)(metric.numerator)}`;

/** 방장 공유율의 근거. 공유 결과를 아직 재지 않은 주라 분자가 없어도 분모는 보여 준다 (10.3 '측정할 수 없음'). */
function promptedDays(metric: Metric): string | null {
  const prompted = '공유 유도를 받은 날';
  return metric.denominator != null && metric.numerator == null
    ? `${prompted} ${count('일')(metric.denominator)}`
    : outOf(prompted, '일')(metric);
}

const samples = (what: string) => (metric: Metric) =>
  metric.denominator == null ? null : `${what} ${count('번')(metric.denominator)}`;

/** 제품 지표 (metrics.md 10.1). */
const PRODUCT_ROWS: Row[] = [
  { key: 'ACTIVE_STUDIES', label: '활성 스터디', format: count('개'), detail: () => '그 주에 판정이 있는 그룹 스터디' },
  { key: 'WEEKLY_ACTIVE_USERS', label: '주간 활성 사용자', format: count('명'), detail: () => '그 주에 풀이 기록이 있는 사람' },
  { key: 'AUTO_SOLVE_RATIO', label: '자동 인증 비율', format: percent, detail: outOf('풀이', '건') },
  { key: 'SELF_REPORT_RATIO', label: '수동 인증 비율', format: percent, detail: outOf('풀이', '건') },
  { key: 'REMINDER_CONVERSION', label: '알림 전환율', format: percent, detail: outOf('마감 전 알림을 받은', '건') },
  { key: 'DAILY_SUCCESS_RATIO', label: '일일 성공률', format: percent, detail: outOf('면제를 뺀 판정', '건') },
  { key: 'JUDGMENT_CORRECTION_RATIO', label: '판정 정정률', format: percent, detail: outOf('판정', '건') },
  { key: 'SEASON_COMPLETION', label: '기수 완주율', format: percent, detail: outOf('그 주에 끝난 기수의 시작 멤버', '명') },
  {
    key: 'SEASON_CONTINUATION',
    label: '다음 기수 이어가기율',
    format: percent,
    detail: outOf('그 주에 끝난 기수를 완주한 질문 대상(방장 뺌)', '명'),
  },
  {
    key: 'OWNER_SHARE_RATIO',
    label: '방장 공유율',
    format: percent,
    detail: promptedDays,
  },
];

/** 기술 지표 (metrics.md 10.2). */
const TECH_ROWS: Row[] = [
  { key: 'WEBHOOK_DELAY_P95', label: '웹훅 처리 지연 p95', format: millis, detail: samples('처리한 웹훅') },
  { key: 'WEBHOOK_RECOVERED', label: '누락 복구로 메운 웹훅', format: count('건') },
  { key: 'INBOX_FAILED', label: '다시 시도 중인 웹훅 (FAILED)', format: count('건') },
  { key: 'INBOX_DEAD', label: '그만둔 웹훅 (DEAD)', format: count('건') },
  { key: 'IDENTIFICATION_FAILURE_RATIO', label: '문제 식별 실패율', format: percent, detail: outOf('push로 받은 풀이', '건') },
  { key: 'JUDGMENT_RUN_MAX', label: '판정 배치 최대 시간', format: millis, detail: samples('판정한 배치') },
  { key: 'JUDGED_DAYS', label: '판정한 스터디 일', format: count('일') },
  { key: 'CAUGHT_UP_DAYS', label: '따라잡은 날', format: count('일'), detail: () => '밀려서 한 번에 이어 판정한 날' },
  { key: 'NOTIFICATION_SUCCESS_RATIO', label: '알림 발송 성공률', format: percent, detail: outOf('보냈거나 실패한 알림', '건') },
  {
    key: 'NOTIFICATION_NO_SUBSCRIPTION',
    label: '구독이 없어 못 보낸 알림',
    format: count('건'),
    detail: () => '발송 성공률의 실패에 들어 있어요',
  },
  { key: 'SUBSCRIPTIONS_REMOVED', label: '만료돼 지운 푸시 구독', format: count('개') },
  { key: 'TODAY_API_P95', label: '오늘 현황 API p95', format: millis, detail: samples('요청') },
  { key: 'TODAY_API_QUERIES_MAX', label: '오늘 현황 API 최대 쿼리 수', format: count('번'), detail: samples('요청') },
];

function MetricSection({ id, title, rows, metrics }: { id: string; title: string; rows: Row[]; metrics: Map<MetricKey, Metric> }) {
  return (
    <section className="stack" aria-labelledby={id}>
      <h2 id={id}>{title}</h2>
      <dl className="metric-list">
        {rows.map((row) => {
          const metric = metrics.get(row.key);
          const detail = metric === undefined ? null : row.detail?.(metric);
          return (
            <div key={row.key} className="metric">
              <dt>{row.label}</dt>
              <dd className={metric?.value == null ? 'metric-value metric-none' : 'metric-value'}>
                {metric?.value == null ? missing(metric) : row.format(metric.value)}
              </dd>
              {detail == null ? null : <dd className="metric-detail">{detail}</dd>}
            </div>
          );
        })}
      </dl>
    </section>
  );
}

/** 값이 없는 까닭. 0과 헷갈리지 않게 말로 보여 준다. */
function missing(metric: Metric | undefined): string {
  if (metric?.key === 'OWNER_SHARE_RATIO' && metric.denominator != null && metric.denominator > 0) {
    // 공유 유도는 보냈지만 카카오톡 공유 결과를 아직 재지 않은 주다 (10.3, S29)
    return '측정할 수 없음';
  }
  return metric?.denominator == null ? '기록 없음' : '대상 없음';
}

const STEP_LABELS: Record<Step['step'], string> = {
  INVITATION_OPENED: '초대 링크 열기',
  LOGGED_IN: 'GitHub 로그인',
  JOINED: '스터디 가입',
  REPO_LINKED: 'GitHub 연결',
  FIRST_AUTO_SOLVE: '첫 자동 인증',
  PUSH_ALLOWED: '알림 허용',
  RETAINED_7_DAYS: '7일 유지',
};

/** 앞 단계의 이름과 단위. 견줄 앞 단계가 0이면 보여 줄 말도 여기 둔다. */
const STEP_BASES: Record<Step['step'], { name: string; unit: string; none: string }> = {
  INVITATION_OPENED: { name: '', unit: '번', none: '로그인하지 않고 미리보기를 연 횟수' },
  LOGGED_IN: { name: '초대 링크를 연', unit: '번', none: '초대 링크를 연 기록이 없어요' },
  JOINED: { name: '로그인', unit: '명', none: '로그인한 사람이 없어요' },
  REPO_LINKED: { name: '가입', unit: '명', none: '가입한 사람이 없어요' },
  FIRST_AUTO_SOLVE: { name: '연결', unit: '명', none: '연결한 사람이 없어요' },
  PUSH_ALLOWED: { name: '가입', unit: '명', none: '가입한 사람이 없어요' },
  RETAINED_7_DAYS: { name: '가입한 지 7일이 지난', unit: '명', none: '가입한 지 7일이 지난 사람이 없어요' },
};

function FunnelSection({ funnel, weekEnd }: { funnel: Schemas['Funnel']; weekEnd: string }) {
  return (
    <section className="stack" aria-labelledby="funnel">
      <h2 id="funnel">전환 깔때기</h2>
      <p className="muted">{formatStudyDay(weekEnd)}까지 쌓인 수예요. 단계마다 앞 단계에 든 사람 안에서만 세요.</p>
      <dl className="metric-list">
        {funnel.steps.map((step) => (
          <div key={step.step} className="metric">
            <dt>{STEP_LABELS[step.step]}</dt>
            <dd className="metric-value">{count(step.step === 'INVITATION_OPENED' ? '번' : '명')(step.count)}</dd>
            <dd className="metric-detail">{stepDetail(step, funnel.invitationOpensSince ?? null)}</dd>
          </div>
        ))}
      </dl>
      <p className="hint">
        초대 링크는 사람이 아니라 연 횟수라 한 사람이 여러 번 열면 여러 번 세요. 그래서 로그인 비율은 어림이에요. 탈퇴한 계정은
        모든 단계에서 빠져요. 푸시 구독이 모두 지워진 사람은 알림 허용에서 빠지고, 레포 연결은 끊어도 계속
        세요.
      </p>
    </section>
  );
}

function stepDetail(step: Step, opensSince: string | null): string {
  const base = STEP_BASES[step.step];
  if (step.base == null || step.ratio == null) {
    return base.none;
  }
  const since = step.step === 'LOGGED_IN' && opensSince !== null ? `${formatStudyDay(opensSince)}부터 로그인한 사람, ` : '';
  return `${since}${base.name} ${count(base.unit)(step.base)}의 ${percent(step.ratio)}`;
}

const NOTIFICATION_LABELS: Record<string, string> = {
  REMINDER: '마감 전 알림',
  SHARE_PROMPT: '공유 유도',
  RULE_CHANGED: '규칙 변경',
  DISCORD_STATUS: '디스코드 현황',
  DAILY_RESULT: '판정 결과',
  DISCORD_DISABLED: '디스코드 꺼짐',
  WEEKLY_SETTLEMENT: '주간 정산',
  APPEAL: '이의 알림',
  SEASON_CONTINUE: '이어가기 질문',
  SEASON_SUMMARY: '기수 요약',
};

const CHANNEL_LABELS: Record<string, string> = { WEB_PUSH: '웹 푸시', DISCORD: '디스코드' };

/** 실패한 알림 목록과 다시 보내기 (5.17, 사람이 정함 2026-12-23 "FAILED이고 만료 전만", "화면에 넣기"). 고른 주와 상관없이 최근 것부터 보인다. */
function FailedNotifications() {
  const queryClient = useQueryClient();
  const failed = useInfiniteQuery({
    queryKey: failedQueryKey,
    queryFn: async ({ pageParam }) =>
      unwrap(
        await api.GET('/admin/notifications', {
          params: { query: { status: 'FAILED', page: pageParam, size: FAILED_PAGE_SIZE } },
        }),
      ),
    initialPageParam: 0,
    getNextPageParam: (last) => ((last.page + 1) * last.size < last.totalElements ? last.page + 1 : undefined),
  });
  const retry = useMutation({
    mutationFn: async (id: number) =>
      unwrap(await api.POST('/admin/notifications/{id}/retry', { params: { path: { id } } })),
    // 실패해도 새로 받는다. 409면 그사이 상태가 바뀐 것이다
    onSettled: () => queryClient.invalidateQueries({ queryKey: failedQueryKey }),
  });
  // 되돌리는 사이 목록의 쪽이 밀리면 같은 알림이 두 쪽에 올 수 있다
  const items = [...new Map(failed.data?.pages.flatMap((page) => page.items).map((item) => [item.id, item])).values()];
  return (
    <section className="stack" aria-labelledby="failed-notifications">
      <h2 id="failed-notifications">실패한 알림</h2>
      {retry.isSuccess ? (
        <p className="notice notice-good" role="status">
          발송 대기로 되돌렸어요. 곧 다시 보내요.
        </p>
      ) : null}
      {retry.isError ? (
        <ErrorNotice error={retry.error} fallback="다시 보내지 못했어요. 목록에 남아 있으면 다시 눌러 주세요." />
      ) : null}
      {/* 되돌린 것이 마지막이라 목록이 비어도 "곧 다시 보내요" 옆에 남긴다 */}
      {items.length > 0 || retry.isSuccess ? (
        <p className="hint">
          받는 사람이 방해 금지 시간이면 그 시간이 끝난 뒤에 보내요. 그때 만료됐으면 보내지 않아요.
        </p>
      ) : null}
      {failed.isPending ? (
        <Loading />
      ) : failed.isLoadingError ? (
        <ErrorNotice error={failed.error} fallback="실패한 알림을 불러오지 못했어요. 잠시 뒤 다시 열어 주세요." />
      ) : items.length === 0 ? (
        <p className="muted">실패한 알림이 없어요.</p>
      ) : (
        <>
          <ul className="commit-list">
            {items.map((item) => (
              <FailedItem
                key={item.id}
                item={item}
                now={failed.dataUpdatedAt}
                disabled={retry.isPending}
                onRetry={() => {
                  retry.mutate(item.id);
                }}
              />
            ))}
          </ul>
          {failed.hasNextPage ? (
            <div className="more">
              <button
                type="button"
                className="button button-quiet"
                onClick={() => {
                  void failed.fetchNextPage();
                }}
                disabled={failed.isFetchingNextPage}
              >
                더 보기
              </button>
            </div>
          ) : null}
        </>
      )}
    </section>
  );
}

function FailedItem({ item, now, disabled, onRetry }: { item: FailedNotification; now: number; disabled: boolean; onRetry: () => void }) {
  const expired = item.expiresAt != null && Date.parse(item.expiresAt) <= now;
  return (
    <li className="commit">
      <div className="commit-head">
        <span className="commit-title">{NOTIFICATION_LABELS[item.type] ?? item.type}</span>
        <span className="muted">
          {CHANNEL_LABELS[item.channel] ?? item.channel} · 스터디 {String(item.studyId)}
        </span>
      </div>
      <p className="failed-facts">
        {item.createdAt == null ? null : <span>{formatInstant(item.createdAt, 'Asia/Seoul')}</span>}
        <span>{item.lastError ?? '까닭 없음'}</span>
        <span>{count('번')(item.attempts)} 시도</span>
      </p>
      {expired ? (
        <p className="muted">만료돼 다시 보낼 수 없어요</p>
      ) : (
        <div className="actions">
          <button type="button" className="button button-quiet" onClick={onRetry} disabled={disabled}>
            다시 보내기
          </button>
        </div>
      )}
    </li>
  );
}
