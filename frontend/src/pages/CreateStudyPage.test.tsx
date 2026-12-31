import { fireEvent, screen, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { me, studyDetail, studyPage } from '../test/fixtures';
import { installFakeApi, json, loggedOut, problem } from '../test/fakeApi';
import { renderRoute } from '../test/render';

/** 보낸 요청 본문을 JSON으로. */
async function bodyOf<T = unknown>(request: Request | undefined): Promise<T> {
  if (request === undefined) throw new Error('요청이 없어요');
  return JSON.parse(await request.clone().text()) as T;
}

function find(requests: Request[], method: string, path: string): Request | undefined {
  return requests.find((request) => request.method === method && new URL(request.url).pathname === path);
}

describe('스터디 만들기 (화면 3)', () => {
  it('S16: 이름만 넣고 만들면 그룹 모드와 R1 기본 규칙으로 만든다 (시간대는 보내지 않아 서버 기본 Asia/Seoul)', async () => {
    document.cookie = 'XSRF-TOKEN=tok-create; path=/';
    const fake = installFakeApi({
      'GET /api/me': me,
      'POST /api/studies': () => json(studyDetail(11, '아침 알고리즘'), 201),
    });

    renderRoute('/studies/new');

    fireEvent.change(await screen.findByLabelText('스터디 이름'), { target: { value: '아침 알고리즘' } });
    fireEvent.click(screen.getByRole('button', { name: '스터디 만들기' }));

    expect(await screen.findByRole('heading', { name: '스터디를 만들었어요' })).toBeTruthy();
    const post = find(fake.requests, 'POST', '/api/studies');
    expect(post?.headers.get('X-XSRF-TOKEN')).toBe('tok-create');
    expect(await bodyOf(post)).toEqual({
      name: '아침 알고리즘',
      mode: 'GROUP',
      rule: {
        dailyGoal: 1,
        dayBoundary: '00:00',
        graceMinutes: 30,
        restDays: [],
        penaltyType: 'NONE',
        fineAmount: 1000,
        exemptionsPerSeason: 4,
        reminderOffsetMinutes: 120,
        selfReportMode: 'IMMEDIATE',
        seasonLengthDays: 28,
      },
    });
  });

  it('S16: 규칙 바꾸기를 펼치면 R1 항목을 고칠 수 있고, 바꾼 값과 시작일을 보낸다', async () => {
    const fake = installFakeApi({
      'GET /api/me': me,
      'POST /api/studies': () => json(studyDetail(12, '주말 쉬는 반'), 201),
    });

    renderRoute('/studies/new');

    fireEvent.change(await screen.findByLabelText('스터디 이름'), { target: { value: '주말 쉬는 반' } });
    fireEvent.change(screen.getByLabelText(/시작일/), { target: { value: '2026-12-10' } });
    fireEvent.click(screen.getByText('규칙 바꾸기'));
    fireEvent.change(screen.getByLabelText('하루 목표 문제 수'), { target: { value: '2' } });
    fireEvent.change(screen.getByLabelText('하루 기준 시각'), { target: { value: '04:00' } });
    fireEvent.click(screen.getByLabelText('토'));
    fireEvent.click(screen.getByLabelText('일'));
    fireEvent.click(screen.getByRole('button', { name: '스터디 만들기' }));

    await screen.findByRole('heading', { name: '스터디를 만들었어요' });
    const body = await bodyOf<{
      startDate: string;
      rule: { dailyGoal: number; dayBoundary: string; restDays: string[] };
    }>(find(fake.requests, 'POST', '/api/studies'));
    expect(body.startDate).toBe('2026-12-10');
    expect(body.rule.dailyGoal).toBe(2);
    expect(body.rule.dayBoundary).toBe('04:00');
    expect(body.rule.restDays).toEqual(['SATURDAY', 'SUNDAY']);
  });

  it("S11 후속: 규칙에서 수동 인증 방식 '승인 필요'를 고를 수 없다 (결정 제안서 025)", async () => {
    installFakeApi({ 'GET /api/me': me });

    renderRoute('/studies/new');

    fireEvent.click(await screen.findByText('규칙 바꾸기'));
    expect(screen.getByLabelText('하루 목표 문제 수')).toBeTruthy();
    expect(screen.queryByLabelText('수동 인증 방식')).toBeNull();
    expect(screen.queryByRole('option', { name: '승인 필요' })).toBeNull();
  });

  it('S16: 벌금 방식을 고를 때만 벌금액 칸이 보인다', async () => {
    installFakeApi({ 'GET /api/me': me });

    renderRoute('/studies/new');

    fireEvent.click(await screen.findByText('규칙 바꾸기'));
    expect(screen.queryByLabelText('실패 한 번의 금액(원)')).toBeNull();
    fireEvent.change(screen.getByLabelText('벌금 방식'), { target: { value: 'FINE' } });
    expect(screen.getByLabelText('실패 한 번의 금액(원)')).toBeTruthy();
  });

  it('S16: 그룹 스터디를 만든 뒤 초대 링크를 만들면 /invite#토큰 주소와 만료를 보여 준다', async () => {
    const fake = installFakeApi({
      'GET /api/me': me,
      'POST /api/studies': () => json(studyDetail(13, '초대할 반'), 201),
      'POST /api/studies/13/invitations': () =>
        json({ id: 1, token: 'secret-token-123', expiresAt: '2026-12-13T03:00:00Z', maxUses: 30 }, 201),
    });

    renderRoute('/studies/new');

    fireEvent.change(await screen.findByLabelText('스터디 이름'), { target: { value: '초대할 반' } });
    fireEvent.click(screen.getByRole('button', { name: '스터디 만들기' }));
    fireEvent.click(await screen.findByRole('button', { name: '초대 링크 만들기' }));

    const link = await screen.findByLabelText<HTMLInputElement>('초대 링크');
    expect(link.value).toBe(`${window.location.origin}/invite#secret-token-123`);
    expect(screen.getByText(/12월 13일/)).toBeTruthy();
    expect(find(fake.requests, 'POST', '/api/studies/13/invitations')).toBeDefined();
  });

  it('S16: 혼자 쓰기 스터디는 초대 링크를 만들지 않는다 (5.1)', async () => {
    const fake = installFakeApi({
      'GET /api/me': me,
      'POST /api/studies': () => json(studyDetail(14, '혼자 반', { mode: 'SOLO' }), 201),
    });

    renderRoute('/studies/new');

    fireEvent.change(await screen.findByLabelText('스터디 이름'), { target: { value: '혼자 반' } });
    fireEvent.click(screen.getByLabelText('혼자'));
    fireEvent.click(screen.getByRole('button', { name: '스터디 만들기' }));

    const done = await screen.findByRole('heading', { name: '스터디를 만들었어요' });
    expect(done).toBeTruthy();
    expect(screen.queryByRole('button', { name: '초대 링크 만들기' })).toBeNull();
    expect((await bodyOf<{ mode: string }>(find(fake.requests, 'POST', '/api/studies'))).mode).toBe('SOLO');
  });

  it('S16: 만든 뒤 내 스터디 목록을 다시 불러온다', async () => {
    let listCalls = 0;
    installFakeApi({
      'GET /api/me': me,
      'GET /api/studies': () => {
        listCalls += 1;
        return json(studyPage([]));
      },
      'POST /api/studies': () => json(studyDetail(15, '새 반'), 201),
    });

    const { queryClient } = renderRoute('/studies/new');
    queryClient.setQueryData(['studies', 'mine'], { pages: [studyPage([])], pageParams: [0] });

    fireEvent.change(await screen.findByLabelText('스터디 이름'), { target: { value: '새 반' } });
    fireEvent.click(screen.getByRole('button', { name: '스터디 만들기' }));
    await screen.findByRole('heading', { name: '스터디를 만들었어요' });

    expect(queryClient.getQueryState(['studies', 'mine'])?.isInvalidated).toBe(true);
    expect(listCalls).toBe(0);
  });

  it('S16: 서버가 400을 주면 그 안내를 보여 준다 (예: 시작일 범위)', async () => {
    installFakeApi({
      'GET /api/me': me,
      'POST /api/studies': () => problem(400, '시작일은 2026-12-07부터 2027-01-05까지 고를 수 있어요.'),
    });

    renderRoute('/studies/new');

    fireEvent.change(await screen.findByLabelText('스터디 이름'), { target: { value: '반' } });
    fireEvent.click(screen.getByRole('button', { name: '스터디 만들기' }));

    expect((await screen.findByRole('alert')).textContent).toContain('시작일은 2026-12-07부터');
  });

  it('S16: 이름이 비어 있으면 보내지 않는다', async () => {
    const fake = installFakeApi({ 'GET /api/me': me });

    renderRoute('/studies/new');

    fireEvent.click(await screen.findByRole('button', { name: '스터디 만들기' }));

    expect(find(fake.requests, 'POST', '/api/studies')).toBeUndefined();
    expect((await screen.findByRole('alert')).textContent).toContain('이름');
  });

  it('S05 후속: 이름에 글자 방향을 바꾸는 문자가 있으면 보내지 않고 까닭을 알린다', async () => {
    const fake = installFakeApi({ 'GET /api/me': me });

    renderRoute('/studies/new');

    fireEvent.change(await screen.findByLabelText('스터디 이름'), { target: { value: '코테\u202E팀' } });
    fireEvent.click(screen.getByRole('button', { name: '스터디 만들기' }));

    expect(screen.getByRole('alert').textContent).toContain('이름에 쓸 수 없는 보이지 않는 문자');
    expect(find(fake.requests, 'POST', '/api/studies')).toBeUndefined();
  });

  it('S16: 로그인하지 않았으면 로그인하라고 안내한다', async () => {
    installFakeApi({ 'GET /api/me': loggedOut });

    renderRoute('/studies/new');

    const main = await screen.findByRole('main');
    expect(await within(main).findByRole('link', { name: 'GitHub로 로그인' })).toBeTruthy();
    expect(within(main).queryByLabelText('스터디 이름')).toBeNull();
  });

  it('S16: 로그인 정보를 불러오지 못하면(503) 로그인 안내 대신 서버 안내와 다시 시도를 보여 준다 (PR #65 리뷰)', async () => {
    let fail = true;
    installFakeApi({
      'GET /api/me': () => (fail ? problem(503, '잠시 서비스를 쓸 수 없어요. 잠시 뒤 다시 시도해 주세요.') : json(me)),
    });

    renderRoute('/studies/new');

    const main = await screen.findByRole('main');
    expect((await within(main).findByRole('alert')).textContent).toBe('잠시 서비스를 쓸 수 없어요. 잠시 뒤 다시 시도해 주세요.');
    expect(within(main).queryByRole('link', { name: 'GitHub로 로그인' })).toBeNull();
    fail = false;
    fireEvent.click(within(main).getByRole('button', { name: '다시 시도' }));

    expect(await within(main).findByLabelText('스터디 이름')).toBeTruthy();
  });

  it('S16: 로그인 전 안내에도 받는 정보와 개인정보처리방침 링크가 보인다 (2.6 화면 1과 같게)', async () => {
    installFakeApi({ 'GET /api/me': loggedOut });

    renderRoute('/studies/new');

    const main = await screen.findByRole('main');
    expect(await within(main).findByText(/GitHub ID·이름·프로필 사진/)).toBeTruthy();
    expect(within(main).getByRole('link', { name: '개인정보처리방침' }).getAttribute('href')).toBe('/privacy');
  });

  it('S16: 초대 링크 만료 시각은 스터디 시간대로 보여 준다', async () => {
    installFakeApi({
      'GET /api/me': me,
      'POST /api/studies': () => json(studyDetail(16, 'UTC 반', { timezone: 'UTC' }), 201),
      'POST /api/studies/16/invitations': () =>
        json({ id: 2, token: 'tok-utc', expiresAt: '2026-12-13T03:00:00Z', maxUses: 30 }, 201),
    });

    renderRoute('/studies/new');

    fireEvent.change(await screen.findByLabelText('스터디 이름'), { target: { value: 'UTC 반' } });
    fireEvent.click(screen.getByRole('button', { name: '스터디 만들기' }));
    fireEvent.click(await screen.findByRole('button', { name: '초대 링크 만들기' }));

    expect(await screen.findByText(/12월 13일 오전 3:00까지/)).toBeTruthy();
  });
});
