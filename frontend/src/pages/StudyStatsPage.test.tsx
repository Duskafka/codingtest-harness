import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import type { Schemas } from '../api/client';
import { installFakeApi, json, loggedOut, problem } from '../test/fakeApi';
import { calendarDays, me, memberStats, studyDetail } from '../test/fixtures';
import { renderRoute } from '../test/render';

type Stats = Schemas['MemberStatsResponse'];

const PATH = '/studies/1/stats';
const STATS = 'GET /api/studies/1/stats';
const detail = studyDetail(1, '알고리즘 아침반', { myRole: 'MEMBER', ownerUserId: 8 });

/** 요청의 userId·month를 보고 답하는 통계 API. */
function statsApi(answer: (query: { userId: string | null; month: string | null }) => Response | Stats) {
  return {
    'GET /api/me': me,
    'GET /api/studies/1': detail,
    [STATS]: (request: Request) => {
      const query = new URL(request.url).searchParams;
      const body = answer({ userId: query.get('userId'), month: query.get('month') });
      return body instanceof Response ? body : json(body);
    },
  };
}

function statsQueries(requests: Request[]) {
  return requests.filter((request) => request.url.includes('/stats')).map((request) => new URL(request.url).search);
}

/** 달력의 하루 칸. */
function dayCell(table: HTMLElement, label: string) {
  const cell = within(table).getByLabelText(label).closest('td');
  if (cell === null) {
    throw new Error(`달력에 ${label} 칸이 없다`);
  }
  return cell;
}

describe('기록·통계 (화면 13, /studies/{id}/stats, 사람이 정함 2026-12-23)', () => {
  it('S26: 내 지금 스트릭과 가장 긴 스트릭, 플랫폼마다 센 풀이를 보여 준다', async () => {
    const { requests } = installFakeApi(
      statsApi(() =>
        memberStats({
          currentStreak: 3,
          longestStreak: 12,
          platforms: [
            { platform: 'BOJ', count: 9 },
            { platform: 'PROGRAMMERS', count: 3 },
          ],
        }),
      ),
    );

    renderRoute(PATH);

    const streak = within(await screen.findByRole('region', { name: '스트릭' }));
    expect(streak.getByText('지금').nextSibling?.textContent).toBe('3일');
    expect(streak.getByText('가장 긴').nextSibling?.textContent).toBe('12일');
    const rows = within(screen.getByRole('list', { name: '플랫폼' })).getAllByRole('listitem');
    expect(rows.map((row) => row.textContent)).toEqual(['백준9문제75%', '프로그래머스3문제25%']);
    expect(screen.getByRole('heading', { name: '알고리즘 아침반', level: 1 })).toBeTruthy();
    expect(statsQueries(requests)).toEqual(['']);
  });

  it('S26: 달력은 판정 결과와 판정하지 않는 날을 칸마다 글자로 가른다. 첫 줄은 월요일부터다', async () => {
    // 2026-12-01은 화요일이다
    const days = calendarDays('2026-12', [
      { notJudgedReason: 'BEFORE_JUDGING' },
      { result: 'SUCCESS' },
      { result: 'FAIL' },
      { result: 'EXEMPT_REST' },
      { result: 'EXEMPT_TICKET' },
      { notJudgedReason: 'AFTER_LEAVING' },
      { notJudgedReason: 'OUTSIDE_SEASON' },
      {},
    ]);
    installFakeApi(statsApi(() => memberStats({ calendar: { month: '2026-12', firstMonth: '2026-12', today: '2026-12-08', days } })));

    renderRoute(PATH);

    const table = await screen.findByRole('table', { name: '2026년 12월' });
    expect(within(table).getAllByRole('columnheader').map((header) => header.textContent)).toEqual([
      '월', '화', '수', '목', '금', '토', '일',
    ]);
    // 첫 7칸이 첫 주다
    const cells = within(table).getAllByRole('cell').slice(0, 7);
    expect(cells.map((cell) => cell.textContent)).toEqual([
      '', '1가입 전', '2성공', '3실패', '4쉬는 날', '5면제권 사용', '6나간 뒤',
    ]);
    expect(dayCell(table, '12월 7일').textContent).toBe('7기수 밖');
    expect(dayCell(table, '12월 8일').textContent).toBe('8판정 전');
    expect(dayCell(table, '12월 8일').getAttribute('aria-current')).toBe('date');
    // 1기 시작 전에 가입한 날은 '기수 밖'이라, 가입한 날이 어떤 이름으로 보이는지는 적지 않는다 (R9, R14)
    expect(screen.getByText('가입한 다음 날부터, 기수 안의 날만 판정해요.')).toBeTruthy();
  });

  it('S26: 이전 달과 다음 달을 넘겨 본다. 스터디를 만든 달보다 앞과 이번 달보다 뒤로는 가지 않는다', async () => {
    const { requests } = installFakeApi(
      statsApi(({ month }) =>
        memberStats({
          calendar: {
            month: month ?? '2027-01',
            firstMonth: '2026-12',
            today: '2027-01-02',
            days: calendarDays(month ?? '2027-01', [{ result: month === null ? 'SUCCESS' : 'FAIL' }]),
          },
        }),
      ),
    );
    renderRoute(PATH);
    const january = await screen.findByRole('table', { name: '2027년 1월' });
    expect(dayCell(january, '1월 1일').textContent).toBe('1성공');
    expect(screen.getByRole<HTMLButtonElement>('button', { name: '다음 달' }).disabled).toBe(true);

    fireEvent.click(screen.getByRole('button', { name: '이전 달' }));

    const december = await screen.findByRole('table', { name: '2026년 12월' });
    expect(dayCell(december, '12월 1일').textContent).toBe('1실패');
    expect(screen.getByRole<HTMLButtonElement>('button', { name: '이전 달' }).disabled).toBe(true);

    fireEvent.click(screen.getByRole('button', { name: '다음 달' }));

    expect(await screen.findByRole('table', { name: '2027년 1월' })).toBeTruthy();
    expect(statsQueries(requests)).toEqual(['', '?month=2026-12']);
  });

  it('S26: 다른 달을 불러오지 못하면 달력 칸에만 알리고 스트릭은 남는다. 다시 불러올 수 있다', async () => {
    let failing = true;
    installFakeApi(
      statsApi(({ month }) =>
        month !== null && failing
          ? problem(500, '서버 오류')
          : memberStats({
              currentStreak: 4,
              calendar: {
                month: month ?? '2027-01',
                firstMonth: '2026-12',
                today: '2027-01-02',
                days: calendarDays(month ?? '2027-01', [{ result: 'SUCCESS' }]),
              },
            }),
      ),
    );
    renderRoute(PATH);
    fireEvent.click(await screen.findByRole('button', { name: '이전 달' }));

    expect((await screen.findByRole('alert')).textContent).toContain('2026년 12월 기록을 불러오지 못했어요.');
    expect(within(screen.getByRole('region', { name: '스트릭' })).getByText('4일')).toBeTruthy();

    failing = false;
    fireEvent.click(screen.getByRole('button', { name: '다시 불러오기' }));

    expect(await screen.findByRole('table', { name: '2026년 12월' })).toBeTruthy();
  });

  it('S26: 고른 달을 다시 받지 못하면 받아 둔 달력을 남기고 옛 내용이라고 알린다', async () => {
    let failing = false;
    installFakeApi(
      statsApi(({ month }) =>
        month !== null && failing
          ? problem(500, '서버 오류')
          : memberStats({
              calendar: {
                month: month ?? '2027-01',
                firstMonth: '2026-12',
                today: '2027-01-02',
                days: calendarDays(month ?? '2027-01', [{ result: 'SUCCESS' }]),
              },
            }),
      ),
    );
    const { queryClient } = renderRoute(PATH);
    fireEvent.click(await screen.findByRole('button', { name: '이전 달' }));
    await screen.findByRole('table', { name: '2026년 12월' });

    failing = true;
    await act(async () => {
      await queryClient.invalidateQueries({ queryKey: ['studies', 1] });
    });

    expect(await screen.findByText(/2026년 12월 기록을 새로 불러오지 못했어요/)).toBeTruthy();
    expect(screen.getByRole('table', { name: '2026년 12월' })).toBeTruthy();
  });

  it.each([
    { name: '이번 달만', closes: (month: string | null) => month === null },
    { name: '고른 달만', closes: (month: string | null) => month !== null },
  ])('S26: 보던 멤버가 나가 다시 받기($name)가 404면 받아 둔 기록을 모두 감춘다', async ({ closes }) => {
    let left = false;
    installFakeApi(
      statsApi(({ month }) =>
        left && closes(month)
          ? problem(404, '이 스터디의 멤버를 찾을 수 없어요.')
          : memberStats({
              userId: 8,
              login: 'octo-friend',
              calendar: {
                month: month ?? '2027-01',
                firstMonth: '2026-12',
                today: '2027-01-02',
                days: calendarDays(month ?? '2027-01', [{ result: 'SUCCESS' }]),
              },
            }),
      ),
    );
    const { queryClient } = renderRoute(`${PATH}?user=8`);
    fireEvent.click(await screen.findByRole('button', { name: '이전 달' }));
    await screen.findByRole('table', { name: '2026년 12월' });

    left = true;
    await act(async () => {
      await queryClient.invalidateQueries({ queryKey: ['studies', 1] });
    });

    await waitFor(() => {
      expect(screen.queryByText('octo-friend')).toBeNull();
    });
    expect(screen.getByRole('alert').textContent).toBe('이 스터디의 멤버를 찾을 수 없어요.');
    expect(screen.queryByRole('table')).toBeNull();
    expect(screen.queryByRole('region', { name: '스트릭' })).toBeNull();
    expect(screen.queryByRole('region', { name: '플랫폼' })).toBeNull();
    expect(screen.getByRole('link', { name: '내 기록' })).toBeTruthy();
  });

  it('S26: 보던 멤버가 나간 것(404)을 안 뒤에는 서버 오류가 와도 감춘 기록을 다시 보이지 않는다. 다시 받으면 보인다', async () => {
    let answer: 'ok' | 'left' | 'down' = 'ok';
    const { requests } = installFakeApi(
      statsApi(() => {
        switch (answer) {
          case 'left':
            return problem(404, '이 스터디의 멤버를 찾을 수 없어요.');
          case 'down':
            return problem(500, '서버 오류');
          case 'ok':
            return memberStats({ userId: 8, login: 'octo-friend' });
        }
      }),
    );
    const { queryClient } = renderRoute(`${PATH}?user=8`);
    await screen.findByText('octo-friend');
    const refetch = async (next: typeof answer) => {
      answer = next;
      const before = statsQueries(requests).length;
      await act(async () => {
        await queryClient.invalidateQueries({ queryKey: ['studies', 1] });
        // 받은 답은 다음 타이머에 그려진다. 그리기 전의 화면을 보고 통과하지 않게 기다린다
        await new Promise((resolve) => setTimeout(resolve, 0));
      });
      expect(statsQueries(requests).length).toBeGreaterThan(before);
    };

    await refetch('left');
    await waitFor(() => {
      expect(screen.queryByText('octo-friend')).toBeNull();
    });
    await refetch('down');

    expect(screen.queryByText('octo-friend')).toBeNull();
    expect(screen.getByRole('alert').textContent).toBe('이 스터디의 멤버를 찾을 수 없어요.');

    await refetch('ok');

    expect(await screen.findByText('octo-friend')).toBeTruthy();
  });

  it('S26: ?user={번호}면 그 멤버의 기록을 보여 주고, 내 기록으로 갈 수 있다. 순위는 없다', async () => {
    const { requests } = installFakeApi(
      statsApi(({ userId }) =>
        userId === '8' ? memberStats({ userId: 8, login: 'octo-friend', currentStreak: 5 }) : memberStats({ currentStreak: 1 }),
      ),
    );

    const { router } = renderRoute(`${PATH}?user=8`);

    expect(await screen.findByText('octo-friend')).toBeTruthy();
    expect(screen.queryByText('나')).toBeNull();
    expect(screen.getByText('5일')).toBeTruthy();
    expect(statsQueries(requests)).toEqual(['?userId=8']);
    expect(document.body.textContent).not.toMatch(/순위|랭킹|\d+위/);

    fireEvent.click(screen.getByRole('link', { name: '내 기록' }));

    expect(await screen.findByText('나')).toBeTruthy();
    expect(router.state.location.search).toBe('');
    expect(screen.queryByText('octo-friend')).toBeNull();
  });

  it('S26: 멤버를 바꾸면 앞 멤버에서 고른 달을 이어 쓰지 않는다', async () => {
    const { requests } = installFakeApi(
      statsApi(({ userId, month }) =>
        memberStats({
          userId: Number(userId ?? me.id),
          calendar: {
            month: month ?? '2027-01',
            firstMonth: '2026-12',
            today: '2027-01-02',
            days: calendarDays(month ?? '2027-01', [{}]),
          },
        }),
      ),
    );
    const { router } = renderRoute(`${PATH}?user=8`);
    fireEvent.click(await screen.findByRole('button', { name: '이전 달' }));
    await screen.findByRole('table', { name: '2026년 12월' });

    await act(async () => {
      await router.navigate(PATH);
    });

    expect(await screen.findByRole('table', { name: '2027년 1월' })).toBeTruthy();
    expect(statsQueries(requests)).toEqual(['?userId=8', '?userId=8&month=2026-12', '']);
  });

  it('S26: 지금 멤버가 아닌 사람이면(404) 서버 문장을 보여 준다. 번호가 아니면 조회하지 않는다', async () => {
    const { requests } = installFakeApi(statsApi(() => problem(404, '이 스터디의 멤버를 찾을 수 없어요.')));

    const { router } = renderRoute(`${PATH}?user=99`);

    expect((await screen.findByRole('alert')).textContent).toBe('이 스터디의 멤버를 찾을 수 없어요.');
    expect(screen.getByRole('link', { name: '내 기록' })).toBeTruthy();
    const before = statsQueries(requests).length;

    await act(async () => {
      await router.navigate(`${PATH}?user=abc`);
    });

    expect((await screen.findByRole('alert')).textContent).toBe('이 스터디의 멤버를 찾을 수 없어요.');
    expect(statsQueries(requests)).toHaveLength(before);
  });

  it('T19: 멤버가 아닌 스터디(404)면 찾지 못했다고 하고, 로그인하지 않았으면 로그인으로 안내한다', async () => {
    installFakeApi({
      'GET /api/me': me,
      'GET /api/studies/1': () => problem(404, '스터디를 찾을 수 없어요.'),
      [STATS]: () => problem(404, '스터디를 찾을 수 없어요.'),
    });
    const { unmount } = renderRoute(PATH);
    expect(await screen.findByText(/탈퇴했거나 없는 스터디예요/)).toBeTruthy();
    unmount();

    installFakeApi({ 'GET /api/me': loggedOut });
    renderRoute(PATH);

    expect(await screen.findByRole('heading', { name: '기록' })).toBeTruthy();
    expect(screen.getByText(/기록은 스터디 멤버만 볼 수 있어요/)).toBeTruthy();
  });

  it('S26: 기록을 불러오지 못하면 알리고, 센 풀이가 없으면 없다고 한다', async () => {
    let failing = true;
    installFakeApi(statsApi(() => (failing ? new Response(null, { status: 502 }) : memberStats({ platforms: [] }))));
    const { queryClient } = renderRoute(PATH);
    expect((await screen.findByRole('alert')).textContent).toContain('기록을 불러오지 못했어요');

    failing = false;
    await act(async () => {
      await queryClient.invalidateQueries({ queryKey: ['studies', 1] });
    });

    await waitFor(() => {
      expect(screen.getByText('아직 이 스터디에서 센 풀이가 없어요.')).toBeTruthy();
    });
  });
});
