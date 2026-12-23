import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { meQueryKey } from '../auth/useMe';
import { me, myToday, study, studyPage } from '../test/fixtures';
import { installFakeApi, json, loggedOut, problem } from '../test/fakeApi';
import { renderRoute } from '../test/render';

describe('내 스터디 (화면 2)', () => {
  it('S16: 로그인했으면 홈에 내 스터디 목록이 보인다', async () => {
    installFakeApi({
      'GET /api/me': me,
      'GET /api/studies': studyPage([study(1, '알고리즘 아침반'), study(2, '혼자 풀기', { mode: 'SOLO', myRole: 'OWNER' })]),
    });

    renderRoute('/');

    expect(await screen.findByRole('heading', { name: '내 스터디' })).toBeTruthy();
    expect(await screen.findByText('알고리즘 아침반')).toBeTruthy();
    expect(screen.getByText('혼자 풀기')).toBeTruthy();
    expect(screen.queryByRole('link', { name: 'GitHub로 로그인' })).toBeNull();
  });

  it('S16: 스터디 카드를 누르면 그 스터디의 오늘 현황 화면 경로로 간다 (product.md 2.6 화면 경로)', async () => {
    installFakeApi({
      'GET /api/me': me,
      'GET /api/studies': studyPage([study(1, '알고리즘 아침반')]),
    });

    renderRoute('/');

    const card = await screen.findByRole('link', { name: /알고리즘 아침반/ });
    expect(card.getAttribute('href')).toBe('/studies/1/today');
  });

  it('S16: 스터디가 없으면 만들기와 초대 링크 안내가 보인다', async () => {
    installFakeApi({ 'GET /api/me': me, 'GET /api/studies': studyPage([]) });

    renderRoute('/');

    expect(await screen.findByText(/아직 가입한 스터디가 없어요/)).toBeTruthy();
    expect(screen.getByRole('link', { name: '스터디 만들기' }).getAttribute('href')).toBe('/studies/new');
  });

  it('S16: 카드에 오늘 내 상태가 보인다. 판정 전이면 상태, 센 수/하루 목표, 마감을 보여 준다', async () => {
    installFakeApi({
      'GET /api/me': me,
      'GET /api/studies': studyPage([
        study(1, '알고리즘 아침반', { today: myToday({ status: 'REMAINING', solvedCount: 1 }) }),
      ]),
    });

    renderRoute('/');

    const card = await screen.findByRole('link', { name: /알고리즘 아침반/ });
    expect(await within(card).findByText('남음')).toBeTruthy();
    expect(within(card).getByText('1/2문제')).toBeTruthy();
    // 마감은 그날이 끝나는 시각(endsAt)을 스터디 날짜(11월 30일)의 0시부터 세어 보여 준다 (product.md 2.6 마감 표기,
    // 사람이 정함 2026-12-12 "24:00으로 통일"). 기본 픽스처의 마감은 한국 시간 12월 1일 오전 4시라 28:00이다
    expect(within(card).getByText(/마감 28:00/)).toBeTruthy();
  });

  it('S16: 마감은 스터디 시간대에서 그 스터디 일 날짜의 0시부터 센 시각으로 보여 준다 (product.md 2.6 마감 표기, 사람이 정함 2026-12-12 "24:00으로 통일")', async () => {
    installFakeApi({
      'GET /api/me': me,
      'GET /api/studies': studyPage([
        study(1, '알고리즘 아침반', { today: myToday({ studyDay: '2026-12-12', endsAt: '2026-12-12T15:00:00Z' }) }),
        // 하루 기준 시각이 새벽 2시면 마감은 26:00이다
        study(2, '새벽 스터디', { today: myToday({ studyDay: '2026-12-12', endsAt: '2026-12-12T17:00:00Z' }) }),
      ]),
    });

    renderRoute('/');

    const midnight = await screen.findByRole('link', { name: /알고리즘 아침반/ });
    expect(within(midnight).getByText('마감 24:00')).toBeTruthy();
    // 한국 시간 스터디는 카드마다 시간대를 덧붙이지 않는다
    expect(within(midnight).queryByText(/기준이에요/)).toBeNull();
    expect(within(screen.getByRole('link', { name: /새벽 스터디/ })).getByText('마감 26:00')).toBeTruthy();
  });

  it('S16: 스터디 시간대가 한국 시간이 아니면 그 시간대로 센 마감과 시간대를 함께 보여 준다 (목록 timezone, 화면 6과 같은 안내)', async () => {
    installFakeApi({
      'GET /api/me': me,
      'GET /api/studies': studyPage([
        // 뉴욕(12월은 UTC-5)의 12월 12일 자정 마감은 UTC 12월 13일 05:00이다. 테스트는 Asia/Seoul로 돈다 (vite.config.ts)
        study(1, '뉴욕 스터디', {
          timezone: 'America/New_York',
          today: myToday({ studyDay: '2026-12-12', endsAt: '2026-12-13T05:00:00Z' }),
        }),
      ]),
    });

    renderRoute('/');

    const card = await screen.findByRole('link', { name: /뉴욕 스터디/ });
    expect(within(card).getByText('마감 24:00')).toBeTruthy();
    expect(within(card).getByText('시각은 America/New_York 기준이에요.')).toBeTruthy();
  });

  it('S16: 판정된 날이면 결과를 상태보다 먼저 보여 준다', async () => {
    installFakeApi({
      'GET /api/me': me,
      'GET /api/studies': studyPage([
        study(1, '알고리즘 아침반', { today: myToday({ status: 'REMAINING', solvedCount: 1, result: 'FAIL' }) }),
      ]),
    });

    renderRoute('/');

    const card = await screen.findByRole('link', { name: /알고리즘 아침반/ });
    expect(await within(card).findByText('실패')).toBeTruthy();
    expect(within(card).queryByText('남음')).toBeNull();
  });

  it('S16: 면제권을 쓴 날과 쉬는 날은 면제로 보여 준다', async () => {
    installFakeApi({
      'GET /api/me': me,
      'GET /api/studies': studyPage([
        study(1, '면제권 쓴 스터디', { today: myToday({ status: 'EXEMPT', exemptReason: 'TICKET' }) }),
        study(2, '쉬는 날 스터디', { today: myToday({ status: 'EXEMPT', exemptReason: 'REST_DAY' }) }),
      ]),
    });

    renderRoute('/');

    expect(await within(await screen.findByRole('link', { name: /면제권 쓴 스터디/ })).findByText('면제권 사용')).toBeTruthy();
    expect(await within(screen.getByRole('link', { name: /쉬는 날 스터디/ })).findByText('쉬는 날')).toBeTruthy();
  });

  it('S16: 오늘 내 상태는 목록 응답만으로 그리고, 스터디마다 오늘 현황을 따로 부르지 않는다 (api.md 4.4 목록의 today)', async () => {
    const fake = installFakeApi({
      'GET /api/me': me,
      'GET /api/studies': studyPage([study(1, '첫 스터디'), study(2, '두 번째 스터디')]),
    });

    renderRoute('/');

    expect(await within(await screen.findByRole('link', { name: /두 번째 스터디/ })).findByText('남음')).toBeTruthy();
    const todayRequests = fake.requests.filter((request) => new URL(request.url).pathname.endsWith('/today'));
    expect(todayRequests).toEqual([]);
  });

  it('S16: 다음 페이지가 있으면 더 보기로 이어 불러온다 (목록 API는 페이지네이션, api.md 4.4)', async () => {
    const fake = installFakeApi({
      'GET /api/me': me,
      'GET /api/studies': (request: Request) =>
        new URL(request.url).searchParams.get('page') === '1'
          ? json(studyPage([study(2, '두 번째 페이지 스터디')], 1, 2))
          : json(studyPage([study(1, '첫 페이지 스터디')], 0, 2)),
    });

    renderRoute('/');

    fireEvent.click(await screen.findByRole('button', { name: '더 보기' }));

    expect(await screen.findByText('두 번째 페이지 스터디')).toBeTruthy();
    expect(screen.getByText('첫 페이지 스터디')).toBeTruthy();
    expect(screen.queryByRole('button', { name: '더 보기' })).toBeNull();
    const listRequests = fake.requests.filter((request) => new URL(request.url).pathname === '/api/studies');
    expect(listRequests.map((request) => new URL(request.url).searchParams.get('size'))).toEqual(['20', '20']);
  });

  it('S16: 다음 페이지를 불러오지 못해도 이미 보인 목록은 남기고, 더 보기 옆에 안내를 보여 준다', async () => {
    installFakeApi({
      'GET /api/me': me,
      'GET /api/studies': (request: Request) =>
        new URL(request.url).searchParams.get('page') === '1'
          ? problem(500, '서버 오류')
          : json(studyPage([study(1, '첫 페이지 스터디')], 0, 2)),
    });

    renderRoute('/');

    fireEvent.click(await screen.findByRole('button', { name: '더 보기' }));

    expect((await screen.findByRole('alert')).textContent).toContain('더 불러오지 못했어요');
    expect(screen.getByText('첫 페이지 스터디')).toBeTruthy();
    expect(screen.getByRole('button', { name: '더 보기' })).toBeTruthy();
  });

  it('S16: 로그아웃 전에 시작한 내 정보 조회가 로그아웃 뒤에 도착해도 로그인한 상태로 돌아가지 않는다', async () => {
    let meCalls = 0;
    let releaseLateMe: (() => void) | undefined;
    installFakeApi({
      'GET /api/me': () => {
        meCalls += 1;
        if (meCalls === 1) {
          return json(me);
        }
        // 두 번째 조회(로그아웃 전에 시작)는 로그아웃이 끝난 뒤에 로그인 상태로 답한다
        return new Promise<Response>((resolve) => {
          releaseLateMe = () => {
            resolve(json(me));
          };
        });
      },
      'GET /api/studies': studyPage([]),
      'POST /logout': () => new Response(null, { status: 204 }),
    });

    const { queryClient } = renderRoute('/');
    await screen.findByText('octo-member');

    void queryClient.invalidateQueries({ queryKey: ['me'] });
    await waitFor(() => {
      expect(releaseLateMe).toBeDefined();
    });
    fireEvent.click(screen.getByRole('button', { name: '로그아웃' }));
    await screen.findByRole('link', { name: 'GitHub로 로그인' });

    releaseLateMe?.();
    await new Promise((resolve) => setTimeout(resolve, 50));

    expect(screen.getByRole('link', { name: 'GitHub로 로그인' })).toBeTruthy();
    expect(screen.queryByText('octo-member')).toBeNull();
    expect(queryClient.getQueryData(['me'])).toBeNull();
  });

  it('S16: 로그아웃하면 CSRF 헤더를 붙여 POST /logout을 보내고 랜딩으로 돌아간다', async () => {
    document.cookie = 'XSRF-TOKEN=token-789; path=/';
    let loggedIn = true;
    const fake = installFakeApi({
      'GET /api/me': () => (loggedIn ? json(me) : loggedOut()),
      'GET /api/studies': studyPage([]),
      'POST /logout': () => {
        loggedIn = false;
        return new Response(null, { status: 204 });
      },
    });

    renderRoute('/');

    fireEvent.click(await screen.findByRole('button', { name: '로그아웃' }));

    expect(await screen.findByRole('link', { name: 'GitHub로 로그인' })).toBeTruthy();
    const logout = fake.requests.find((request) => new URL(request.url).pathname === '/logout');
    expect(logout?.method).toBe('POST');
    expect(logout?.headers.get('X-XSRF-TOKEN')).toBe('token-789');
  });

  it('S16: 머리글에 로그인한 GitHub 이름이 보인다', async () => {
    installFakeApi({ 'GET /api/me': me, 'GET /api/studies': studyPage([]) });

    renderRoute('/');

    expect(await screen.findByText('octo-member')).toBeTruthy();
  });

  it('S16: 홈에서 로그인 정보를 불러오지 못하면(503) 서버 안내와 다시 시도를 보여 주고, 다시 시도가 되면 내 스터디를 보여 준다 (PR #65 리뷰)', async () => {
    let fail = true;
    installFakeApi({
      'GET /api/me': () => (fail ? problem(503, '잠시 서비스를 쓸 수 없어요. 잠시 뒤 다시 시도해 주세요.') : json(me)),
      'GET /api/studies': studyPage([study(1, '알고리즘 아침반')]),
    });

    renderRoute('/');

    const main = await screen.findByRole('main');
    expect((await within(main).findByRole('alert')).textContent).toBe('잠시 서비스를 쓸 수 없어요. 잠시 뒤 다시 시도해 주세요.');
    fail = false;
    fireEvent.click(within(main).getByRole('button', { name: '다시 시도' }));

    expect(await screen.findByText('알고리즘 아침반')).toBeTruthy();
  });

  it('S16: 내 스터디를 연 뒤 로그인 정보를 다시 불러오다 실패해도(503) 내 스터디를 그대로 보여 준다 (PR #65 리뷰)', async () => {
    let fail = false;
    installFakeApi({
      'GET /api/me': () => (fail ? problem(503, '잠시 서비스를 쓸 수 없어요. 잠시 뒤 다시 시도해 주세요.') : json(me)),
      'GET /api/studies': studyPage([study(1, '알고리즘 아침반')]),
    });

    const { queryClient } = renderRoute('/');
    expect(await screen.findByText('알고리즘 아침반')).toBeTruthy();
    fail = true;
    act(() => {
      void queryClient.refetchQueries({ queryKey: meQueryKey });
    });
    await waitFor(() => {
      expect(queryClient.getQueryState(meQueryKey)?.status).toBe('error');
    });
    await act(() => new Promise((resolve) => setTimeout(resolve, 50)));

    expect(screen.getByText('알고리즘 아침반')).toBeTruthy();
    expect(screen.queryByRole('alert')).toBeNull();
  });

  it('S16: 로그인하지 않은 것을 확인한 뒤 다시 조회만 실패하면(503) 랜딩을 그대로 보여 준다 (PR #65 리뷰)', async () => {
    let fail = false;
    installFakeApi({
      'GET /api/me': () => (fail ? problem(503, '잠시 서비스를 쓸 수 없어요. 잠시 뒤 다시 시도해 주세요.') : loggedOut()),
    });

    const { queryClient } = renderRoute('/');
    expect(await screen.findByRole('link', { name: 'GitHub로 로그인' })).toBeTruthy();
    fail = true;
    act(() => {
      void queryClient.refetchQueries({ queryKey: meQueryKey });
    });
    await waitFor(() => {
      expect(queryClient.getQueryState(meQueryKey)?.status).toBe('error');
    });
    await act(() => new Promise((resolve) => setTimeout(resolve, 50)));

    expect(screen.getByRole('link', { name: 'GitHub로 로그인' })).toBeTruthy();
    expect(screen.queryByRole('alert')).toBeNull();
  });

  it('S26: 카드마다 내 지금 스트릭을 숫자로 보여 준다. 0일과 닫힌 스터디도 보인다 (product.md 2.3)', async () => {
    const { requests } = installFakeApi({
      'GET /api/me': me,
      'GET /api/studies': studyPage([
        study(1, '이어 온 스터디', { currentStreak: 12 }),
        study(2, '끊긴 스터디', { currentStreak: 0 }),
        study(3, '닫힌 스터디', { currentStreak: 3, closingDay: '2026-11-29', today: myToday({ status: 'NOT_JUDGED' }) }),
      ]),
    });

    renderRoute('/');

    expect(within(await screen.findByRole('link', { name: /이어 온 스터디/ })).getByText('연속 12일')).toBeTruthy();
    expect(within(screen.getByRole('link', { name: /끊긴 스터디/ })).getByText('연속 0일')).toBeTruthy();
    expect(within(screen.getByRole('link', { name: /닫힌 스터디/ })).getByText('연속 3일')).toBeTruthy();
    expect(requests.some((request) => request.url.includes('/stats'))).toBe(false);
  });

  it('S23: 닫는 중인 스터디는 오늘 상태와 함께 오늘까지라고, 닫힌 스터디는 닫힌 날을 보여 준다', async () => {
    installFakeApi({
      'GET /api/me': me,
      'GET /api/studies': studyPage([
        study(1, '오늘 닫는 스터디', { closingDay: '2026-11-30' }),
        study(2, '닫힌 스터디', { closingDay: '2026-11-29', today: myToday({ status: 'NOT_JUDGED' }) }),
      ]),
    });

    renderRoute('/');

    const closing = within(await screen.findByRole('link', { name: /오늘 닫는 스터디/ }));
    expect(closing.getByText('오늘까지')).toBeTruthy();
    expect(closing.getByText('남음')).toBeTruthy();
    const closed = within(screen.getByRole('link', { name: /^닫힌 스터디/ }));
    expect(closed.getByText('닫힘')).toBeTruthy();
    expect(closed.getByText('11월 29일에 닫힌 스터디예요.')).toBeTruthy();
    expect(closed.queryByText('판정하지 않는 날')).toBeNull();
  });
});
