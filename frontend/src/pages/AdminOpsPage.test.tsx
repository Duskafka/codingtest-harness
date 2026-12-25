import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, describe, expect, it } from 'vitest';
import type { Schemas } from '../api/client';
import { CSRF_COOKIE, CSRF_HEADER } from '../api/client';
import { me } from '../test/fixtures';
import { installFakeApi, json, loggedOut, problem } from '../test/fakeApi';
import { renderRoute } from '../test/render';

type Metric = Schemas['OpsMetric'];

const METRICS = 'GET /admin/metrics';
const LIST = 'GET /admin/notifications';
const RETRY = 'POST /admin/notifications/31/retry';
/** 만료되지 않은 알림. 화면은 목록을 받은 시각(브라우저 시계)과 견준다. */
const FUTURE = '2099-01-01T00:00:00Z';

const KEYS: Metric['key'][] = [
  'ACTIVE_STUDIES',
  'WEEKLY_ACTIVE_USERS',
  'AUTO_SOLVE_RATIO',
  'REMINDER_CONVERSION',
  'DAILY_SUCCESS_RATIO',
  'SEASON_COMPLETION',
  'SEASON_CONTINUATION',
  'OWNER_SHARE_RATIO',
  'SELF_REPORT_RATIO',
  'JUDGMENT_CORRECTION_RATIO',
  'WEBHOOK_DELAY_P95',
  'WEBHOOK_RECOVERED',
  'INBOX_FAILED',
  'INBOX_DEAD',
  'IDENTIFICATION_FAILURE_RATIO',
  'JUDGMENT_RUN_MAX',
  'JUDGED_DAYS',
  'CAUGHT_UP_DAYS',
  'NOTIFICATION_SUCCESS_RATIO',
  'NOTIFICATION_NO_SUBSCRIPTION',
  'SUBSCRIPTIONS_REMOVED',
  'TODAY_API_P95',
  'TODAY_API_QUERIES_MAX',
];

function metrics(
  values: Partial<Record<Metric['key'], Omit<Metric, 'key'>>> = {},
  overrides: Partial<Schemas['OpsMetricsResponse']> = {},
): Schemas['OpsMetricsResponse'] {
  return {
    weekStart: '2026-12-14',
    weekEnd: '2026-12-20',
    complete: true,
    metrics: KEYS.map((key) => ({ key, value: null, numerator: null, denominator: null, ...values[key] })),
    funnel: {
      invitationOpensSince: '2026-12-10',
      steps: [
        { step: 'INVITATION_OPENED', count: 40, base: null, ratio: null },
        { step: 'LOGGED_IN', count: 10, base: 40, ratio: 0.25 },
        { step: 'JOINED', count: 12, base: 16, ratio: 0.75 },
        { step: 'REPO_LINKED', count: 9, base: 12, ratio: 0.75 },
        { step: 'FIRST_AUTO_SOLVE', count: 8, base: 9, ratio: 8 / 9 },
        { step: 'PUSH_ALLOWED', count: 6, base: 12, ratio: 0.5 },
        { step: 'RETAINED_7_DAYS', count: 0, base: 0, ratio: null },
      ],
    },
    unsentAlerts: 0,
    ...overrides,
  };
}

function failed(id: number, overrides: Partial<Schemas['NotificationStatusItem']> = {}): Schemas['NotificationStatusItem'] {
  return {
    id,
    type: 'REMINDER',
    channel: 'WEB_PUSH',
    studyId: 5,
    userId: 7,
    studyDay: '2026-12-20',
    status: 'FAILED',
    attempts: 1,
    nextAttemptAt: '2026-12-20T13:00:00Z',
    sentAt: null,
    expiresAt: FUTURE,
    lastError: 'HTTP_400',
    createdAt: '2026-12-20T13:00:00Z',
    ...overrides,
  };
}

function failedPage(
  items: Schemas['NotificationStatusItem'][],
  page = 0,
  totalElements = items.length,
): Schemas['NotificationStatusPage'] {
  return {
    counts: { PENDING: 0, SENDING: 0, SENT: 0, FAILED: totalElements, SKIPPED: 0, EXPIRED: 0 },
    items,
    page,
    size: 20,
    totalElements,
  };
}

function adminApi(extra: Parameters<typeof installFakeApi>[0] = {}) {
  return installFakeApi({ 'GET /api/me': me, [METRICS]: metrics(), [LIST]: failedPage([]), ...extra });
}

async function row(name: string) {
  const term = await screen.findByText(name, { selector: 'dt' });
  return term.parentElement?.textContent ?? '';
}

function sent(requests: Request[], method: string, path: string) {
  return requests.filter((request) => request.method === method && new URL(request.url).pathname === path);
}

describe('운영 지표 (/admin/ops)', () => {
  afterEach(() => {
    document.cookie = `${CSRF_COOKIE}=; expires=Thu, 01 Jan 1970 00:00:00 GMT`;
  });

  it('S24: 끝난 마지막 주의 지표를 이름, 값, 분자와 분모로 보여 준다', async () => {
    const fake = adminApi({
      [METRICS]: metrics({
        ACTIVE_STUDIES: { value: 1234 },
        AUTO_SOLVE_RATIO: { value: 0.875, numerator: 7, denominator: 8 },
        WEBHOOK_DELAY_P95: { value: 1200, denominator: 100 },
        TODAY_API_P95: { value: 48, denominator: 200 },
        NOTIFICATION_SUCCESS_RATIO: { value: 0.6, numerator: 3, denominator: 5 },
        NOTIFICATION_NO_SUBSCRIPTION: { value: 1 },
      }),
    });

    renderRoute('/admin/ops');

    expect(await screen.findByRole('heading', { name: '운영 지표' })).toBeTruthy();
    expect(await screen.findByText('12월 14일 ~ 12월 20일')).toBeTruthy();
    expect(await row('활성 스터디')).toContain('1,234');
    expect(await row('자동 인증 비율')).toMatch(/87\.5%.*8건 중 7건/);
    expect(await row('웹훅 처리 지연 p95')).toContain('1.2초');
    expect(await row('오늘 현황 API p95')).toContain('48ms');
    expect(await row('알림 발송 성공률')).toContain('60%');
    expect(await row('구독이 없어 못 보낸 알림')).toContain('1');
    // 주를 정하지 않으면 서버가 정한다
    expect(new URL(sent(fake.requests, 'GET', '/admin/metrics')[0]?.url ?? '').search).toBe('');
  });

  it('S27: 다음 기수 이어가기율을 질문받은 사람 수와 함께 보여 준다', async () => {
    adminApi({ [METRICS]: metrics({ SEASON_CONTINUATION: { value: 2 / 3, numerator: 2, denominator: 3 } }) });

    renderRoute('/admin/ops');

    expect(await row('다음 기수 이어가기율')).toMatch(/66\.7%.*3명 중 2명/);
  });

  it('S24: 값이 없는 까닭을 0과 다르게 보여 준다 (기록 없음, 대상 없음, 측정할 수 없음)', async () => {
    adminApi({
      [METRICS]: metrics({
        DAILY_SUCCESS_RATIO: { value: null, numerator: 0, denominator: 0 },
        WEBHOOK_DELAY_P95: { value: null, denominator: 0 },
        WEBHOOK_RECOVERED: { value: 0 },
        OWNER_SHARE_RATIO: { value: null, denominator: 4 },
      }),
    });

    renderRoute('/admin/ops');

    expect(await row('일일 성공률')).toContain('대상 없음');
    expect(await row('웹훅 처리 지연 p95')).toContain('대상 없음');
    expect(await row('누락 복구로 메운 웹훅')).toContain('0');
    expect(await row('판정 배치 최대 시간')).toContain('기록 없음');
    expect(await row('방장 공유율')).toMatch(/측정할 수 없음.*공유 유도를 받은 날 4일/);
  });

  it('S29: 방장 공유율을 공유 유도를 받은 날 가운데 며칠인지와 함께 보여 준다', async () => {
    adminApi({ [METRICS]: metrics({ OWNER_SHARE_RATIO: { value: 0.75, numerator: 3, denominator: 4 } }) });

    renderRoute('/admin/ops');

    expect(await row('방장 공유율')).toBe('방장 공유율75%공유 유도를 받은 날 4일 중 3일');
  });

  it('S29: 재기 시작한 뒤 아무도 공유하지 않은 주의 방장 공유율은 0%다', async () => {
    adminApi({ [METRICS]: metrics({ OWNER_SHARE_RATIO: { value: 0, numerator: 0, denominator: 2 } }) });

    renderRoute('/admin/ops');

    expect(await row('방장 공유율')).toBe('방장 공유율0%공유 유도를 받은 날 2일 중 0일');
  });

  it.each([
    ['공유 결과를 아직 재지 않은 주', { value: null, numerator: null, denominator: 4 }, '측정할 수 없음', '공유 유도를 받은 날 4일'],
    ['재지 않았고 공유 유도도 없던 주', { value: null, numerator: null, denominator: 0 }, '대상 없음', '공유 유도를 받은 날 0일'],
    ['재기 시작했고 공유 유도가 없던 주', { value: null, numerator: 0, denominator: 0 }, '대상 없음', '공유 유도를 받은 날 0일 중 0일'],
    ['알림 기록을 지운 주', { value: null, numerator: null, denominator: null }, '기록 없음', ''],
  ])('S29: 값이 없는 까닭: %s', async (_week, metric, value, detail) => {
    adminApi({ [METRICS]: metrics({ OWNER_SHARE_RATIO: metric }) });

    renderRoute('/admin/ops');

    expect(await row('방장 공유율')).toBe(`방장 공유율${value}${detail}`);
  });

  it('S24: 이전 주와 다음 주로 넘긴다. 주소에 주가 남고, 끝나지 않은 주에서는 다음 주로 가지 않는다', async () => {
    const fake = adminApi({
      [METRICS]: (request) => {
        const week = new URL(request.url).searchParams.get('week');
        return json(
          week === '2026-12-07'
            ? metrics({}, { weekStart: '2026-12-07', weekEnd: '2026-12-13' })
            : week === '2026-12-21'
              ? metrics({}, { weekStart: '2026-12-21', weekEnd: '2026-12-27', complete: false })
              : metrics(),
        );
      },
    });
    const { router } = renderRoute('/admin/ops');

    fireEvent.click(await screen.findByRole('link', { name: '이전 주' }));

    expect(await screen.findByText('12월 7일 ~ 12월 13일')).toBeTruthy();
    expect(router.state.location.search).toBe('?week=2026-12-07');

    fireEvent.click(screen.getByRole('link', { name: '다음 주' }));
    expect(await screen.findByText('12월 14일 ~ 12월 20일')).toBeTruthy();
    fireEvent.click(screen.getByRole('link', { name: '다음 주' }));

    expect(await screen.findByText('12월 21일 ~ 12월 27일')).toBeTruthy();
    expect(screen.getByText('아직 끝나지 않은 주예요. 지금까지의 값이에요.')).toBeTruthy();
    expect(screen.queryByRole('link', { name: '다음 주' })).toBeNull();
    expect(sent(fake.requests, 'GET', '/admin/metrics').map((request) => new URL(request.url).search)).toEqual([
      '',
      '?week=2026-12-07',
      '?week=2026-12-14',
      '?week=2026-12-21',
    ]);
  });

  it('S24: 깔때기는 단계마다 견주는 수와 비율을 보여 주고 한계를 적는다', async () => {
    adminApi();

    renderRoute('/admin/ops');

    expect(await row('초대 링크 열기')).toContain('40번');
    expect(await row('GitHub 로그인')).toMatch(/10명.*12월 10일부터.*연 40번의 25%/);
    expect(await row('스터디 가입')).toMatch(/12명.*로그인 16명의 75%/);
    expect(await row('첫 자동 인증')).toMatch(/8명.*연결 9명의 88\.9%/);
    expect(await row('알림 허용')).toMatch(/6명.*가입 12명의 50%/);
    expect(await row('7일 유지')).toMatch(/0명.*가입한 지 7일이 지난 사람이 없어요/);
    expect(screen.getByText(/탈퇴한 계정은 모든 단계에서 빠져요/)).toBeTruthy();
    expect(
      screen.getByText(/푸시 구독이 모두 지워진 사람은 알림 허용에서 빠지고, 레포 연결은 끊어도 계속 세요/),
    ).toBeTruthy();
  });

  it('S24: 운영 채널로 보내지 못한 알림이 있으면 알린다', async () => {
    adminApi({ [METRICS]: metrics({}, { unsentAlerts: 3 }) });

    renderRoute('/admin/ops');

    expect(await screen.findByText(/운영 채널로 보내지 못한 알림이 3건 있어요/)).toBeTruthy();
  });

  it('T19·S24: 관리자가 아니면(403) 지표 대신 관리자만 볼 수 있다고 알리고, 알림 목록을 부르지 않는다', async () => {
    const fake = adminApi({ [METRICS]: () => problem(403, '권한이 없어요.') });

    renderRoute('/admin/ops');

    expect(await screen.findByText('관리자만 볼 수 있어요.')).toBeTruthy();
    expect(screen.queryByRole('heading', { name: '실패한 알림' })).toBeNull();
    expect(sent(fake.requests, 'GET', '/admin/notifications')).toHaveLength(0);
  });

  it('S24: 로그인하지 않았으면 로그인 안내를 보여 주고 지표를 부르지 않는다', async () => {
    const fake = adminApi({ 'GET /api/me': loggedOut });

    renderRoute('/admin/ops');

    expect(await screen.findByRole('link', { name: 'GitHub로 로그인' })).toBeTruthy();
    expect(sent(fake.requests, 'GET', '/admin/metrics')).toHaveLength(0);
  });

  it('S24: 주소의 주가 틀리면(400) 서버 안내와 끝난 마지막 주로 돌아가는 길을 보여 준다', async () => {
    adminApi({
      [METRICS]: (request) =>
        new URL(request.url).searchParams.has('week') ? problem(400, 'week는 월요일 날짜여야 해요.') : json(metrics()),
    });

    renderRoute('/admin/ops?week=2026-12-15');

    expect((await screen.findByRole('alert')).textContent).toBe('week는 월요일 날짜여야 해요.');
    fireEvent.click(screen.getByRole('link', { name: '끝난 마지막 주 보기' }));
    expect(await screen.findByText('12월 14일 ~ 12월 20일')).toBeTruthy();
  });

  describe('실패한 알림', () => {
    it('S24: 실패한 알림을 보여 주고, 다시 보내면 CSRF 토큰을 붙여 되돌리고 목록을 새로 받는다', async () => {
      document.cookie = `${CSRF_COOKIE}=csrf-1`;
      let retried = false;
      const fake = adminApi({
        [LIST]: () => json(retried ? failedPage([]) : failedPage([failed(31)])),
        [RETRY]: () => {
          retried = true;
          return json(failed(31, { status: 'PENDING' }));
        },
      });
      renderRoute('/admin/ops');
      const section = within(await screen.findByRole('region', { name: '실패한 알림' }));
      const item = (await section.findByText('마감 전 알림')).closest('li')?.textContent ?? '';
      expect(item).toMatch(/웹 푸시/);
      expect(item).toMatch(/스터디 5/);
      expect(item).toMatch(/HTTP_400/);

      fireEvent.click(section.getByRole('button', { name: '다시 보내기' }));

      expect((await section.findByRole('status')).textContent).toBe('발송 대기로 되돌렸어요. 곧 다시 보내요.');
      expect(await section.findByText('실패한 알림이 없어요.')).toBeTruthy();
      const [post] = sent(fake.requests, 'POST', '/admin/notifications/31/retry');
      expect(post?.headers.get(CSRF_HEADER)).toBe('csrf-1');
      const list = sent(fake.requests, 'GET', '/admin/notifications')[0];
      expect(new URL(list?.url ?? '').searchParams.get('status')).toBe('FAILED');
    });

    it('S28: 다시 보내도 받는 사람의 방해 금지 시간이면 끝난 뒤에 가고, 그때 만료됐으면 가지 않는다고 알려 준다', async () => {
      const hint = '받는 사람이 방해 금지 시간이면 그 시간이 끝난 뒤에 보내요. 그때 만료됐으면 보내지 않아요.';
      let retried = false;
      adminApi({
        [LIST]: () => json(retried ? failedPage([]) : failedPage([failed(31)])),
        [RETRY]: () => {
          retried = true;
          return json(failed(31, { status: 'PENDING' }));
        },
      });
      renderRoute('/admin/ops');
      const section = within(await screen.findByRole('region', { name: '실패한 알림' }));
      expect(await section.findByText(hint)).toBeTruthy();

      fireEvent.click(section.getByRole('button', { name: '다시 보내기' }));

      // 하나뿐이던 알림을 되돌리면 목록이 비지만, "곧 다시 보내요" 옆에 안내가 남아야 한다
      expect(await section.findByText('실패한 알림이 없어요.')).toBeTruthy();
      expect(section.getByRole('status')).toBeTruthy();
      expect(section.getByText(hint)).toBeTruthy();
    });

    it('S24: 그사이 만료됐으면(409) 서버 안내를 보여 주고 목록을 새로 받는다', async () => {
      const fake = adminApi({
        [LIST]: failedPage([failed(31)]),
        [RETRY]: () => problem(409, '보낼 수 있는 시각이 지난 알림이라 다시 보낼 수 없어요.', 'NOTIFICATION_EXPIRED'),
      });
      renderRoute('/admin/ops');

      fireEvent.click(await screen.findByRole('button', { name: '다시 보내기' }));

      expect((await screen.findByRole('alert')).textContent).toBe('보낼 수 있는 시각이 지난 알림이라 다시 보낼 수 없어요.');
      await waitFor(() => {
        expect(sent(fake.requests, 'GET', '/admin/notifications')).toHaveLength(2);
      });
    });

    it('S27: 이어가기 질문과 기수 요약도 이름으로 보여 준다', async () => {
      adminApi({ [LIST]: failedPage([failed(31, { type: 'SEASON_CONTINUE' }), failed(32, { type: 'SEASON_SUMMARY', channel: 'DISCORD', userId: null })]) });

      renderRoute('/admin/ops');

      expect(await screen.findByText(/이어가기 질문/)).toBeTruthy();
      expect(screen.getByText(/^기수 요약/)).toBeTruthy();
    });

    it('S24: 만료된 알림에는 버튼 대신 까닭을 보여 준다', async () => {
      adminApi({ [LIST]: failedPage([failed(31, { expiresAt: '2020-01-01T00:00:00Z' })]) });

      renderRoute('/admin/ops');

      expect(await screen.findByText('만료돼 다시 보낼 수 없어요')).toBeTruthy();
      expect(screen.queryByRole('button', { name: '다시 보내기' })).toBeNull();
    });

    it('S24: 20건이 넘으면 더 보기로 이어 받는다', async () => {
      const first = Array.from({ length: 20 }, (_, index) => failed(100 - index));
      adminApi({
        [LIST]: (request) =>
          json(
            new URL(request.url).searchParams.get('page') === '1'
              ? failedPage([failed(1, { type: 'APPEAL' })], 1, 21)
              : failedPage(first, 0, 21),
          ),
      });
      renderRoute('/admin/ops');

      fireEvent.click(await screen.findByRole('button', { name: '더 보기' }));

      expect(await screen.findByText('이의 알림')).toBeTruthy();
      expect(screen.queryByRole('button', { name: '더 보기' })).toBeNull();
    });
  });
});
