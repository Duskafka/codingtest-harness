import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import type { Schemas } from '../api/client';
import { browser } from '../browser';
import { dayMember, me, studyDayStatus, studyDetail } from '../test/fixtures';
import { installFakeApi, json, problem } from '../test/fakeApi';
import { renderRoute } from '../test/render';
import { createQueryClient } from '../queryClient';
import { studyDayQueryKey } from './queries';

type Result = NonNullable<Schemas['MemberResponse']['result']>;

// 스터디를 만든 날은 8일(화), 오늘은 12일(토), 쉬는 날은 일요일
const study = studyDetail(1, '알고리즘 아침반', { firstStudyDay: '2026-12-08' });
const detail = { ...study, rule: { ...study.rule, restDays: ['SUNDAY' as const] } };

function pastDay(studyDay: string, mine: Result, other?: Result) {
  return studyDayStatus({
    today: false,
    studyDay,
    members: [
      ...(other === undefined ? [] : [dayMember(8, 'octo-friend', { result: other })]),
      dayMember(me.id, me.githubLogin, { result: mine }),
    ],
  });
}

const routes = {
  'GET /api/me': me,
  'GET /api/studies/1': detail,
  'GET /api/studies/1/today': studyDayStatus({
    members: [dayMember(8, 'octo-friend', { status: 'DONE', solvedCount: 1 }), dayMember(me.id, me.githubLogin)],
  }),
  'GET /api/studies/1/days/2026-12-08': pastDay('2026-12-08', 'SUCCESS'),
  'GET /api/studies/1/days/2026-12-09': pastDay('2026-12-09', 'FAIL', 'SUCCESS'),
  'GET /api/studies/1/days/2026-12-10': pastDay('2026-12-10', 'EXEMPT_TICKET', 'SUCCESS'),
  'GET /api/studies/1/days/2026-12-11': pastDay('2026-12-11', 'SUCCESS', 'FAIL'),
};

const rows = () => within(screen.getByRole('list', { name: '멤버별 현황' })).getAllByRole('listitem');
const cells = (row: HTMLElement | undefined) =>
  row === undefined ? [] : within(row).queryAllByRole('img').map((cell) => cell.getAttribute('aria-label'));
const requestedDays = (fake: ReturnType<typeof installFakeApi>) =>
  fake.requests
    .map((request) => new URL(request.url).pathname)
    .filter((path) => path.includes('/days/'))
    .map((path) => path.slice(-10))
    .sort();

describe('한 주 출석부 (화면 6)', () => {
  beforeEach(() => {
    vi.spyOn(browser, 'now').mockReturnValue(Date.parse('2026-12-12T03:00:00Z'));
  });

  it('내 줄을 맨 위에 두고, 멤버마다 월요일부터의 결과와 앞으로의 쉬는 날을 보여 준다', async () => {
    installFakeApi(routes);
    renderRoute('/studies/1/today');

    await waitFor(() => {
      expect(cells(rows()[0])).toEqual([
        '12월 8일 성공',
        '12월 9일 실패',
        '12월 10일 면제권 사용',
        '12월 11일 성공',
        '12월 12일 남음, 0/1문제',
        '12월 13일 쉬는 날',
      ]);
    });
    // 8일에 아직 가입하지 않은 멤버의 칸은 비운다
    expect(cells(rows()[1])).toEqual([
      '12월 9일 성공',
      '12월 10일 성공',
      '12월 11일 실패',
      '12월 12일 완료',
      '12월 13일 쉬는 날',
    ]);
  });

  it('스터디를 만든 날부터 어제까지만 부르고, 머리줄의 지난 날은 그날 상세로 간다 (그 밖의 날은 400)', async () => {
    const fake = installFakeApi(routes);
    renderRoute('/studies/1/today');

    const head = within(await screen.findByRole('navigation', { name: '한 주 날짜' }));
    expect(head.getAllByRole('link').map((link) => [link.textContent, link.getAttribute('href')])).toEqual([
      ['화 8', '/studies/1/days/2026-12-08'],
      ['수 9', '/studies/1/days/2026-12-09'],
      ['목 10', '/studies/1/days/2026-12-10'],
      ['금 11', '/studies/1/days/2026-12-11'],
    ]);
    expect(head.getByText('토').parentElement?.getAttribute('aria-current')).toBe('date');
    expect(requestedDays(fake)).toEqual(['2026-12-08', '2026-12-09', '2026-12-10', '2026-12-11']);
  });

  it('지난 날 하나를 받지 못해도 화면은 그대로 두고 그 칸만 모른다고 적는다', async () => {
    installFakeApi({ ...routes, 'GET /api/studies/1/days/2026-12-10': () => problem(500, '오류') });
    renderRoute('/studies/1/today');

    await waitFor(() => {
      expect(cells(rows()[0])).toContain('12월 10일 불러오지 못함');
    });
    expect(cells(rows()[0])).toContain('12월 9일 실패');
    expect(screen.getByText('? 불러오지 못한 날')).toBeTruthy();
    expect(screen.queryByRole('alert')).toBeNull();
  });

  it('오늘 현황에서 지난 날로 가면 오늘까지의 칸이 남고, 주소로 바로 열면 그날까지만 채운다', async () => {
    const fake = installFakeApi({ ...routes, 'GET /api/studies/1/today': () => json(routes['GET /api/studies/1/today']) });
    const first = renderRoute('/studies/1/today');
    fireEvent.click(await screen.findByRole('link', { name: '수 9' }));
    await screen.findByText('그날 상세 · 12월 9일');
    await waitFor(() => {
      expect(cells(rows()[0])).toHaveLength(6);
    });
    expect(screen.getByRole('link', { name: '토 12' }).getAttribute('href')).toBe('/studies/1/today');
    first.unmount();
    fake.requests.length = 0;

    renderRoute('/studies/1/days/2026-12-09');
    await waitFor(() => {
      expect(cells(rows()[0])).toEqual(['12월 8일 성공', '12월 9일 실패']);
    });
    expect(requestedDays(fake)).toEqual(['2026-12-08', '2026-12-09']);
  });

  it('받아 둔 오늘이 보고 있는 날보다 앞이면 옛 값이라 쓰지 않고 그날의 결과를 보여 준다', async () => {
    installFakeApi(routes);
    const queryClient = createQueryClient({ retry: false });
    queryClient.setQueryData(
      studyDayQueryKey(1, 'today'),
      studyDayStatus({ studyDay: '2026-12-10', members: [dayMember(me.id, me.githubLogin)] }),
    );
    renderRoute('/studies/1/days/2026-12-11', queryClient);

    await waitFor(() => {
      expect(cells(rows()[0])).toContain('12월 10일 면제권 사용');
    });
    expect(screen.getByRole('link', { name: '목 10' }).getAttribute('href')).toBe('/studies/1/days/2026-12-10');
  });

  it('지난 날을 연 채 날이 바뀌면 받아 둔 오늘은 지난 날이 되어 그날 상세로 다시 받는다', async () => {
    const queryClient = createQueryClient({ retry: false });
    queryClient.setQueryData(studyDayQueryKey(1, 'today'), routes['GET /api/studies/1/today']);
    vi.spyOn(browser, 'now').mockReturnValue(Date.parse('2026-12-12T15:00:00Z'));
    installFakeApi({ ...routes, 'GET /api/studies/1/days/2026-12-12': pastDay('2026-12-12', 'FAIL') });
    renderRoute('/studies/1/days/2026-12-09', queryClient);

    await waitFor(() => {
      expect(cells(rows()[0])).toContain('12월 12일 실패');
    });
    expect(screen.getByRole('link', { name: '토 12' }).getAttribute('href')).toBe('/studies/1/days/2026-12-12');
  });

  it('그날 상세로 받지 못한 날이라도 오늘 현황을 받았으면 오늘의 상태를 보여 준다', async () => {
    const queryClient = createQueryClient({ retry: false });
    await queryClient
      .query({ queryKey: studyDayQueryKey(1, '2026-12-12'), queryFn: () => Promise.reject(new Error('오류')) })
      .catch(() => undefined);
    installFakeApi(routes);
    renderRoute('/studies/1/today', queryClient);

    await waitFor(() => {
      expect(cells(rows()[0])).toContain('12월 12일 남음, 0/1문제');
    });
  });
});
