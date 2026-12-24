import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi, type MockInstance } from 'vitest';
import type { Schemas } from '../api/client';
import { browser } from '../browser';
import { createQueryClient } from '../queryClient';
import {
  dayMember,
  gracePage,
  graceStudy,
  me,
  mySolve,
  myToday,
  selfReport,
  solvePage,
  study,
  studyDayStatus,
  studyPage,
} from '../test/fixtures';
import { installFakeApi, json, loggedOut, problem } from '../test/fakeApi';
import { renderRoute } from '../test/render';

type Solve = Schemas['MySolveResponse'];

const SOLVES = '/api/me/solves';
const morning = study(1, '알고리즘 아침반', { today: myToday({ studyDay: '2026-12-12', endsAt: '2026-12-12T15:00:00Z' }) });
const evening = study(2, '저녁 스터디', { today: myToday({ studyDay: '2026-12-12', endsAt: '2026-12-12T15:00:00Z' }) });

/** 내 풀이를 서버처럼 기억한다. 확인 대기 풀이에 문제를 지정하면 확인됨이 된다. status 쿼리로 거른다. */
function solvesApi(initial: Solve[], studies = [morning]) {
  let rows = initial;
  return {
    'GET /api/me': me,
    'GET /api/studies': studyPage(studies),
    'GET /api/me/solves': (request: Request) => {
      const status = new URL(request.url).searchParams.get('status');
      return json(solvePage(rows.filter((row) => status === null || row.status === status)));
    },
    'PATCH /api/me/solves/5': async (request: Request) => {
      const body = (await request.clone().json()) as { platform: string; problemNo: string };
      rows = rows.map((row) =>
        row.id === 5 ? { ...row, status: 'CONFIRMED' as const, platform: body.platform, problemNo: body.problemNo, title: null } : row,
      );
      return json(rows.find((row) => row.id === 5));
    },
  };
}

const pending = mySolve(5, {
  status: 'PENDING_IDENTIFICATION',
  platform: null,
  problemNo: null,
  title: null,
  rawPath: 'solutions/unknown.py',
});

function solveRow(text: string | RegExp): HTMLElement {
  const list = screen.getByRole('list', { name: '내 풀이 목록' });
  const row = within(list)
    .getAllByRole('listitem')
    .find((item) => within(item).queryByText(text) !== null);
  if (row === undefined) {
    throw new Error(`풀이 줄이 없어요: ${String(text)}`);
  }
  return row;
}

/**
 * 화면이 읽는 지금 시각(browser.now). 실제 날짜에 따라 '오늘이 끝났는지' 확인이 달라지지 않게 2026-12-12 낮(한국 시간)으로 둔다.
 * 시각이 필요한 테스트가 덮어쓴다.
 */
let clock: MockInstance<() => number>;
beforeEach(() => {
  clock = vi.spyOn(browser, 'now').mockReturnValue(Date.parse('2026-12-12T03:00:00Z'));
});

function selfReportForm(): HTMLElement {
  return screen.getByRole('region', { name: '수동 인증' });
}

function bodyOf(fake: { requests: Request[] }, method: string): Promise<unknown> | undefined {
  return fake.requests.find((request) => request.method === method)?.json();
}

describe('내 풀이 목록 (화면 7)', () => {
  it('S16: 내 풀이를 출처·상태와 함께 보여 주고, 확인 대기 풀이는 받은 파일 경로도 보여 준다 (2.6 화면 7)', async () => {
    installFakeApi(
      solvesApi([
        mySolve(1),
        mySolve(2, { source: 'SELF_REPORT', platform: 'PROGRAMMERS', problemNo: '42576', title: null }),
        mySolve(3, { source: 'RECOVERY', problemNo: '1001', title: 'A-B' }),
        mySolve(4, { source: 'SELF_REPORT', status: 'IGNORED', problemNo: '2557', title: 'Hello World' }),
        pending,
      ]),
    );

    renderRoute('/solves');

    expect(await screen.findByRole('heading', { name: '내 풀이', level: 1 })).toBeTruthy();
    await screen.findByRole('list', { name: '내 풀이 목록' });
    const github = solveRow('백준 1000 A+B');
    expect(within(github).getByText('확인됨')).toBeTruthy();
    expect(within(github).getByText('GitHub')).toBeTruthy();
    expect(within(solveRow('프로그래머스 42576')).getByText('수동 인증')).toBeTruthy();
    expect(within(solveRow('백준 1001 A-B')).getByText('누락 복구')).toBeTruthy();
    expect(within(solveRow('백준 2557 Hello World')).getByText('인증에 쓰지 않음')).toBeTruthy();
    const waiting = solveRow('solutions/unknown.py');
    expect(within(waiting).getByText('확인 대기')).toBeTruthy();
  });

  it('S16: 더 보기를 누르면 다음 페이지를 불러와 이어 붙인다 (목록 API 페이지네이션, 9.4)', async () => {
    const fake = installFakeApi({
      'GET /api/me': me,
      'GET /api/studies': studyPage([morning]),
      'GET /api/me/solves': (request: Request) =>
        new URL(request.url).searchParams.get('page') === '1'
          ? json(solvePage([mySolve(2, { problemNo: '1001', title: 'A-B' })], 1, 2))
          : json(solvePage([mySolve(1)], 0, 2)),
    });

    renderRoute('/solves');

    fireEvent.click(await screen.findByRole('button', { name: '더 보기' }));

    expect(await screen.findByText('백준 1001 A-B')).toBeTruthy();
    expect(screen.getByText('백준 1000 A+B')).toBeTruthy();
    const pages = fake.requests
      .filter((request) => new URL(request.url).pathname === SOLVES)
      .map((request) => new URL(request.url).searchParams.get('page'));
    expect(pages).toEqual(['0', '1']);
  });

  it('S16: 확인 대기만 보기를 누르면 status=PENDING_IDENTIFICATION으로 거른다 (api.md 4.4 내 풀이)', async () => {
    const fake = installFakeApi(solvesApi([mySolve(1), pending]));

    renderRoute('/solves');

    await screen.findByText('백준 1000 A+B');
    const onlyPending = screen.getByRole('button', { name: '확인 대기만' });
    fireEvent.click(onlyPending);

    expect(await screen.findByText('solutions/unknown.py')).toBeTruthy();
    expect(screen.queryByText('백준 1000 A+B')).toBeNull();
    expect(onlyPending.getAttribute('aria-pressed')).toBe('true');
    const statuses = fake.requests
      .filter((request) => new URL(request.url).pathname === SOLVES)
      .map((request) => new URL(request.url).searchParams.get('status'));
    expect(statuses).toContain('PENDING_IDENTIFICATION');
  });

  it('S16: 풀이가 없으면 없다고 안내하고, 확인 대기만 볼 때는 확인 대기가 없다고 안내한다', async () => {
    installFakeApi(solvesApi([mySolve(1)]));

    renderRoute('/solves');

    await screen.findByText('백준 1000 A+B');
    fireEvent.click(screen.getByRole('button', { name: '확인 대기만' }));
    expect(await screen.findByText('확인 대기 중인 풀이가 없어요.')).toBeTruthy();
  });

  it('S16: 받은 풀이가 하나도 없으면 없다고 안내한다', async () => {
    installFakeApi(solvesApi([]));

    renderRoute('/solves');

    expect(await screen.findByText('아직 받은 풀이가 없어요.')).toBeTruthy();
  });

  it('S16: 목록을 불러오지 못하면 안내한다', async () => {
    installFakeApi({ ...solvesApi([]), 'GET /api/me/solves': () => new Response(null, { status: 500 }) });

    renderRoute('/solves');

    expect(await screen.findByText('내 풀이를 불러오지 못했어요. 잠시 뒤 다시 열어 주세요.')).toBeTruthy();
  });

  it('S16: 로그인하지 않았으면 로그인 안내를 보여 준다', async () => {
    installFakeApi({ 'GET /api/me': loggedOut });

    renderRoute('/solves');

    expect(await screen.findByRole('heading', { name: '내 풀이' })).toBeTruthy();
    expect(screen.getByRole('link', { name: 'GitHub로 로그인' })).toBeTruthy();
  });
});

describe('확인 대기 지정 (화면 7, R6)', () => {
  it('S16: 확인 대기 풀이에 플랫폼과 문제 번호를 지정하면 확인됨으로 바뀐다', async () => {
    const fake = installFakeApi(solvesApi([pending]));

    renderRoute('/solves');

    await screen.findByText('solutions/unknown.py');
    const row = solveRow('solutions/unknown.py');
    fireEvent.change(within(row).getByLabelText('플랫폼'), { target: { value: 'BOJ' } });
    fireEvent.change(within(row).getByLabelText('문제 번호'), { target: { value: '1000' } });
    fireEvent.click(within(row).getByRole('button', { name: '지정' }));

    expect(await screen.findByText('백준 1000')).toBeTruthy();
    expect(within(solveRow('백준 1000')).getByText('확인됨')).toBeTruthy();
    expect(await bodyOf(fake, 'PATCH')).toEqual({ platform: 'BOJ', problemNo: '1000' });
  });

  it('S16: 문제 번호가 0으로 시작하거나 숫자가 아니면 보내지 않고 안내한다', async () => {
    const fake = installFakeApi(solvesApi([pending]));

    renderRoute('/solves');

    await screen.findByText('solutions/unknown.py');
    const row = solveRow('solutions/unknown.py');
    fireEvent.change(within(row).getByLabelText('문제 번호'), { target: { value: '0123' } });
    fireEvent.click(within(row).getByRole('button', { name: '지정' }));

    expect(within(row).getByText('문제 번호는 0으로 시작하지 않는 숫자로 적어 주세요.')).toBeTruthy();
    expect(fake.requests.some((request) => request.method === 'PATCH')).toBe(false);
  });

  it.each([
    ['PROBLEM_ALREADY_IN_COMMIT', '같은 커밋에 이 문제의 풀이가 이미 있어요.'],
    ['SOLVE_NOT_PENDING', '확인 대기 풀이에만 문제를 지정할 수 있어요.'],
  ])('S16: 지정이 거절되면(409 %s) 그 줄에 서버 안내를 보여 준다 (api.md 4.4)', async (code, detail) => {
    installFakeApi({ ...solvesApi([pending]), 'PATCH /api/me/solves/5': () => problem(409, detail, code) });

    renderRoute('/solves');

    await screen.findByText('solutions/unknown.py');
    const row = solveRow('solutions/unknown.py');
    fireEvent.change(within(row).getByLabelText('문제 번호'), { target: { value: '1000' } });
    fireEvent.click(within(row).getByRole('button', { name: '지정' }));

    expect(await within(row).findByText(detail)).toBeTruthy();
  });
});

describe('수동 인증 (화면 7, R7)', () => {
  it('S16: 스터디와 오늘 날짜로 수동 인증을 내고, 낸 직후에는 철회할 수 있다 (사람이 정함 2026-12-12 "제출 직후만")', async () => {
    const fake = installFakeApi({
      ...solvesApi([]),
      'POST /api/studies/1/self-reports': () => json(selfReport(31), 201),
      'DELETE /api/studies/1/self-reports/31': () => new Response(null, { status: 204 }),
    });

    renderRoute('/solves');

    await screen.findByRole('region', { name: '수동 인증' });
    const form = selfReportForm();
    await within(form).findByLabelText('오늘 (12월 12일)');
    expect(within(form).getByLabelText<HTMLInputElement>('오늘 (12월 12일)').checked).toBe(true);
    fireEvent.change(within(form).getByLabelText('문제 번호'), { target: { value: '1000' } });
    fireEvent.click(within(form).getByRole('button', { name: '수동 인증 내기' }));

    expect(await within(form).findByText('수동 인증을 냈어요: 12월 12일 · 알고리즘 아침반 · 백준 1000')).toBeTruthy();
    expect(await bodyOf(fake, 'POST')).toEqual({ studyDay: '2026-12-12', platform: 'BOJ', problemNo: '1000' });

    fireEvent.click(within(form).getByRole('button', { name: '철회' }));

    expect(await within(form).findByText('수동 인증을 철회했어요.')).toBeTruthy();
    expect(within(form).queryByRole('button', { name: '철회' })).toBeNull();
    expect(fake.requests.some((request) => request.method === 'DELETE')).toBe(true);
  });

  it('S16: 증거 링크와 메모를 함께 보낸다', async () => {
    const fake = installFakeApi({ ...solvesApi([]), 'POST /api/studies/1/self-reports': () => json(selfReport(31), 201) });

    renderRoute('/solves');

    const form = await screen.findByRole('region', { name: '수동 인증' });
    await within(form).findByLabelText('오늘 (12월 12일)');
    fireEvent.change(within(form).getByLabelText('플랫폼'), { target: { value: 'LEETCODE' } });
    fireEvent.change(within(form).getByLabelText('문제 번호'), { target: { value: '1' } });
    fireEvent.change(within(form).getByLabelText('증거 링크 (선택)'), { target: { value: 'https://leetcode.com/submissions/1' } });
    fireEvent.change(within(form).getByLabelText('메모 (선택)'), { target: { value: '노트북에서 풀었어요' } });
    fireEvent.click(within(form).getByRole('button', { name: '수동 인증 내기' }));

    await within(form).findByText(/수동 인증을 냈어요/);
    expect(await bodyOf(fake, 'POST')).toEqual({
      studyDay: '2026-12-12',
      platform: 'LEETCODE',
      problemNo: '1',
      evidenceUrl: 'https://leetcode.com/submissions/1',
      memo: '노트북에서 풀었어요',
    });
  });

  it('S16: 오늘 현황에서 온 ?study=로 그 스터디를 미리 골라 둔다', async () => {
    const fake = installFakeApi({
      ...solvesApi([], [morning, evening]),
      'POST /api/studies/2/self-reports': () => json(selfReport(32, { studyId: 2 }), 201),
    });

    renderRoute('/solves?study=2');

    const form = await screen.findByRole('region', { name: '수동 인증' });
    await waitFor(() => {
      expect(within(form).getByLabelText<HTMLSelectElement>('스터디').value).toBe('2');
    });
    fireEvent.change(within(form).getByLabelText('문제 번호'), { target: { value: '1000' } });
    fireEvent.click(within(form).getByRole('button', { name: '수동 인증 내기' }));

    expect(await within(form).findByText('수동 인증을 냈어요: 12월 12일 · 저녁 스터디 · 백준 1000')).toBeTruthy();
    expect(fake.requests.some((request) => new URL(request.url).pathname === '/api/studies/2/self-reports')).toBe(true);
  });

  it('S16: 가입한 스터디가 50개를 넘으면 다음 쪽까지 받아 고를 수 있고 ?study=로 미리 고른다 (목록 size 최대 50, CodeRabbit 리뷰)', async () => {
    const today = myToday({ studyDay: '2026-12-12', endsAt: '2026-12-12T15:00:00Z' });
    const recent = Array.from({ length: 50 }, (_, index) => study(100 + index, `스터디 ${String(index + 1)}`, { today }));
    const oldest = study(200, '가장 오래된 스터디', { today });
    const fake = installFakeApi({
      ...solvesApi([]),
      'GET /api/studies': (request: Request) =>
        json(new URL(request.url).searchParams.get('page') === '0' ? studyPage(recent, 0, 2) : studyPage([oldest], 1, 2)),
    });

    renderRoute('/solves?study=200');

    const form = await screen.findByRole('region', { name: '수동 인증' });
    const select = await within(form).findByLabelText<HTMLSelectElement>('스터디');
    expect(select.value).toBe('200');
    expect(within(select).getAllByRole('option')).toHaveLength(51);
    const pages = fake.requests
      .filter((request) => new URL(request.url).pathname === '/api/studies')
      .map((request) => {
        const query = new URL(request.url).searchParams;
        return `${query.get('page') ?? ''}:${query.get('size') ?? ''}`;
      });
    expect(pages).toEqual(['0:50', '1:50']);
  });

  it('S16: 스터디가 여럿인데 고르지 않았으면 보내지 않고 고르라고 안내한다', async () => {
    const fake = installFakeApi(solvesApi([], [morning, evening]));

    renderRoute('/solves');

    const form = await screen.findByRole('region', { name: '수동 인증' });
    await within(form).findByRole('option', { name: '저녁 스터디' });
    fireEvent.change(within(form).getByLabelText('문제 번호'), { target: { value: '1000' } });
    fireEvent.click(within(form).getByRole('button', { name: '수동 인증 내기' }));

    expect(within(form).getByText('스터디를 골라 주세요.')).toBeTruthy();
    expect(fake.requests.some((request) => request.method === 'POST')).toBe(false);
  });

  it('S16: 문제 번호 형식이 틀리거나 증거 링크가 http·https가 아니면 보내지 않는다 (9.7 입력과 출력)', async () => {
    const fake = installFakeApi(solvesApi([]));

    renderRoute('/solves');

    const form = await screen.findByRole('region', { name: '수동 인증' });
    await within(form).findByLabelText('오늘 (12월 12일)');
    fireEvent.change(within(form).getByLabelText('문제 번호'), { target: { value: 'abc' } });
    fireEvent.click(within(form).getByRole('button', { name: '수동 인증 내기' }));
    expect(within(form).getByText('문제 번호는 0으로 시작하지 않는 숫자로 적어 주세요.')).toBeTruthy();

    fireEvent.change(within(form).getByLabelText('문제 번호'), { target: { value: '1000' } });
    fireEvent.change(within(form).getByLabelText('증거 링크 (선택)'), { target: { value: 'javascript:alert(1)' } });
    fireEvent.click(within(form).getByRole('button', { name: '수동 인증 내기' }));
    expect(within(form).getByText('증거 링크는 http:// 또는 https://로 시작해야 해요.')).toBeTruthy();

    expect(fake.requests.some((request) => request.method === 'POST')).toBe(false);
  });

  it.each([
    ['SELF_REPORT_DAILY_LIMIT', '수동 인증은 하루에 5건까지만 할 수 있어요.'],
    ['SELF_REPORT_APPROVAL_UNSUPPORTED', "이 스터디는 수동 인증에 방장 승인이 필요한데, 승인 기능은 아직 없어요. 방장에게 '바로 인정'으로 바꿔 달라고 해 주세요."],
    ['PROBLEM_ALREADY_COUNTED', '그날 이미 센 문제예요.'],
  ])('S16: 수동 인증이 거절되면(409 %s) 서버 안내를 보여 준다 (api.md 4.4)', async (code, detail) => {
    installFakeApi({ ...solvesApi([]), 'POST /api/studies/1/self-reports': () => problem(409, detail, code) });

    renderRoute('/solves');

    const form = await screen.findByRole('region', { name: '수동 인증' });
    await within(form).findByLabelText('오늘 (12월 12일)');
    fireEvent.change(within(form).getByLabelText('문제 번호'), { target: { value: '1000' } });
    fireEvent.click(within(form).getByRole('button', { name: '수동 인증 내기' }));

    expect(await within(form).findByText(detail)).toBeTruthy();
    expect(within(form).queryByRole('button', { name: '철회' })).toBeNull();
  });

  it('S16: 철회가 거절되면(409) 서버 안내를 보여 준다', async () => {
    installFakeApi({
      ...solvesApi([]),
      'POST /api/studies/1/self-reports': () => json(selfReport(31), 201),
      'DELETE /api/studies/1/self-reports/31': () =>
        problem(409, '판정이 끝난 날의 수동 인증은 철회할 수 없어요.', 'SELF_REPORT_DAY_JUDGED'),
    });

    renderRoute('/solves');

    const form = await screen.findByRole('region', { name: '수동 인증' });
    await within(form).findByLabelText('오늘 (12월 12일)');
    fireEvent.change(within(form).getByLabelText('문제 번호'), { target: { value: '1000' } });
    fireEvent.click(within(form).getByRole('button', { name: '수동 인증 내기' }));
    fireEvent.click(await within(form).findByRole('button', { name: '철회' }));

    expect(await within(form).findByText('판정이 끝난 날의 수동 인증은 철회할 수 없어요.')).toBeTruthy();
    // 판정된 날의 철회(SELF_REPORT_DAY_JUDGED)에는 이의 안내가 없다 (api.md 4.4)
    expect(within(form).queryByText(/이의/)).toBeNull();
  });

  it('S16: 가입한 스터디가 없으면 수동 인증 대신 안내를 보여 준다', async () => {
    installFakeApi(solvesApi([], []));

    renderRoute('/solves');

    const form = await screen.findByRole('region', { name: '수동 인증' });
    expect(await within(form).findByText('가입한 스터디가 없어요. 스터디에 가입하면 수동 인증을 낼 수 있어요.')).toBeTruthy();
    expect(within(form).queryByRole('button', { name: '수동 인증 내기' })).toBeNull();
  });

  it('S23: 닫힌 지 이틀이 넘은 스터디는 수동 인증에서 고를 수 없다', async () => {
    installFakeApi(solvesApi([], [morning, { ...evening, closingDay: '2026-12-10' }]));

    renderRoute('/solves');

    const form = await screen.findByRole('region', { name: '수동 인증' });
    const select = await within(form).findByLabelText<HTMLSelectElement>('스터디');
    expect(Array.from(select.options).map((option) => option.textContent)).toEqual(['알고리즘 아침반']);
  });

  it('S23: 닫힌 스터디뿐이면 수동 인증을 낼 스터디가 없다고 알린다', async () => {
    installFakeApi(solvesApi([], [{ ...morning, closingDay: '2026-12-01' }]));

    renderRoute('/solves');

    const form = await screen.findByRole('region', { name: '수동 인증' });
    expect(await within(form).findByText(/수동 인증을 낼 수 있는 스터디가 없어요/)).toBeTruthy();
    expect(within(form).queryByRole('button', { name: '수동 인증 내기' })).toBeNull();
  });

  it('S23: 고른 스터디가 닫혀 목록에서 빠지면 하나 남은 스터디로 바꾸고, 그 스터디로 낼 수 있다', async () => {
    const closed = { ...evening, closingDay: '2026-12-11' };
    let list = [morning, closed];
    const fake = installFakeApi({
      ...solvesApi([pending]),
      'GET /api/studies': () => json(studyPage(list)),
      'POST /api/studies/1/self-reports': () => json(selfReport(33), 201),
    });
    const { queryClient } = renderRoute('/solves');
    const form = await screen.findByRole('region', { name: '수동 인증' });
    const select = await within(form).findByLabelText<HTMLSelectElement>('스터디');
    fireEvent.change(select, { target: { value: '2' } });
    expect(select.value).toBe('2');

    list = [morning, { ...closed, today: myToday({ studyDay: '2026-12-13', endsAt: '2026-12-13T15:00:00Z' }) }];
    await act(() => queryClient.invalidateQueries({ queryKey: ['studies'] }));

    await within(form).findByLabelText('오늘 (12월 12일)');
    expect(within(form).queryByRole('option', { name: '저녁 스터디' })).toBeNull();
    fireEvent.change(within(form).getByLabelText('문제 번호'), { target: { value: '1000' } });
    fireEvent.click(within(form).getByRole('button', { name: '수동 인증 내기' }));
    await within(form).findByText(/수동 인증을 냈어요: .* 알고리즘 아침반/);
    expect(fake.requests.filter((request) => request.method === 'POST')).toHaveLength(1);
  });

  it('S23: 고른 스터디가 빠지고 둘 이상 남으면 다시 고르게 한다', async () => {
    const closed = { ...evening, closingDay: '2026-12-11' };
    const third = study(3, '주말 스터디', { today: morning.today });
    let list = [morning, closed, third];
    installFakeApi({ ...solvesApi([]), 'GET /api/studies': () => json(studyPage(list)) });
    const { queryClient } = renderRoute('/solves');
    const form = await screen.findByRole('region', { name: '수동 인증' });
    const select = await within(form).findByLabelText<HTMLSelectElement>('스터디');
    fireEvent.change(select, { target: { value: '2' } });

    list = [morning, { ...closed, today: myToday({ studyDay: '2026-12-13', endsAt: '2026-12-13T15:00:00Z' }) }, third];
    await act(() => queryClient.invalidateQueries({ queryKey: ['studies'] }));

    await waitFor(() => {
      expect(select.value).toBe('');
    });
    expect(Array.from(select.options).map((option) => option.textContent)).toEqual(['스터디를 고르세요', '알고리즘 아침반', '주말 스터디']);
  });

  it('S23: 하나뿐이라 골라진 스터디는 목록에 스터디가 늘어도 그대로다', async () => {
    let list = [morning];
    installFakeApi({ ...solvesApi([]), 'GET /api/studies': () => json(studyPage(list)) });
    const { queryClient } = renderRoute('/solves');
    const form = await screen.findByRole('region', { name: '수동 인증' });
    const select = await within(form).findByLabelText<HTMLSelectElement>('스터디');

    list = [morning, evening];
    await act(() => queryClient.invalidateQueries({ queryKey: ['studies'] }));

    await within(form).findByRole('option', { name: '저녁 스터디' });
    expect(select.value).toBe('1');
  });

  describe('유예 중인 전날 (R4·R7)', () => {
    /** 하루 기준 시각 0시(한국 시간), 유예 30분. 12/11은 12/12 00:00 KST(= 12/11 15:00Z)에 끝나고 00:30까지 유예다. */
    function yesterday(mine: Schemas['MemberResponse']) {
      return studyDayStatus({
        studyDay: '2026-12-11',
        today: false,
        startsAt: '2026-12-10T15:00:00Z',
        endsAt: '2026-12-11T15:00:00Z',
        graceEndsAt: '2026-12-11T15:30:00Z',
        members: [mine],
      });
    }

    it('S16: 유예 중이고 전날이 남음·판정 전이면 어제로도 낼 수 있다', async () => {
      vi.spyOn(browser, 'now').mockReturnValue(Date.parse('2026-12-11T15:10:00Z'));
      const fake = installFakeApi({
        ...solvesApi([]),
        'GET /api/studies/1/days/2026-12-11': yesterday(dayMember(me.id, me.githubLogin)),
        'POST /api/studies/1/self-reports': () => json(selfReport(33, { studyDay: '2026-12-11' }), 201),
      });

      renderRoute('/solves');

      const form = await screen.findByRole('region', { name: '수동 인증' });
      fireEvent.click(await within(form).findByLabelText('어제 (12월 11일, 유예 중)'));
      fireEvent.change(within(form).getByLabelText('문제 번호'), { target: { value: '1000' } });
      fireEvent.click(within(form).getByRole('button', { name: '수동 인증 내기' }));

      expect(await within(form).findByText('수동 인증을 냈어요: 12월 11일 · 알고리즘 아침반 · 백준 1000')).toBeTruthy();
      expect(await bodyOf(fake, 'POST')).toEqual({ studyDay: '2026-12-11', platform: 'BOJ', problemNo: '1000' });
    });

    it.each([
      ['유예가 끝났으면', '2026-12-11T15:40:00Z', dayMember(me.id, me.githubLogin)],
      ['전날 목표를 채웠으면', '2026-12-11T15:10:00Z', dayMember(me.id, me.githubLogin, { status: 'DONE', solvedCount: 1 })],
      ['전날 면제권을 썼으면', '2026-12-11T15:10:00Z', dayMember(me.id, me.githubLogin, { status: 'EXEMPT', exemptReason: 'TICKET', exemptionUsed: true })],
      ['전날이 이미 판정됐으면', '2026-12-11T15:10:00Z', dayMember(me.id, me.githubLogin, { result: 'FAIL' })],
      ['전날 판정 대상이 아니면', '2026-12-11T15:10:00Z', dayMember(me.id, me.githubLogin, { status: 'NOT_JUDGED' })],
    ])('S16: %s 어제 선택지를 보여 주지 않는다', async (_name, now, mine) => {
      vi.spyOn(browser, 'now').mockReturnValue(Date.parse(now));
      const fake = installFakeApi({ ...solvesApi([]), 'GET /api/studies/1/days/2026-12-11': yesterday(mine) });

      renderRoute('/solves');

      const form = await screen.findByRole('region', { name: '수동 인증' });
      await within(form).findByLabelText('오늘 (12월 12일)');
      await waitFor(() => {
        expect(fake.requests.some((request) => new URL(request.url).pathname === '/api/studies/1/days/2026-12-11')).toBe(true);
      });
      await new Promise((resolve) => setTimeout(resolve, 0));
      expect(within(form).queryByLabelText(/어제/)).toBeNull();
    });

    it('S23: 닫히는 날이 어제였고 유예가 남았으면 어제로만 낸다', async () => {
      vi.spyOn(browser, 'now').mockReturnValue(Date.parse('2026-12-11T15:10:00Z'));
      const fake = installFakeApi({
        ...solvesApi([], [{ ...morning, closingDay: '2026-12-11' }]),
        'GET /api/studies/1/days/2026-12-11': yesterday(dayMember(me.id, me.githubLogin)),
        'POST /api/studies/1/self-reports': () => json(selfReport(33, { studyDay: '2026-12-11' }), 201),
      });

      renderRoute('/solves');

      const form = await screen.findByRole('region', { name: '수동 인증' });
      await within(form).findByLabelText('어제 (12월 11일, 유예 중)');
      expect(within(form).queryByLabelText(/^오늘/)).toBeNull();
      fireEvent.change(within(form).getByLabelText('문제 번호'), { target: { value: '1000' } });
      fireEvent.click(within(form).getByRole('button', { name: '수동 인증 내기' }));

      await within(form).findByText('수동 인증을 냈어요: 12월 11일 · 알고리즘 아침반 · 백준 1000');
      expect(await bodyOf(fake, 'POST')).toEqual({ studyDay: '2026-12-11', platform: 'BOJ', problemNo: '1000' });
    });

    it('S23: 닫히는 날의 유예도 끝났으면 보내지 않고 닫힌 스터디라고 알린다', async () => {
      vi.spyOn(browser, 'now').mockReturnValue(Date.parse('2026-12-11T15:40:00Z'));
      const fake = installFakeApi({
        ...solvesApi([], [{ ...morning, closingDay: '2026-12-11' }]),
        'GET /api/studies/1/days/2026-12-11': yesterday(dayMember(me.id, me.githubLogin)),
      });

      renderRoute('/solves');

      const form = await screen.findByRole('region', { name: '수동 인증' });
      expect(await within(form).findByText('닫힌 스터디라 수동 인증을 낼 수 없어요.')).toBeTruthy();
      fireEvent.change(within(form).getByLabelText('문제 번호'), { target: { value: '1000' } });
      fireEvent.click(within(form).getByRole('button', { name: '수동 인증 내기' }));

      expect(within(form).getByRole('alert').textContent).toContain('닫힌 스터디라 수동 인증을 낼 수 없어요.');
      expect(fake.requests.some((request) => request.method === 'POST')).toBe(false);
    });

    it('S16: 어제로 냈는데 서버가 오늘로 내라고 하면(409 PREVIOUS_DAY_NOT_OPEN) 서버 안내를 보여 주고 오늘로 돌리고 어제를 다시 확인한다 (R7)', async () => {
      vi.spyOn(browser, 'now').mockReturnValue(Date.parse('2026-12-11T15:10:00Z'));
      let yesterdayChecks = 0;
      installFakeApi({
        ...solvesApi([]),
        'GET /api/studies/1/days/2026-12-11': () => {
          yesterdayChecks += 1;
          // 처음엔 남음, 그새 다른 기기에서 목표를 채웠다
          const mine =
            yesterdayChecks === 1
              ? dayMember(me.id, me.githubLogin)
              : dayMember(me.id, me.githubLogin, { status: 'DONE', solvedCount: 1 });
          return json(yesterday(mine));
        },
        'POST /api/studies/1/self-reports': () =>
          problem(409, '전날로는 낼 수 없어요. 오늘로 내 주세요.', 'PREVIOUS_DAY_NOT_OPEN'),
      });

      renderRoute('/solves');

      const form = await screen.findByRole('region', { name: '수동 인증' });
      fireEvent.click(await within(form).findByLabelText('어제 (12월 11일, 유예 중)'));
      fireEvent.change(within(form).getByLabelText('문제 번호'), { target: { value: '1000' } });
      fireEvent.click(within(form).getByRole('button', { name: '수동 인증 내기' }));

      expect(await within(form).findByText('전날로는 낼 수 없어요. 오늘로 내 주세요.')).toBeTruthy();
      expect(within(form).getByLabelText<HTMLInputElement>('오늘 (12월 12일)').checked).toBe(true);
      await waitFor(() => {
        expect(within(form).queryByLabelText(/어제/)).toBeNull();
      });
      expect(yesterdayChecks).toBe(2);
    });
  });
});

describe('이어가기에서 그만해 나간 스터디의 마지막 날 (R14, 사람이 정함 2026-12-24 S27 세션 "내 풀이에서 고르게")', () => {
  const GRACE = 'GET /api/me/grace-studies';
  /** 마지막 날 12/11이 끝나고 유예(00:30까지) 중인 12/12 00:10이다. */
  const IN_GRACE = Date.parse('2026-12-11T15:10:00Z');

  async function form() {
    return within(await screen.findByRole('region', { name: '수동 인증' }));
  }

  it('S27: 유예가 남았으면 스터디 목록에 더해, 마지막 날인 어제로만 낸다', async () => {
    clock.mockReturnValue(IN_GRACE);
    const fake = installFakeApi({
      ...solvesApi([], [morning]),
      [GRACE]: gracePage([graceStudy(9, '저녁 스터디')]),
      'POST /api/studies/9/self-reports': () => json(selfReport(33, { studyId: 9, studyDay: '2026-12-11' }), 201),
    });
    renderRoute('/solves');
    const report = await form();
    await report.findByRole('option', { name: '저녁 스터디 (12월 11일까지)' });

    fireEvent.change(report.getByLabelText('스터디'), { target: { value: '9' } });

    expect(report.getByLabelText<HTMLInputElement>('어제 (12월 11일, 유예 중)').checked).toBe(true);
    expect(report.queryByLabelText(/^오늘/)).toBeNull();
    // 유예 시각은 오늘 현황과 같은 숫자다 (product.md 2.6 마감 표기 "24:00으로 통일")
    expect(
      report.getByText('그만해서 나간 스터디예요. 유예 24:30까지 마지막 날로만 낼 수 있어요. 시각은 한국 시간 기준이에요.'),
    ).toBeTruthy();
    fireEvent.change(report.getByLabelText('문제 번호'), { target: { value: '1000' } });
    fireEvent.click(report.getByRole('button', { name: '수동 인증 내기' }));

    expect(await report.findByText('수동 인증을 냈어요: 12월 11일 · 저녁 스터디 · 백준 1000')).toBeTruthy();
    expect(report.getByRole('button', { name: '철회' })).toBeTruthy();
    expect(await bodyOf(fake, 'POST')).toEqual({ studyDay: '2026-12-11', platform: 'BOJ', problemNo: '1000' });
    // 나간 스터디의 현황은 볼 수 없다 (404)
    expect(fake.requests.some((request) => request.url.includes('/studies/9/days'))).toBe(false);
  });

  it('S27: 유예 시각은 보는 사람이 아니라 스터디의 시간대로 센다', async () => {
    clock.mockReturnValue(IN_GRACE);
    // 뉴욕의 12/11은 UTC 12/12 05:00에 끝난다. 유예 1시간이면 25:00이다
    const newYork = graceStudy(9, '뉴욕 스터디', { timezone: 'America/New_York', graceEndsAt: '2026-12-12T06:00:00Z' });
    installFakeApi({ ...solvesApi([], []), [GRACE]: gracePage([newYork]) });
    renderRoute('/solves');

    const report = await form();

    expect(await report.findByText(/유예 25:00까지 마지막 날로만 낼 수 있어요. 시각은 America\/New_York 기준이에요/)).toBeTruthy();
  });

  it('S27: 가입한 스터디가 하나도 없어도 유예가 남은 스터디에는 낼 수 있다', async () => {
    clock.mockReturnValue(IN_GRACE);
    installFakeApi({ ...solvesApi([], []), [GRACE]: gracePage([graceStudy(9, '저녁 스터디')]) });
    renderRoute('/solves');

    const report = await form();

    expect(await report.findByLabelText('어제 (12월 11일, 유예 중)')).toBeTruthy();
    expect(report.queryByText(/가입한 스터디가 없어요/)).toBeNull();
  });

  it('S27: 유예가 남은 스터디를 불러오지 못해도 가입한 스터디에는 조용히 그대로 낼 수 있다', async () => {
    const fake = installFakeApi({
      ...solvesApi([], [morning]),
      [GRACE]: () => problem(500, '서버 오류'),
      'POST /api/studies/1/self-reports': () => json(selfReport(33), 201),
    });
    renderRoute('/solves', createQueryClient());
    const report = await form();
    fireEvent.change(await report.findByLabelText('문제 번호'), { target: { value: '1000' } });
    expect(screen.queryByRole('alert')).toBeNull();
    fireEvent.click(report.getByRole('button', { name: '수동 인증 내기' }));

    expect(await report.findByText(/수동 인증을 냈어요/)).toBeTruthy();
    expect(fake.requests.filter((request) => request.url.includes('/grace-studies')).length).toBeGreaterThan(0);
  });

  it('S27: 화면을 연 채 마지막 날이 끝나 스터디 목록에서 빠져도, 보이던 그날로 그대로 낸다', async () => {
    let over = false;
    const tomorrow = { today: myToday({ studyDay: '2026-12-13', endsAt: '2026-12-13T15:00:00Z' }) };
    const fake = installFakeApi({
      ...solvesApi([]),
      'GET /api/studies': () => json(studyPage(over ? [{ ...morning, ...tomorrow }] : [morning, evening])),
      [GRACE]: () =>
        json(gracePage(over ? [graceStudy(2, '저녁 스터디', { studyDay: '2026-12-12', graceEndsAt: '2026-12-12T15:30:00Z' })] : [])),
      'POST /api/studies/2/self-reports': () => json(selfReport(33, { studyId: 2, studyDay: '2026-12-12' }), 201),
    });
    renderRoute('/solves?study=2');
    const report = await form();
    fireEvent.change(await report.findByLabelText('문제 번호'), { target: { value: '1000' } });

    over = true;
    clock.mockReturnValue(Date.parse('2026-12-12T15:05:00Z'));
    fireEvent.click(report.getByRole('button', { name: '수동 인증 내기' }));

    expect(await report.findByText('수동 인증을 냈어요: 12월 12일 · 저녁 스터디 · 백준 1000')).toBeTruthy();
    expect(await bodyOf(fake, 'POST')).toEqual({ studyDay: '2026-12-12', platform: 'BOJ', problemNo: '1000' });
    expect(await report.findByRole('option', { name: '저녁 스터디 (12월 12일까지)' })).toBeTruthy();
  });

  it('S27: 마지막 날의 목표를 이미 채웠으면(409) 나간 스터디에 없는 오늘로 내라고 하지 않고 까닭만 알린다', async () => {
    clock.mockReturnValue(IN_GRACE);
    installFakeApi({
      ...solvesApi([], []),
      [GRACE]: gracePage([graceStudy(9, '저녁 스터디')]),
      'POST /api/studies/9/self-reports': () => problem(409, '늦은 풀이를 받지 않아요. 오늘로 내 주세요.', 'PREVIOUS_DAY_NOT_OPEN'),
    });
    renderRoute('/solves');
    const report = await form();
    fireEvent.change(await report.findByLabelText('문제 번호'), { target: { value: '1000' } });
    fireEvent.click(report.getByRole('button', { name: '수동 인증 내기' }));

    const alert = await report.findByRole('alert');
    expect(alert.textContent).toContain('마지막 날은 이미 목표를 채웠거나');
    expect(alert.textContent).not.toContain('오늘로');
  });

  it('S27: 내는 사이 유예가 끝나 404가 오면 까닭을 알리고 목록에서 뺀다', async () => {
    clock.mockReturnValue(IN_GRACE);
    let studies = [graceStudy(9, '저녁 스터디')];
    installFakeApi({
      ...solvesApi([], [morning]),
      [GRACE]: () => json(gracePage(studies)),
      'POST /api/studies/9/self-reports': () => {
        studies = [];
        return problem(404, '스터디를 찾을 수 없어요.');
      },
    });
    renderRoute('/solves?study=9');
    const report = await form();
    expect((await report.findByLabelText<HTMLSelectElement>('스터디')).value).toBe('9');
    fireEvent.change(report.getByLabelText('문제 번호'), { target: { value: '1000' } });
    fireEvent.click(report.getByRole('button', { name: '수동 인증 내기' }));

    expect((await report.findByRole('alert')).textContent).toBe('저녁 스터디에는 더 낼 수 없어요. 유예가 끝났거나 스터디가 닫혔어요.');
    await waitFor(() => {
      expect(report.queryByRole('option', { name: /저녁 스터디/ })).toBeNull();
    });
  });

  it('S27: 하나뿐이던 나간 스터디가 404로 빠져 낼 스터디가 없어져도 까닭은 남는다 (CodeRabbit 리뷰)', async () => {
    clock.mockReturnValue(IN_GRACE);
    let studies = [graceStudy(9, '저녁 스터디')];
    installFakeApi({
      ...solvesApi([], []),
      [GRACE]: () => json(gracePage(studies)),
      'POST /api/studies/9/self-reports': () => {
        studies = [];
        return problem(404, '스터디를 찾을 수 없어요.');
      },
    });
    renderRoute('/solves');
    const report = await form();
    fireEvent.change(await report.findByLabelText('문제 번호'), { target: { value: '1000' } });
    fireEvent.click(report.getByRole('button', { name: '수동 인증 내기' }));

    expect(await report.findByText(/가입한 스터디가 없어요/)).toBeTruthy();
    expect(report.queryByRole('button', { name: '수동 인증 내기' })).toBeNull();
    expect(report.getByRole('alert').textContent).toBe('저녁 스터디에는 더 낼 수 없어요. 유예가 끝났거나 스터디가 닫혔어요.');
  });

  it('S27: 낸 뒤 유예가 끝나 낼 스터디가 없어져도 낸 안내와 철회는 남는다', async () => {
    clock.mockReturnValue(IN_GRACE);
    let studies = [graceStudy(9, '저녁 스터디')];
    installFakeApi({
      ...solvesApi([], []),
      [GRACE]: () => json(gracePage(studies)),
      'POST /api/studies/9/self-reports': () => {
        studies = [];
        return json(selfReport(33, { studyId: 9, studyDay: '2026-12-11' }), 201);
      },
    });
    renderRoute('/solves');
    const report = await form();
    fireEvent.change(await report.findByLabelText('문제 번호'), { target: { value: '1000' } });
    fireEvent.click(report.getByRole('button', { name: '수동 인증 내기' }));

    expect(await report.findByText(/가입한 스터디가 없어요/)).toBeTruthy();
    expect(report.getByRole('status').textContent).toContain('수동 인증을 냈어요: 12월 11일 · 저녁 스터디 · 백준 1000');
    expect(report.getByRole('button', { name: '철회' })).toBeTruthy();
  });

  it('S27: 유예가 남은 스터디도 50개를 넘으면 다음 쪽까지 받아 고를 수 있다 (목록 size 최대 50, CodeRabbit 리뷰)', async () => {
    clock.mockReturnValue(IN_GRACE);
    const first = Array.from({ length: 50 }, (_, index) => graceStudy(100 + index, `스터디 ${String(index + 1)}`));
    const fake = installFakeApi({
      ...solvesApi([], []),
      [GRACE]: (request: Request) =>
        json(new URL(request.url).searchParams.get('page') === '0' ? gracePage(first, 0, 2) : gracePage([graceStudy(200, '끝 스터디')], 1, 2)),
    });
    renderRoute('/solves?study=200');
    const report = await form();

    const select = await report.findByLabelText<HTMLSelectElement>('스터디');
    expect(select.value).toBe('200');
    expect(select.options).toHaveLength(51);
    expect(
      fake.requests
        .map((request) => new URL(request.url))
        .filter((url) => url.pathname === '/api/me/grace-studies')
        .map((url) => url.search),
    ).toEqual(['?page=0&size=50', '?page=1&size=50']);
  });

  it('S27: 두 목록을 받는 사이 다시 가입해 둘 다에 있으면 가입한 스터디로 본다 (CodeRabbit 리뷰)', async () => {
    clock.mockReturnValue(IN_GRACE);
    const fake = installFakeApi({
      ...solvesApi([], [evening]),
      [GRACE]: gracePage([graceStudy(2, '저녁 스터디')]),
      'POST /api/studies/2/self-reports': () => json(selfReport(33, { studyId: 2 }), 201),
    });
    renderRoute('/solves');
    const report = await form();

    expect((await report.findByLabelText<HTMLInputElement>('오늘 (12월 12일)')).checked).toBe(true);
    expect(report.getAllByRole('option', { name: /저녁 스터디/ }).map((option) => option.textContent)).toEqual(['저녁 스터디']);
    fireEvent.change(report.getByLabelText('문제 번호'), { target: { value: '1000' } });
    fireEvent.click(report.getByRole('button', { name: '수동 인증 내기' }));

    await report.findByText(/수동 인증을 냈어요/);
    expect(await bodyOf(fake, 'POST')).toEqual({ studyDay: '2026-12-12', platform: 'BOJ', problemNo: '1000' });
  });

  describe('나간 스터디를 아직 받는 중 (CodeRabbit 리뷰)', () => {
    const CHECKING = '나간 스터디를 확인하는 중…';

    /** 유예 목록의 응답을 테스트가 정한 때에 준다. */
    function slowGrace(studies: Schemas['MyStudyResponse'][]) {
      let respond: (response: Response) => void = () => undefined;
      const fake = installFakeApi({
        ...solvesApi([], studies),
        [GRACE]: () =>
          new Promise<Response>((resolve) => {
            respond = resolve;
          }),
        'POST /api/studies/1/self-reports': () => json(selfReport(33), 201),
      });
      const arrive = (left: Schemas['GraceStudyResponse'][]) =>
        act(async () => {
          respond(json(gracePage(left)));
          await Promise.resolve();
        });
      return { fake, arrive };
    }

    beforeEach(() => {
      clock.mockReturnValue(IN_GRACE);
    });

    it('S27: 가입한 스터디에는 기다리지 않고 낼 수 있고, 목록에서 아직 확인하는 중이라고 알린다', async () => {
      const { fake } = slowGrace([morning]);
      renderRoute('/solves');
      const report = await form();
      fireEvent.change(await report.findByLabelText('문제 번호'), { target: { value: '1000' } });
      expect(report.getByRole<HTMLOptionElement>('option', { name: CHECKING }).disabled).toBe(true);
      fireEvent.click(report.getByRole('button', { name: '수동 인증 내기' }));

      expect(await report.findByText('수동 인증을 냈어요: 12월 12일 · 알고리즘 아침반 · 백준 1000')).toBeTruthy();
      expect(fake.requests.some((request) => new URL(request.url).pathname === '/api/studies/1/self-reports')).toBe(true);
    });

    it('S27: 낸 뒤에는 나간 스터디도 다시 받되 기다리지 않아, 처음 받는 중이든 다시 받는 중이든 곧바로 하나 더 낼 수 있다', async () => {
      const { fake, arrive } = slowGrace([morning]);
      const asked = () => fake.requests.filter((request) => new URL(request.url).pathname === '/api/me/grace-studies').length;
      renderRoute('/solves');
      const report = await form();
      const submitOne = async () => {
        fireEvent.change(await report.findByLabelText('문제 번호'), { target: { value: '1000' } });
        const button = report.getByRole<HTMLButtonElement>('button', { name: '수동 인증 내기' });
        fireEvent.click(button);
        await report.findByText(/수동 인증을 냈어요/);
        await waitFor(() => {
          expect(button.disabled).toBe(false);
        });
      };

      await submitOne();
      expect(asked()).toBe(1);

      await arrive([]);
      await submitOne();
      expect(asked()).toBe(2);
    });

    it('S27: 나간 스터디가 오면 저절로 골라 둔 스터디 대신 다시 고르게 한다. 직접 고른 스터디와 쓰던 값은 그대로다', async () => {
      const { arrive } = slowGrace([morning]);
      const view = renderRoute('/solves');
      const report = await form();
      const select = await report.findByLabelText<HTMLSelectElement>('스터디');
      expect(select.value).toBe('1');
      fireEvent.change(report.getByLabelText('문제 번호'), { target: { value: '1000' } });

      await arrive([graceStudy(9, '저녁 스터디')]);

      expect(await report.findByRole('option', { name: '저녁 스터디 (12월 11일까지)' })).toBeTruthy();
      expect(report.queryByRole('option', { name: CHECKING })).toBeNull();
      expect(select.value).toBe('');
      expect(report.getByLabelText<HTMLInputElement>('문제 번호').value).toBe('1000');
      view.unmount();

      const again = slowGrace([morning, evening]);
      renderRoute('/solves');
      const second = await form();
      const picked = await second.findByLabelText<HTMLSelectElement>('스터디');
      fireEvent.change(picked, { target: { value: '1' } });
      await again.arrive([graceStudy(9, '주말 스터디')]);

      await second.findByRole('option', { name: '주말 스터디 (12월 11일까지)' });
      expect(picked.value).toBe('1');
    });

    it('S27: 주소의 스터디가 가입한 스터디에 없으면 다른 스터디를 대신 골라 두지 않고, 나간 스터디로 오면 고른다', async () => {
      const { arrive } = slowGrace([morning]);
      renderRoute('/solves?study=9');
      const report = await form();
      const select = await report.findByLabelText<HTMLSelectElement>('스터디');
      expect(select.value).toBe('');
      expect(select.selectedOptions[0]?.textContent).toBe('스터디를 고르세요');

      await arrive([graceStudy(9, '저녁 스터디')]);

      expect(await report.findByLabelText('어제 (12월 11일, 유예 중)')).toBeTruthy();
      expect(select.value).toBe('9');
    });

    it('S27: 가입한 스터디가 없으면 다 받을 때까지 없다고 하지 않는다', async () => {
      const { arrive } = slowGrace([]);
      renderRoute('/solves');
      const report = await form();
      await screen.findByText('아직 받은 풀이가 없어요.');
      expect(report.queryByText(/가입한 스터디가 없어요/)).toBeNull();

      await arrive([]);

      expect(await report.findByText(/가입한 스터디가 없어요/)).toBeTruthy();
    });
  });

  it('S27: 나간 스터디에는 이의를 낼 수 없어, 판정이 끝났다고 거절돼도 이의를 안내하지 않는다 (api.md 이의)', async () => {
    clock.mockReturnValue(IN_GRACE);
    installFakeApi({
      ...solvesApi([], []),
      [GRACE]: gracePage([graceStudy(9, '저녁 스터디')]),
      'POST /api/studies/9/self-reports': () => problem(409, '판정이 끝났어요.', 'STUDY_DAY_JUDGED'),
    });
    renderRoute('/solves');
    const report = await form();
    fireEvent.change(await report.findByLabelText('문제 번호'), { target: { value: '1000' } });
    fireEvent.click(report.getByRole('button', { name: '수동 인증 내기' }));

    expect((await report.findByRole('alert')).textContent).toBe('저녁 스터디에는 더 낼 수 없어요. 유예가 끝났거나 스터디가 닫혔어요.');
    expect(screen.queryByRole('link', { name: '이의함에서 신청하기' })).toBeNull();
  });
});

describe('하루가 바뀐 뒤 (화면 7 수동 인증, R7 오늘·유예 중인 전날, CodeRabbit 리뷰)', () => {
  /** 12/12의 하루가 끝난 뒤 서버가 주는 목록: 오늘은 12/13이다. */
  const nextDay = study(1, '알고리즘 아침반', { today: myToday({ studyDay: '2026-12-13', endsAt: '2026-12-13T15:00:00Z' }) });

  /** GET /api/studies가 처음에는 첫째를, 그 뒤로는 둘째를 준다. 몇 번 불렀는지 센다. */
  function listThen(first: typeof morning, then: typeof morning) {
    const calls = { count: 0 };
    const route = () => {
      calls.count += 1;
      return json(studyPage([calls.count === 1 ? first : then]));
    };
    return { calls, route };
  }

  function listRequestsBeforePost(fake: { requests: Request[] }): number {
    const post = fake.requests.findIndex((request) => request.method === 'POST');
    return fake.requests
      .slice(0, post === -1 ? undefined : post)
      .filter((request) => new URL(request.url).pathname === '/api/studies').length;
  }

  it('S16: 화면을 연 뒤 보이는 오늘이 끝났으면 내기 전에 목록을 다시 받고, 오늘이 바뀌었으면 보내지 않고 새 오늘을 보여 준다', async () => {
    const list = listThen(morning, nextDay);
    const fake = installFakeApi({
      ...solvesApi([]),
      'GET /api/studies': list.route,
      'POST /api/studies/1/self-reports': () => json(selfReport(31), 201),
    });

    renderRoute('/solves');

    const form = await screen.findByRole('region', { name: '수동 인증' });
    await within(form).findByLabelText('오늘 (12월 12일)');
    clock.mockReturnValue(Date.parse('2026-12-12T15:01:00Z')); // 12/12(한국 시간 0시 기준)의 마감이 지났다
    fireEvent.change(within(form).getByLabelText('문제 번호'), { target: { value: '1000' } });
    fireEvent.click(within(form).getByRole('button', { name: '수동 인증 내기' }));

    expect(await within(form).findByText('날짜가 바뀌었어요. 날짜를 확인하고 다시 내 주세요.')).toBeTruthy();
    expect(await within(form).findByLabelText('오늘 (12월 13일)')).toBeTruthy();
    expect(fake.requests.some((request) => request.method === 'POST')).toBe(false);
  });

  it('S16: 기기 시계가 앞서 오늘이 끝난 줄 알아도 다시 받은 목록의 오늘이 그대로면 그대로 낸다', async () => {
    const list = listThen(morning, morning);
    const fake = installFakeApi({
      ...solvesApi([]),
      'GET /api/studies': list.route,
      'POST /api/studies/1/self-reports': () => json(selfReport(31), 201),
    });

    renderRoute('/solves');

    const form = await screen.findByRole('region', { name: '수동 인증' });
    await within(form).findByLabelText('오늘 (12월 12일)');
    clock.mockReturnValue(Date.parse('2026-12-12T15:01:00Z'));
    fireEvent.change(within(form).getByLabelText('문제 번호'), { target: { value: '1000' } });
    fireEvent.click(within(form).getByRole('button', { name: '수동 인증 내기' }));

    expect(await within(form).findByText('수동 인증을 냈어요: 12월 12일 · 알고리즘 아침반 · 백준 1000')).toBeTruthy();
    expect(listRequestsBeforePost(fake)).toBe(2);
  });

  it('S16: 보이는 오늘이 끝나지 않았으면 내기 전에 목록을 다시 받지 않는다', async () => {
    const list = listThen(morning, morning);
    const fake = installFakeApi({
      ...solvesApi([]),
      'GET /api/studies': list.route,
      'POST /api/studies/1/self-reports': () => json(selfReport(31), 201),
    });

    renderRoute('/solves');

    const form = await screen.findByRole('region', { name: '수동 인증' });
    await within(form).findByLabelText('오늘 (12월 12일)');
    fireEvent.change(within(form).getByLabelText('문제 번호'), { target: { value: '1000' } });
    fireEvent.click(within(form).getByRole('button', { name: '수동 인증 내기' }));

    expect(await within(form).findByText('수동 인증을 냈어요: 12월 12일 · 알고리즘 아침반 · 백준 1000')).toBeTruthy();
    expect(listRequestsBeforePost(fake)).toBe(1);
  });

  it('S16: 다시 받은 목록에 고른 스터디가 없으면(다른 곳에서 나감 등) 날짜 안내 대신 그대로 보내 서버 안내를 보여 준다 (spec-reviewer)', async () => {
    const list = listThen(morning, study(2, '다른 스터디'));
    const fake = installFakeApi({
      ...solvesApi([]),
      'GET /api/studies': list.route,
      'POST /api/studies/1/self-reports': () => problem(403, '이 스터디의 멤버가 아니에요.'),
    });

    renderRoute('/solves');

    const form = await screen.findByRole('region', { name: '수동 인증' });
    await within(form).findByLabelText('오늘 (12월 12일)');
    clock.mockReturnValue(Date.parse('2026-12-12T15:01:00Z'));
    fireEvent.change(within(form).getByLabelText('문제 번호'), { target: { value: '1000' } });
    fireEvent.click(within(form).getByRole('button', { name: '수동 인증 내기' }));

    expect(await within(form).findByText('이 스터디의 멤버가 아니에요.')).toBeTruthy();
    expect(within(form).queryByText('날짜가 바뀌었어요. 날짜를 확인하고 다시 내 주세요.')).toBeNull();
    expect(fake.requests.some((request) => request.method === 'POST')).toBe(true);
  });

  it('S16: 서버가 고른 날로 낼 수 없다고 거절하면(400) 서버 안내를 보여 주고 목록을 다시 받아 새 오늘을 보여 준다 (기기 시계가 늦은 경우)', async () => {
    const list = listThen(morning, nextDay);
    installFakeApi({
      ...solvesApi([]),
      'GET /api/studies': list.route,
      'POST /api/studies/1/self-reports': () => problem(400, '수동 인증은 오늘, 또는 유예 중인 전날만 할 수 있어요.'),
    });

    renderRoute('/solves');

    const form = await screen.findByRole('region', { name: '수동 인증' });
    await within(form).findByLabelText('오늘 (12월 12일)');
    fireEvent.change(within(form).getByLabelText('문제 번호'), { target: { value: '1000' } });
    fireEvent.click(within(form).getByRole('button', { name: '수동 인증 내기' }));

    expect(await within(form).findByText('수동 인증은 오늘, 또는 유예 중인 전날만 할 수 있어요.')).toBeTruthy();
    expect(await within(form).findByLabelText('오늘 (12월 13일)')).toBeTruthy();
  });
});

describe('스터디 목록을 받지 못했을 때 (화면 7 수동 인증)', () => {
  const STALE = '스터디 목록을 새로 불러오지 못했어요. 아래는 마지막으로 받은 내용이라 지금과 다를 수 있어요.';

  /** failing이 참인 동안 GET /api/studies가 실패한다. */
  function flakyList(studies = [morning]) {
    const list = { failing: false };
    return {
      list,
      routes: {
        ...solvesApi([]),
        'GET /api/studies': () => (list.failing ? problem(500, '서버 오류') : json(studyPage(studies))),
      },
    };
  }

  function typed(form: HTMLElement): string[] {
    return ['스터디', '플랫폼', '문제 번호', '증거 링크 (선택)', '메모 (선택)'].map(
      (label) => within(form).getByLabelText<HTMLInputElement>(label).value,
    );
  }

  it('S16: 처음부터 받지 못하면 수동 인증 대신 안내를 보여 준다', async () => {
    const { list, routes } = flakyList();
    list.failing = true;
    installFakeApi(routes);

    renderRoute('/solves');

    const form = await screen.findByRole('region', { name: '수동 인증' });
    expect(await within(form).findByText('서버 오류')).toBeTruthy();
    expect(within(form).queryByRole('button', { name: '수동 인증 내기' })).toBeNull();
  });

  it('S16: 다시 받지 못해도 쓰던 수동 인증은 그대로 남는다. 옛 목록이라고 알리고, 다시 불러오면 안내만 사라진다', async () => {
    const { list, routes } = flakyList([morning, evening]);
    installFakeApi(routes);
    const { queryClient } = renderRoute('/solves');
    const form = await screen.findByRole('region', { name: '수동 인증' });
    fireEvent.change(await within(form).findByLabelText('스터디'), { target: { value: '2' } });
    fireEvent.change(within(form).getByLabelText('플랫폼'), { target: { value: 'PROGRAMMERS' } });
    fireEvent.change(within(form).getByLabelText('문제 번호'), { target: { value: '42576' } });
    fireEvent.change(within(form).getByLabelText('증거 링크 (선택)'), { target: { value: 'https://example.com/1' } });
    fireEvent.change(within(form).getByLabelText('메모 (선택)'), { target: { value: '해시로 풀었어요' } });
    const written = ['2', 'PROGRAMMERS', '42576', 'https://example.com/1', '해시로 풀었어요'];

    list.failing = true;
    await act(async () => {
      await queryClient.invalidateQueries({ queryKey: ['studies'] });
    });

    expect(await within(form).findByText(STALE)).toBeTruthy();
    expect(typed(form)).toEqual(written);

    list.failing = false;
    fireEvent.click(within(form).getByRole('button', { name: '다시 불러오기' }));

    await waitFor(() => {
      expect(within(form).queryByText(STALE)).toBeNull();
    });
    expect(typed(form)).toEqual(written);
  });

  it('S16: 낸 뒤 목록을 다시 받지 못해도 냈다는 안내와 철회가 남는다', async () => {
    const { list, routes } = flakyList();
    installFakeApi({
      ...routes,
      'POST /api/studies/1/self-reports': () => {
        list.failing = true;
        return json(selfReport(31), 201);
      },
    });

    renderRoute('/solves');

    const form = await screen.findByRole('region', { name: '수동 인증' });
    fireEvent.change(await within(form).findByLabelText('문제 번호'), { target: { value: '1000' } });
    fireEvent.click(within(form).getByRole('button', { name: '수동 인증 내기' }));

    expect(await within(form).findByText(STALE)).toBeTruthy();
    expect(within(form).getByText('수동 인증을 냈어요: 12월 12일 · 알고리즘 아침반 · 백준 1000')).toBeTruthy();
    expect(within(form).getByRole('button', { name: '철회' })).toBeTruthy();
  });

  it('S16: 하루가 끝나 내기 전에 목록을 다시 받다가 실패하면 보내지 않고, 쓰던 내용이 남아 다시 누르면 낸다', async () => {
    const { list, routes } = flakyList();
    const fake = installFakeApi({ ...routes, 'POST /api/studies/1/self-reports': () => json(selfReport(31), 201) });

    renderRoute('/solves');

    const form = await screen.findByRole('region', { name: '수동 인증' });
    await within(form).findByLabelText('오늘 (12월 12일)');
    clock.mockReturnValue(Date.parse('2026-12-12T15:01:00Z')); // 12/12(한국 시간 0시 기준)의 마감이 지났다
    fireEvent.change(within(form).getByLabelText('문제 번호'), { target: { value: '1000' } });
    list.failing = true;
    fireEvent.click(within(form).getByRole('button', { name: '수동 인증 내기' }));

    expect(await within(form).findByText(STALE)).toBeTruthy();
    expect(await within(form).findByText('서버 오류')).toBeTruthy();
    expect(within(form).getByLabelText<HTMLInputElement>('문제 번호').value).toBe('1000');
    expect(fake.requests.some((request) => request.method === 'POST')).toBe(false);

    list.failing = false;
    fireEvent.click(within(form).getByRole('button', { name: '수동 인증 내기' }));

    expect(await within(form).findByText('수동 인증을 냈어요: 12월 12일 · 알고리즘 아침반 · 백준 1000')).toBeTruthy();
    expect(within(form).queryByText(STALE)).toBeNull();
  });
});

describe('목록에서 수동 인증 철회 (화면 7, api.md 4.4 내 풀이 selfReport, 사람이 정함 2026-12-12 "한 번 더 묻기")', () => {
  /** 스터디 2에 낸 인정된 수동 인증(31)의 풀이 기록(7). 철회 경로가 스터디 id를 selfReport에서 읽는지 보려고 스터디 2로 둔다. */
  const reported = mySolve(7, {
    source: 'SELF_REPORT',
    problemNo: '1001',
    title: null,
    receivedAt: '2026-12-12T05:00:00Z',
    selfReport: { id: 31, studyId: 2, studyDay: '2026-12-12', status: 'ACCEPTED' },
  });
  const DELETE_PATH = 'DELETE /api/studies/2/self-reports/31';

  /** 철회하면 서버처럼 풀이 기록은 인증에 쓰지 않음, 수동 인증은 철회함이 된다 (SelfReportService#withdraw). */
  function withdrawApi(rows: Solve[]) {
    let current = rows;
    return {
      ...solvesApi([]),
      'GET /api/me/solves': () => json(solvePage(current)),
      [DELETE_PATH]: () => {
        current = current.map((row) =>
          row.selfReport?.id === 31
            ? { ...row, status: 'IGNORED' as const, selfReport: { ...row.selfReport, status: 'WITHDRAWN' as const } }
            : row,
        );
        return new Response(null, { status: 204 });
      },
    };
  }

  function deletes(fake: { requests: Request[] }): number {
    return fake.requests.filter((request) => request.method === 'DELETE').length;
  }

  it('S16: 인정된 수동 인증 줄의 철회를 누르면 한 번 더 묻고, 철회하면 그 스터디의 수동 인증을 철회해 철회함으로 바뀐다', async () => {
    const fake = installFakeApi(withdrawApi([reported, mySolve(1)]));

    renderRoute('/solves');

    await screen.findByText('백준 1001');
    const row = solveRow('백준 1001');
    fireEvent.click(within(row).getByRole('button', { name: '철회' }));

    expect(within(row).getByText(/정말 철회할까요\?/)).toBeTruthy();
    expect(deletes(fake)).toBe(0);
    fireEvent.click(within(row).getByRole('button', { name: '철회' }));

    expect(await within(solveRow('백준 1001')).findByText('철회함')).toBeTruthy();
    expect(within(solveRow('백준 1001')).getByText('인증에 쓰지 않음')).toBeTruthy();
    expect(within(solveRow('백준 1001')).queryByRole('button', { name: '철회' })).toBeNull();
    expect(fake.requests.find((request) => request.method === 'DELETE')?.url).toMatch(/\/api\/studies\/2\/self-reports\/31$/);
    expect(deletes(fake)).toBe(1);
  });

  it('S16: 그대로 두기를 누르면 보내지 않고 묻기 전으로 돌아간다', async () => {
    const fake = installFakeApi(withdrawApi([reported]));

    renderRoute('/solves');

    await screen.findByText('백준 1001');
    const row = solveRow('백준 1001');
    fireEvent.click(within(row).getByRole('button', { name: '철회' }));
    fireEvent.click(within(row).getByRole('button', { name: '그대로 두기' }));

    expect(within(row).queryByText(/정말 철회할까요\?/)).toBeNull();
    expect(within(row).getByRole('button', { name: '철회' })).toBeTruthy();
    expect(deletes(fake)).toBe(0);
  });

  it('S16: GitHub 풀이와 이미 철회한 수동 인증 줄에는 철회가 없고, 철회한 줄은 철회함을 보여 준다', async () => {
    installFakeApi(
      withdrawApi([
        mySolve(1),
        mySolve(8, {
          source: 'SELF_REPORT',
          status: 'IGNORED',
          problemNo: '2557',
          title: null,
          selfReport: { id: 32, studyId: 1, studyDay: '2026-12-11', status: 'WITHDRAWN' },
        }),
      ]),
    );

    renderRoute('/solves');

    await screen.findByText('백준 2557');
    expect(within(solveRow('백준 1000 A+B')).queryByRole('button', { name: '철회' })).toBeNull();
    const withdrawn = solveRow('백준 2557');
    expect(within(withdrawn).getByText('철회함')).toBeTruthy();
    expect(within(withdrawn).queryByRole('button', { name: '철회' })).toBeNull();
  });

  it('S22: 반대가 인정돼 빠진 수동 인증은 까닭을 보여 주고 철회가 없다', async () => {
    installFakeApi(
      withdrawApi([
        mySolve(8, {
          source: 'SELF_REPORT',
          status: 'IGNORED',
          problemNo: '2557',
          title: null,
          selfReport: { id: 32, studyId: 1, studyDay: '2026-12-11', status: 'REJECTED' },
        }),
      ]),
    );

    renderRoute('/solves');

    await screen.findByText('백준 2557');
    const rejected = solveRow('백준 2557');
    expect(within(rejected).getByRole('link', { name: '반대가 인정돼 세지 않음' }).getAttribute('href')).toBe('/studies/1/appeals');
    expect(within(rejected).queryByRole('button', { name: '철회' })).toBeNull();
  });

  it('S16: 철회를 보내는 동안에는 철회 버튼을 끈다', async () => {
    installFakeApi({ ...withdrawApi([reported]), [DELETE_PATH]: () => new Promise<Response>(() => undefined) });

    renderRoute('/solves');

    await screen.findByText('백준 1001');
    const row = solveRow('백준 1001');
    fireEvent.click(within(row).getByRole('button', { name: '철회' }));
    fireEvent.click(within(row).getByRole('button', { name: '철회' }));

    await waitFor(() => {
      expect(within(row).getByRole<HTMLButtonElement>('button', { name: '철회' }).disabled).toBe(true);
    });
  });

  it('S16: 철회가 거절되면(409 SELF_REPORT_DAY_JUDGED) 그 줄에 서버 안내만 보여 주고 이의 안내는 없다 (api.md 4.4)', async () => {
    installFakeApi({
      ...withdrawApi([reported]),
      [DELETE_PATH]: () => problem(409, '판정이 끝난 날의 수동 인증은 철회할 수 없어요.', 'SELF_REPORT_DAY_JUDGED'),
    });

    renderRoute('/solves');

    await screen.findByText('백준 1001');
    const row = solveRow('백준 1001');
    fireEvent.click(within(row).getByRole('button', { name: '철회' }));
    fireEvent.click(within(row).getByRole('button', { name: '철회' }));

    expect(await within(row).findByText('판정이 끝난 날의 수동 인증은 철회할 수 없어요.')).toBeTruthy();
    expect(within(row).queryByText(/이의/)).toBeNull();
  });
});

describe('철회한 수동 인증은 낸 직후 안내와 목록이 함께 본다 (PR #82 CodeRabbit 리뷰)', () => {
  /** 스터디 1에 낸 수동 인증(31)과 그 풀이 기록(7). 낸 직후 안내와 아래 목록이 같은 인증을 가리킨다. */
  const submittedReport = selfReport(31, { problemNo: '1001' });
  const submittedRow = mySolve(7, {
    source: 'SELF_REPORT',
    problemNo: '1001',
    title: null,
    receivedAt: '2026-12-12T05:00:00Z',
    selfReport: { id: 31, studyId: 1, studyDay: '2026-12-12', status: 'ACCEPTED' },
  });
  /** 스터디 2에 낸 인정된 수동 인증(32)의 풀이 기록(9). 목록에서만 철회한다. */
  const listReported = mySolve(9, {
    source: 'SELF_REPORT',
    problemNo: '1002',
    title: null,
    receivedAt: '2026-12-12T05:00:00Z',
    selfReport: { id: 32, studyId: 2, studyDay: '2026-12-12', status: 'ACCEPTED' },
  });

  /**
   * 내면 목록에 그 풀이 기록이 생기고, 철회하면 서버처럼 인증에 쓰지 않음·철회함이 된다.
   * failAfterWithdraw면 철회 뒤 내 풀이 다시 받기가 실패한다(철회 자체는 성공).
   */
  function submitAndWithdrawApi({ failAfterWithdraw = false } = {}) {
    let rows: Solve[] = [mySolve(1)];
    let withdrawn = false;
    return {
      ...solvesApi([]),
      'GET /api/me/solves': () =>
        withdrawn && failAfterWithdraw ? problem(500, '잠시 뒤 다시 시도해 주세요.') : json(solvePage(rows)),
      'POST /api/studies/1/self-reports': () => {
        rows = [submittedRow, ...rows];
        return json(submittedReport, 201);
      },
      'DELETE /api/studies/1/self-reports/31': () => {
        withdrawn = true;
        rows = rows.map((row) =>
          row.selfReport?.id === 31
            ? { ...row, status: 'IGNORED' as const, selfReport: { ...row.selfReport, status: 'WITHDRAWN' as const } }
            : row,
        );
        return new Response(null, { status: 204 });
      },
    };
  }

  function deletes(fake: { requests: Request[] }): number {
    return fake.requests.filter((request) => request.method === 'DELETE').length;
  }

  /** 스터디 1에 백준 1001을 내고, 낸 직후 안내와 목록의 그 줄이 보일 때까지 기다린다. */
  async function submit1001(): Promise<HTMLElement> {
    const form = await screen.findByRole('region', { name: '수동 인증' });
    await within(form).findByLabelText('오늘 (12월 12일)');
    fireEvent.change(within(form).getByLabelText('문제 번호'), { target: { value: '1001' } });
    fireEvent.click(within(form).getByRole('button', { name: '수동 인증 내기' }));
    await within(form).findByText('수동 인증을 냈어요: 12월 12일 · 알고리즘 아침반 · 백준 1001');
    await screen.findByText('백준 1001');
    return form;
  }

  it('S16: 낸 뒤 아래 목록에서 그 인증을 철회하면 낸 직후 안내도 철회했다고 바뀌고 안내의 철회 버튼이 사라진다', async () => {
    const fake = installFakeApi(submitAndWithdrawApi());

    renderRoute('/solves');

    const form = await submit1001();
    const row = solveRow('백준 1001');
    fireEvent.click(within(row).getByRole('button', { name: '철회' }));
    fireEvent.click(within(row).getByRole('button', { name: '철회' }));

    expect(await within(form).findByText('수동 인증을 철회했어요.')).toBeTruthy();
    expect(within(form).queryByRole('button', { name: '철회' })).toBeNull();
    expect(deletes(fake)).toBe(1);
  });

  it('S16: 목록에서 철회한 뒤 내 풀이를 다시 받지 못해도 그 줄은 철회함이고 철회 버튼이 없다', async () => {
    let gets = 0;
    const fake = installFakeApi({
      ...solvesApi([]),
      // 처음 받기만 성공하고, 철회 뒤 다시 받기는 실패한다(철회 자체는 성공)
      'GET /api/me/solves': () => {
        gets += 1;
        return gets === 1 ? json(solvePage([listReported])) : problem(500, '잠시 뒤 다시 시도해 주세요.');
      },
      'DELETE /api/studies/2/self-reports/32': () => new Response(null, { status: 204 }),
    });

    renderRoute('/solves');

    await screen.findByText('백준 1002');
    const row = solveRow('백준 1002');
    fireEvent.click(within(row).getByRole('button', { name: '철회' }));
    fireEvent.click(within(row).getByRole('button', { name: '철회' }));

    expect(await within(solveRow('백준 1002')).findByText('철회함')).toBeTruthy();
    expect(within(solveRow('백준 1002')).getByText('인증에 쓰지 않음')).toBeTruthy();
    expect(within(solveRow('백준 1002')).queryByRole('button', { name: '철회' })).toBeNull();
    expect(deletes(fake)).toBe(1);
  });

  it('S16: 낸 직후 안내에서 철회한 뒤 내 풀이를 다시 받지 못해도 목록의 그 줄은 철회함이고 철회 버튼이 없다', async () => {
    const fake = installFakeApi(submitAndWithdrawApi({ failAfterWithdraw: true }));

    renderRoute('/solves');

    const form = await submit1001();
    expect(within(solveRow('백준 1001')).getByRole('button', { name: '철회' })).toBeTruthy();
    fireEvent.click(within(form).getByRole('button', { name: '철회' }));

    expect(await within(form).findByText('수동 인증을 철회했어요.')).toBeTruthy();
    expect(await within(solveRow('백준 1001')).findByText('철회함')).toBeTruthy();
    expect(within(solveRow('백준 1001')).queryByRole('button', { name: '철회' })).toBeNull();
    expect(deletes(fake)).toBe(1);
  });

  it('S16: 낸 직후 안내의 철회가 실패한 뒤 목록에서 같은 인증을 철회하면 안내는 철회했다고만 보이고 실패 안내는 사라진다', async () => {
    const api = submitAndWithdrawApi();
    let attempts = 0;
    const fake = installFakeApi({
      ...api,
      // 첫 철회(안내)는 서버 오류, 다음 철회(목록)는 성공한다
      'DELETE /api/studies/1/self-reports/31': () => {
        attempts += 1;
        return attempts === 1 ? problem(500, '잠시 뒤 다시 시도해 주세요.') : api['DELETE /api/studies/1/self-reports/31']();
      },
    });

    renderRoute('/solves');

    const form = await submit1001();
    fireEvent.click(within(form).getByRole('button', { name: '철회' }));
    expect(await within(form).findByText('잠시 뒤 다시 시도해 주세요.')).toBeTruthy();
    const row = solveRow('백준 1001');
    fireEvent.click(within(row).getByRole('button', { name: '철회' }));
    fireEvent.click(within(row).getByRole('button', { name: '철회' }));

    expect(await within(form).findByText('수동 인증을 철회했어요.')).toBeTruthy();
    expect(within(form).queryByText('잠시 뒤 다시 시도해 주세요.')).toBeNull();
    expect(within(form).queryByRole('alert')).toBeNull();
    expect(deletes(fake)).toBe(2);
  });

  it('S16: 철회한 뒤 새로 내면 낸 직후 안내는 새 인증을 가리키고 철회할 수 있다', async () => {
    installFakeApi({
      ...submitAndWithdrawApi(),
      'POST /api/studies/1/self-reports': async (request: Request) => {
        const body = (await request.clone().json()) as { problemNo: string };
        return body.problemNo === '1001'
          ? json(submittedReport, 201)
          : json(selfReport(33, { problemNo: body.problemNo }), 201);
      },
    });

    renderRoute('/solves');

    const form = await screen.findByRole('region', { name: '수동 인증' });
    await within(form).findByLabelText('오늘 (12월 12일)');
    fireEvent.change(within(form).getByLabelText('문제 번호'), { target: { value: '1001' } });
    fireEvent.click(within(form).getByRole('button', { name: '수동 인증 내기' }));
    fireEvent.click(await within(form).findByRole('button', { name: '철회' }));
    await within(form).findByText('수동 인증을 철회했어요.');

    fireEvent.change(within(form).getByLabelText('문제 번호'), { target: { value: '1002' } });
    fireEvent.click(within(form).getByRole('button', { name: '수동 인증 내기' }));

    expect(await within(form).findByText('수동 인증을 냈어요: 12월 12일 · 알고리즘 아침반 · 백준 1002')).toBeTruthy();
    expect(within(form).queryByText('수동 인증을 철회했어요.')).toBeNull();
    expect(within(form).getByRole('button', { name: '철회' })).toBeTruthy();
  });
});

describe('판정된 날의 이의 안내 (api.md 4.4 STUDY_DAY_JUDGED)', () => {
  const JUDGED_NOTICE = '이미 판정이 끝난 날이라 풀이를 더할 수 없어요. 판정을 바로잡으려면 이의를 신청해야 해요.';

  it('S16: 확인 대기 지정이 STUDY_DAY_JUDGED로 거절되면 서버 문장과 관계없이 화면이 이의 안내를 보여 준다 (code로 가름)', async () => {
    installFakeApi({
      ...solvesApi([pending]),
      'PATCH /api/me/solves/5': () => problem(409, '판정된 날이에요.', 'STUDY_DAY_JUDGED'),
    });

    renderRoute('/solves');

    await screen.findByText('solutions/unknown.py');
    const row = solveRow('solutions/unknown.py');
    fireEvent.change(within(row).getByLabelText('문제 번호'), { target: { value: '1000' } });
    fireEvent.click(within(row).getByRole('button', { name: '지정' }));

    expect(await within(row).findByText(JUDGED_NOTICE)).toBeTruthy();
    expect(within(row).queryByText('판정된 날이에요.')).toBeNull();
  });

  it('S16: 수동 인증이 STUDY_DAY_JUDGED로 거절되면 화면이 이의 안내를 보여 준다', async () => {
    installFakeApi({
      ...solvesApi([]),
      'POST /api/studies/1/self-reports': () => problem(409, '판정된 날이에요.', 'STUDY_DAY_JUDGED'),
    });

    renderRoute('/solves');

    const form = await screen.findByRole('region', { name: '수동 인증' });
    await within(form).findByLabelText('오늘 (12월 12일)');
    fireEvent.change(within(form).getByLabelText('문제 번호'), { target: { value: '1000' } });
    fireEvent.click(within(form).getByRole('button', { name: '수동 인증 내기' }));

    expect(await within(form).findByText(JUDGED_NOTICE)).toBeTruthy();
  });

  it('S22: 판정된 날에 낸 수동 인증이 거절되면 그날이 채워진 이의함으로 갈 수 있다. 혼자 쓰기 스터디면 링크가 없다 (R15)', async () => {
    const judged = { 'POST /api/studies/1/self-reports': () => problem(409, '판정된 날이에요.', 'STUDY_DAY_JUDGED') };
    const submit = async () => {
      const form = await screen.findByRole('region', { name: '수동 인증' });
      await within(form).findByLabelText('오늘 (12월 12일)');
      fireEvent.change(within(form).getByLabelText('문제 번호'), { target: { value: '1000' } });
      fireEvent.click(within(form).getByRole('button', { name: '수동 인증 내기' }));
      await within(form).findByText(JUDGED_NOTICE);
      return within(form);
    };
    installFakeApi({ ...solvesApi([]), ...judged });
    const group = renderRoute('/solves');
    expect((await submit()).getByRole('link', { name: '이의함에서 신청하기' }).getAttribute('href')).toBe('/studies/1/appeals?day=2026-12-12');
    group.unmount();

    installFakeApi({ ...solvesApi([], [{ ...morning, mode: 'SOLO' }]), ...judged });
    renderRoute('/solves');
    expect((await submit()).queryByRole('link', { name: '이의함에서 신청하기' })).toBeNull();
  });
});

describe('로그아웃과 캐시', () => {
  it('S16: 로그아웃하면 내 풀이 조회 결과도 캐시에서 지운다 (다른 사람의 데이터가 남지 않게)', async () => {
    let loggedIn = true;
    installFakeApi({
      ...solvesApi([mySolve(4, { platform: 'BOJ', problemNo: '1000', title: 'A+B' })]),
      'GET /api/me': () => (loggedIn ? json(me) : loggedOut()),
      'POST /logout': () => {
        loggedIn = false;
        return new Response(null, { status: 204 });
      },
    });

    const { queryClient } = renderRoute('/solves');

    await screen.findByText('백준 1000 A+B');
    fireEvent.click(screen.getByRole('button', { name: '로그아웃' }));

    expect(await screen.findByRole('link', { name: 'GitHub로 로그인' })).toBeTruthy();
    expect(queryClient.getQueryCache().findAll({ queryKey: ['me', 'solves'] })).toHaveLength(0);
    expect(queryClient.getQueryCache().findAll({ queryKey: ['studies'] })).toHaveLength(0);
  });
});
