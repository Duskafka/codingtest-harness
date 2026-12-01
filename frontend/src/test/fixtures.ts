import type { components } from '../api/schema';

type Schemas = components['schemas'];

export const me: Schemas['MeResponse'] = { id: 7, githubLogin: 'octo-member', avatarUrl: null };

export function studyPage(
  content: Schemas['MyStudyResponse'][],
  page = 0,
  totalPages = 1,
): Schemas['PagedModelMyStudyResponse'] {
  return { content, page: { size: 20, number: page, totalElements: content.length, totalPages } };
}

/** 목록 한 줄의 오늘 내 상태. 하루는 2026-11-30 04:00(KST)부터 다음 날 04:00까지다. */
export function myToday(overrides: Partial<Schemas['MyTodayResponse']> = {}): Schemas['MyTodayResponse'] {
  return {
    studyDay: '2026-11-30',
    status: 'REMAINING',
    exemptReason: null,
    result: null,
    solvedCount: 0,
    dailyGoal: 2,
    endsAt: '2026-11-30T19:00:00Z',
    ...overrides,
  };
}

export function study(id: number, name: string, overrides: Partial<Schemas['MyStudyResponse']> = {}) {
  return {
    id,
    name,
    mode: 'GROUP',
    myRole: 'MEMBER',
    today: myToday(),
    ...overrides,
  } satisfies Schemas['MyStudyResponse'];
}
