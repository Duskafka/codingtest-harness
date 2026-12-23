import { act, fireEvent, screen, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { meQueryKey } from '../auth/useMe';
import { createQueryClient } from '../queryClient';
import { defaultRule, invitationPreview, me, study, studyPage } from '../test/fixtures';
import { installFakeApi, json, loggedOut, problem } from '../test/fakeApi';
import { renderRoute } from '../test/render';

const PENDING_KEY = 'studybot.pendingInvite';

afterEach(() => {
  sessionStorage.clear();
});

describe('초대 수락 (화면 4)', () => {
  it('S16: 초대 링크(/invite#토큰)를 열면 스터디 이름, 규칙 요약, 기수를 가입 전에 보여 준다 (2.6 화면 4, 5.1)', async () => {
    const fake = installFakeApi({ 'GET /api/me': loggedOut, 'GET /api/invitations/tok-1': invitationPreview() });

    renderRoute('/invite#tok-1');

    expect(await screen.findByRole('heading', { name: '알고리즘 아침반' })).toBeTruthy();
    expect(screen.getByText('하루 1문제')).toBeTruthy();
    expect(screen.getByText(/기준 시각 00:00/)).toBeTruthy();
    expect(screen.getByText(/유예 30분/)).toBeTruthy();
    expect(screen.getByText(/면제권 4개/)).toBeTruthy();
    expect(screen.getByText(/1기 12월 7일 ~ 1월 3일/)).toBeTruthy();
    // 토큰은 주소의 # 뒤에만 있고, 미리보기 요청 경로로만 보낸다
    expect(fake.requests.some((request) => new URL(request.url).pathname === '/api/invitations/tok-1')).toBe(true);
  });

  it('S24: 탭으로 돌아오거나 네트워크가 다시 붙어도 미리보기를 또 부르지 않는다 (서버가 초대 링크를 연 횟수로 센다)', async () => {
    const fake = installFakeApi({ 'GET /api/me': loggedOut, 'GET /api/invitations/tok-1': invitationPreview() });
    const previews = () =>
      fake.requests.filter((request) => new URL(request.url).pathname === '/api/invitations/tok-1').length;
    const { queryClient } = renderRoute('/invite#tok-1');
    expect(await screen.findByRole('heading', { name: '알고리즘 아침반' })).toBeTruthy();
    // 받은 지 오래된 것으로 만든다
    await queryClient.invalidateQueries({ refetchType: 'none' });
    const meBefore = fake.requests.length;

    await act(async () => {
      document.dispatchEvent(new Event('visibilitychange'));
      window.dispatchEvent(new Event('visibilitychange'));
      window.dispatchEvent(new Event('offline'));
      window.dispatchEvent(new Event('online'));
      await Promise.resolve();
    });

    // 다른 조회(내 정보)는 다시 받는다. 이 테스트가 탭 전환을 제대로 흉내 냈다는 확인이다
    await waitFor(() => {
      expect(fake.requests.length).toBeGreaterThan(meBefore);
    });
    expect(previews()).toBe(1);
  });

  it('S16: 예정된 규칙 변경이 있으면 적용 시작일과 함께 보여 준다', async () => {
    installFakeApi({
      'GET /api/me': loggedOut,
      'GET /api/invitations/tok-2': invitationPreview({
        upcomingRules: [{ effectiveFrom: '2026-12-21', rule: { ...defaultRule, dailyGoal: 2 } }],
      }),
    });

    renderRoute('/invite#tok-2');

    expect(await screen.findByText(/12월 21일부터/)).toBeTruthy();
    expect(screen.getByText('하루 2문제')).toBeTruthy();
  });

  it('S16: 로그인하지 않았으면 로그인 버튼을 누를 때 초대를 이 탭에 저장하고 로그인 주소로 간다', async () => {
    installFakeApi({ 'GET /api/me': loggedOut, 'GET /api/invitations/tok-3': invitationPreview() });

    renderRoute('/invite#tok-3');

    const login = await screen.findByRole('link', { name: 'GitHub로 로그인하고 가입하기' });
    expect(login.getAttribute('href')).toBe('/oauth2/authorization/github');
    login.addEventListener('click', (event) => {
      event.preventDefault();
    });
    fireEvent.click(login);

    expect(sessionStorage.getItem(PENDING_KEY)).toBe('tok-3');
  });

  it('S16: 로그인 정보를 불러오지 못하면(503) 미리보기는 보여 주고 로그인 버튼 대신 서버 안내와 다시 시도를 보여 준다 (PR #65 리뷰)', async () => {
    let fail = true;
    installFakeApi({
      'GET /api/me': () => (fail ? problem(503, '잠시 서비스를 쓸 수 없어요. 잠시 뒤 다시 시도해 주세요.') : json(me)),
      'GET /api/invitations/tok-me': invitationPreview(),
    });

    renderRoute('/invite#tok-me');

    expect(await screen.findByRole('heading', { name: '알고리즘 아침반' })).toBeTruthy();
    expect((await screen.findByRole('alert')).textContent).toBe('잠시 서비스를 쓸 수 없어요. 잠시 뒤 다시 시도해 주세요.');
    expect(screen.queryByRole('link', { name: 'GitHub로 로그인하고 가입하기' })).toBeNull();
    fail = false;
    fireEvent.click(screen.getByRole('button', { name: '다시 시도' }));

    expect(await screen.findByRole('button', { name: '가입하기' })).toBeTruthy();
  });

  it('S16: 로그인하지 않은 것을 확인한 뒤 다시 조회만 실패하면(503) 로그인 버튼을 그대로 보여 준다 (PR #65 리뷰)', async () => {
    let fail = false;
    installFakeApi({
      'GET /api/me': () => (fail ? problem(503, '잠시 서비스를 쓸 수 없어요. 잠시 뒤 다시 시도해 주세요.') : loggedOut()),
      'GET /api/invitations/tok-out': invitationPreview(),
    });

    const { queryClient } = renderRoute('/invite#tok-out');
    expect(await screen.findByRole('link', { name: 'GitHub로 로그인하고 가입하기' })).toBeTruthy();
    fail = true;
    act(() => {
      void queryClient.refetchQueries({ queryKey: meQueryKey });
    });
    await waitFor(() => {
      expect(queryClient.getQueryState(meQueryKey)?.status).toBe('error');
    });
    await act(() => new Promise((resolve) => setTimeout(resolve, 50)));

    expect(screen.getByRole('link', { name: 'GitHub로 로그인하고 가입하기' })).toBeTruthy();
    expect(screen.queryByRole('alert')).toBeNull();
  });

  it('S16: 로그인 뒤 홈으로 돌아오면 저장한 초대 화면으로 다시 가고, 저장한 값은 지운다', async () => {
    sessionStorage.setItem(PENDING_KEY, 'tok-4');
    installFakeApi({
      'GET /api/me': me,
      'GET /api/studies': studyPage([]),
      'GET /api/invitations/tok-4': invitationPreview(),
    });

    const { router } = renderRoute('/');

    expect(await screen.findByRole('heading', { name: '알고리즘 아침반' })).toBeTruthy();
    expect(router.state.location.pathname).toBe('/invite');
    expect(router.state.location.hash).toBe('#tok-4');
    expect(sessionStorage.getItem(PENDING_KEY)).toBeNull();
  });

  it('S16: 로그인했으면 가입하기를 누르면 가입하고, 가입 완료 화면에 판정 시작일과 GitHub 연결 안내를 보여 준다', async () => {
    document.cookie = 'XSRF-TOKEN=tok-csrf; path=/';
    const fake = installFakeApi({
      'GET /api/me': me,
      'GET /api/invitations/tok-5': invitationPreview(),
      'POST /api/invitations/tok-5/accept': () => json({ studyId: 21, myRole: 'MEMBER', judgedFrom: '2026-12-07' }),
    });

    renderRoute('/invite#tok-5');

    fireEvent.click(await screen.findByRole('button', { name: '가입하기' }));

    expect(await screen.findByRole('heading', { name: '가입했어요' })).toBeTruthy();
    expect(screen.getByText(/12월 7일부터 판정해요/)).toBeTruthy();
    expect(screen.getByRole('link', { name: '다음: GitHub 연결' }).getAttribute('href')).toBe('/github');
    expect(screen.getByRole('link', { name: '오늘 현황 보기' }).getAttribute('href')).toBe('/studies/21/today');
    const accept = fake.requests.find((request) => new URL(request.url).pathname === '/api/invitations/tok-5/accept');
    expect(accept?.headers.get('X-XSRF-TOKEN')).toBe('tok-csrf');
  });

  it('S16: 1기 시작 전에 가입하면 판정 시작일은 가입 다음 날이 아니라 1기 시작일이다 (R9, 사람이 정함 2026-12-06)', async () => {
    installFakeApi({
      'GET /api/me': me,
      'GET /api/invitations/tok-early': invitationPreview(),
      'POST /api/invitations/tok-early/accept': () => json({ studyId: 22, myRole: 'MEMBER', judgedFrom: '2026-12-03' }),
    });

    renderRoute('/invite#tok-early');

    fireEvent.click(await screen.findByRole('button', { name: '가입하기' }));

    expect(await screen.findByText(/12월 7일부터 판정해요/)).toBeTruthy();
    expect(screen.queryByText(/12월 3일부터/)).toBeNull();
  });

  it('S16: 가입한 뒤 미리보기를 다시 불러오다 초대가 다 쓰여 410이 나도 가입 완료 화면을 그대로 보여 준다', async () => {
    let previewCalls = 0;
    installFakeApi({
      'GET /api/me': me,
      'GET /api/invitations/tok-last': () => {
        previewCalls += 1;
        return previewCalls === 1 ? json(invitationPreview()) : problem(410, '사용 횟수를 다 쓴 초대예요.');
      },
      'POST /api/invitations/tok-last/accept': () => json({ studyId: 25, myRole: 'MEMBER', judgedFrom: '2026-12-03' }),
    });

    const { queryClient } = renderRoute('/invite#tok-last');

    fireEvent.click(await screen.findByRole('button', { name: '가입하기' }));
    await screen.findByRole('heading', { name: '가입했어요' });
    // 창 포커스 등으로 미리보기를 다시 불러오는 경우. 다시 그려질 때까지 기다린다
    await queryClient.refetchQueries({ queryKey: ['invitation', 'tok-last'] });
    await waitFor(() => {
      expect(queryClient.getQueryState(['invitation', 'tok-last'])?.status).toBe('error');
    });
    await new Promise((resolve) => setTimeout(resolve, 50));

    expect(previewCalls).toBe(2);
    expect(screen.getByRole('heading', { name: '가입했어요' })).toBeTruthy();
    expect(screen.getByText(/12월 7일부터 판정해요/)).toBeTruthy();
    expect(screen.queryByRole('alert')).toBeNull();
  });

  it('S16: 기수 중간에 가입하면 판정 시작일은 가입 다음 날이다', async () => {
    installFakeApi({
      'GET /api/me': me,
      'GET /api/invitations/tok-mid': invitationPreview(),
      'POST /api/invitations/tok-mid/accept': () => json({ studyId: 23, myRole: 'MEMBER', judgedFrom: '2026-12-15' }),
    });

    renderRoute('/invite#tok-mid');

    fireEvent.click(await screen.findByRole('button', { name: '가입하기' }));

    expect(await screen.findByText(/12월 15일부터 판정해요/)).toBeTruthy();
  });

  it('S16: 방장이 자기 초대 링크로 가입하면 이미 방장인 스터디라고 알린다 (수락은 멱등, 5.1)', async () => {
    installFakeApi({
      'GET /api/me': me,
      'GET /api/invitations/tok-owner': invitationPreview(),
      'POST /api/invitations/tok-owner/accept': () => json({ studyId: 24, myRole: 'OWNER', judgedFrom: '2026-12-07' }),
    });

    renderRoute('/invite#tok-owner');

    fireEvent.click(await screen.findByRole('button', { name: '가입하기' }));

    expect(await screen.findByRole('heading', { name: '이미 방장인 스터디예요' })).toBeTruthy();
  });

  it('S16: 이미 멤버인 사람이 다시 수락하면 \'이미 가입한 스터디예요\'를 보여 주고 판정 시작일은 보이지 않는다 (사람이 정함 2026-12-06)', async () => {
    installFakeApi({
      'GET /api/me': me,
      'GET /api/studies': studyPage([study(21, '알고리즘 아침반')]),
      'GET /api/invitations/tok-again': invitationPreview(),
      'POST /api/invitations/tok-again/accept': () => json({ studyId: 21, myRole: 'MEMBER', judgedFrom: '2026-11-02' }),
    });

    renderRoute('/invite#tok-again');

    fireEvent.click(await screen.findByRole('button', { name: '가입하기' }));

    expect(await screen.findByRole('heading', { name: '이미 가입한 스터디예요' })).toBeTruthy();
    expect(screen.getByText('지금처럼 계속 참여하면 돼요.')).toBeTruthy();
    expect(screen.getByRole('link', { name: '오늘 현황 보기' }).getAttribute('href')).toBe('/studies/21/today');
    expect(screen.queryByText(/부터 판정해요/)).toBeNull();
    expect(screen.queryByRole('heading', { name: '가입했어요' })).toBeNull();
  });

  it('S16: 내 목록에 없던 스터디를 수락하면 새로 가입한 화면이다', async () => {
    const fake = installFakeApi({
      'GET /api/me': me,
      'GET /api/studies': studyPage([study(99, '다른 스터디')]),
      'GET /api/invitations/tok-new': invitationPreview(),
      'POST /api/invitations/tok-new/accept': () => json({ studyId: 21, myRole: 'MEMBER', judgedFrom: '2026-12-07' }),
    });

    renderRoute('/invite#tok-new');
    fireEvent.click(await screen.findByRole('button', { name: '가입하기' }));

    expect(await screen.findByRole('heading', { name: '가입했어요' })).toBeTruthy();
    expect(screen.queryByRole('heading', { name: '이미 가입한 스터디예요' })).toBeNull();
    const listRequest = fake.requests.find((request) => new URL(request.url).pathname === '/api/studies');
    expect(new URL(listRequest?.url ?? 'http://x').searchParams.get('size')).toBe('50');
  });

  it('S16: 로그인하지 않았으면 내 스터디 목록을 부르지 않는다', async () => {
    const fake = installFakeApi({ 'GET /api/me': loggedOut, 'GET /api/invitations/tok-out': invitationPreview() });

    renderRoute('/invite#tok-out');

    expect(await screen.findByRole('link', { name: 'GitHub로 로그인하고 가입하기' })).toBeTruthy();
    await new Promise((resolve) => setTimeout(resolve, 50));
    expect(fake.requests.some((request) => new URL(request.url).pathname === '/api/studies')).toBe(false);
  });

  it('S16: 내 목록이 늦게 오면 기다렸다가 수락하고 이미 멤버인지 가른다', async () => {
    let releaseList: (() => void) | undefined;
    const fake = installFakeApi({
      'GET /api/me': me,
      'GET /api/studies': () =>
        new Promise<Response>((resolve) => {
          releaseList = () => {
            resolve(json(studyPage([study(21, '알고리즘 아침반')])));
          };
        }),
      'GET /api/invitations/tok-wait': invitationPreview(),
      'POST /api/invitations/tok-wait/accept': () => json({ studyId: 21, myRole: 'MEMBER', judgedFrom: '2026-11-02' }),
    });
    const accepts = () => fake.requests.filter((request) => request.method === 'POST');

    renderRoute('/invite#tok-wait');
    fireEvent.click(await screen.findByRole('button', { name: '가입하기' }));
    await waitFor(() => {
      expect(releaseList).toBeDefined();
    });
    await new Promise((resolve) => setTimeout(resolve, 50));
    expect(accepts()).toHaveLength(0);

    act(() => {
      releaseList?.();
    });

    expect(await screen.findByRole('heading', { name: '이미 가입한 스터디예요' })).toBeTruthy();
    expect(accepts()).toHaveLength(1);
  });

  it('S16: 내 목록을 못 불러와도 가입할 수 있고 새로 가입한 화면이다', async () => {
    installFakeApi({
      'GET /api/me': me,
      'GET /api/studies': () => problem(500, '잠시 뒤 다시 시도해 주세요.'),
      'GET /api/invitations/tok-fail': invitationPreview(),
      'POST /api/invitations/tok-fail/accept': () => json({ studyId: 21, myRole: 'MEMBER', judgedFrom: '2026-12-07' }),
    });

    renderRoute('/invite#tok-fail');
    fireEvent.click(await screen.findByRole('button', { name: '가입하기' }));

    expect(await screen.findByRole('heading', { name: '가입했어요' })).toBeTruthy();
  });

  it('S16: 내 목록이 오지 않아도 가입은 막히지 않는다 (2초 기다린 뒤 새 가입으로 수락)', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    try {
      installFakeApi({
        'GET /api/me': me,
        'GET /api/studies': () => new Promise<Response>(() => undefined),
        'GET /api/invitations/tok-hang': invitationPreview(),
        'POST /api/invitations/tok-hang/accept': () => json({ studyId: 21, myRole: 'MEMBER', judgedFrom: '2026-12-07' }),
      });

      renderRoute('/invite#tok-hang');
      fireEvent.click(await screen.findByRole('button', { name: '가입하기' }));
      await act(() => vi.advanceTimersByTimeAsync(2000));

      expect(await screen.findByRole('heading', { name: '가입했어요' }, { timeout: 300 })).toBeTruthy();
    } finally {
      vi.useRealTimers();
    }
  });

  it('S16: 운영 재시도 설정에서 내 목록이 5xx여도 가입은 2초 안에 끝난다', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    try {
      installFakeApi({
        'GET /api/me': me,
        'GET /api/studies': () => problem(500, '잠시 뒤 다시 시도해 주세요.'),
        'GET /api/invitations/tok-5xx': invitationPreview(),
        'POST /api/invitations/tok-5xx/accept': () => json({ studyId: 21, myRole: 'MEMBER', judgedFrom: '2026-12-07' }),
      });

      renderRoute('/invite#tok-5xx', createQueryClient());
      fireEvent.click(await screen.findByRole('button', { name: '가입하기' }));
      await act(() => vi.advanceTimersByTimeAsync(2000));

      expect(await screen.findByRole('heading', { name: '가입했어요' }, { timeout: 300 })).toBeTruthy();
    } finally {
      vi.useRealTimers();
    }
  });

  it('S16: 가입하기를 누를 때 내 목록을 새로 받는다 (화면을 연 뒤 다른 기기에서 나갔어도 지금 목록으로 가른다, 사람이 정함 2026-12-06)', async () => {
    const fake = installFakeApi({
      'GET /api/me': me,
      'GET /api/studies': studyPage([]),
      'GET /api/invitations/tok-fresh': invitationPreview(),
      'POST /api/invitations/tok-fresh/accept': () => json({ studyId: 21, myRole: 'MEMBER', judgedFrom: '2026-12-07' }),
    });
    const paths = () => fake.requests.map((request) => `${request.method} ${new URL(request.url).pathname}`);

    renderRoute('/invite#tok-fresh');
    const button = await screen.findByRole('button', { name: '가입하기' });
    await new Promise((resolve) => setTimeout(resolve, 50));
    // 화면을 열 때는 받지 않는다. 받아 둔 목록은 그 뒤 다른 기기에서 나가면 틀린다
    expect(paths()).not.toContain('GET /api/studies');

    fireEvent.click(button);

    expect(await screen.findByRole('heading', { name: '가입했어요' })).toBeTruthy();
    expect(screen.getByText('12월 7일부터 판정해요. 가입한 날은 판정하지 않아요.')).toBeTruthy();
    expect(screen.getByRole('link', { name: '다음: GitHub 연결' })).toBeTruthy();
    expect(paths().indexOf('GET /api/studies')).toBeGreaterThanOrEqual(0);
    expect(paths().indexOf('GET /api/studies')).toBeLessThan(paths().indexOf('POST /api/invitations/tok-fresh/accept'));
  });

  it('S16: 가입 완료 화면은 내 목록을 다시 불러오기를 기다리지 않는다', async () => {
    let accepted = false;
    installFakeApi({
      'GET /api/me': me,
      'GET /api/studies': () => (accepted ? new Promise<Response>(() => undefined) : json(studyPage([]))),
      'GET /api/invitations/tok-slow': invitationPreview(),
      'POST /api/invitations/tok-slow/accept': () => {
        accepted = true;
        return json({ studyId: 21, myRole: 'MEMBER', judgedFrom: '2026-12-07' });
      },
    });

    renderRoute('/invite#tok-slow');
    fireEvent.click(await screen.findByRole('button', { name: '가입하기' }));

    expect(await screen.findByRole('heading', { name: '가입했어요' })).toBeTruthy();
  });

  it('S16: 가입한 뒤 같은 탭에서 다른 초대 링크(#토큰)를 열면 그 초대의 미리보기를 보여 준다', async () => {
    installFakeApi({
      'GET /api/me': me,
      'GET /api/invitations/tok-a': invitationPreview(),
      'POST /api/invitations/tok-a/accept': () => json({ studyId: 21, myRole: 'MEMBER', judgedFrom: '2026-12-07' }),
      'GET /api/invitations/tok-b': invitationPreview({ study: { name: '저녁 스터디', timezone: 'Asia/Seoul' } }),
    });

    const { router } = renderRoute('/invite#tok-a');
    fireEvent.click(await screen.findByRole('button', { name: '가입하기' }));
    expect(await screen.findByRole('heading', { name: '가입했어요' })).toBeTruthy();

    await act(() => router.navigate('/invite#tok-b'));

    expect(await screen.findByRole('heading', { name: '저녁 스터디' })).toBeTruthy();
    expect(screen.getByRole('button', { name: '가입하기' })).toBeTruthy();
    expect(screen.queryByRole('heading', { name: '가입했어요' })).toBeNull();
  });

  it('S16: 초대 만료 시각은 스터디 시간대로 보여 준다', async () => {
    installFakeApi({
      'GET /api/me': loggedOut,
      'GET /api/invitations/tok-utc': invitationPreview({
        study: { name: 'UTC 스터디', timezone: 'UTC' },
        expiresAt: '2026-12-13T03:00:00Z',
      }),
    });

    renderRoute('/invite#tok-utc');

    expect(await screen.findByText(/12월 13일 오전 3:00까지/)).toBeTruthy();
    expect(screen.getByText(/UTC 기준/)).toBeTruthy();
  });

  it('S16: 퍼센트 인코딩이 깨진 초대 주소(#%)는 올바르지 않은 링크라고 알린다', async () => {
    installFakeApi({ 'GET /api/me': loggedOut });

    renderRoute('/invite#%');

    expect((await screen.findByRole('alert')).textContent).toContain('초대 링크가 올바르지 않아요');
  });

  it('S16: 만료·철회·다 쓴 초대는 서버 안내를 보여 주고 가입 버튼을 보여 주지 않는다 (410)', async () => {
    installFakeApi({ 'GET /api/me': me, 'GET /api/invitations/tok-6': () => problem(410, '만료된 초대예요.') });

    renderRoute('/invite#tok-6');

    expect((await screen.findByRole('alert')).textContent).toContain('만료된 초대예요.');
    expect(screen.queryByRole('button', { name: '가입하기' })).toBeNull();
  });

  it('S16: 없는 초대는 없는 링크라고 알린다 (404)', async () => {
    installFakeApi({ 'GET /api/me': me, 'GET /api/invitations/tok-7': () => problem(404, '초대를 찾을 수 없어요.') });

    renderRoute('/invite#tok-7');

    expect((await screen.findByRole('alert')).textContent).toContain('초대 링크를 찾을 수 없어요');
  });

  it('S16: 가입할 때 정원이 찼으면 서버 안내를 보여 준다 (409)', async () => {
    installFakeApi({
      'GET /api/me': me,
      'GET /api/invitations/tok-8': invitationPreview(),
      'POST /api/invitations/tok-8/accept': () => problem(409, '정원(30명)이 찼어요.'),
    });

    renderRoute('/invite#tok-8');

    fireEvent.click(await screen.findByRole('button', { name: '가입하기' }));

    await waitFor(() => {
      expect(screen.getByRole('alert').textContent).toContain('정원(30명)이 찼어요.');
    });
  });

  it('S16: 토큰이 없는 /invite는 올바르지 않은 링크라고 알린다', async () => {
    installFakeApi({ 'GET /api/me': loggedOut });

    renderRoute('/invite');

    expect((await screen.findByRole('alert')).textContent).toContain('초대 링크가 올바르지 않아요');
  });
});
