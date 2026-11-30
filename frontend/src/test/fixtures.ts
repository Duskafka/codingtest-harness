import type { components } from '../api/schema';

type Schemas = components['schemas'];

export const me: Schemas['MeResponse'] = { id: 7, githubLogin: 'octo-member', avatarUrl: null };

export function studyPage(
  content: Schemas['StudySummaryResponse'][],
  page = 0,
  totalPages = 1,
): Schemas['PagedModelStudySummaryResponse'] {
  return { content, page: { size: 20, number: page, totalElements: content.length, totalPages } };
}

export function study(id: number, name: string, overrides: Partial<Schemas['StudySummaryResponse']> = {}) {
  return { id, name, mode: 'GROUP', myRole: 'MEMBER', ...overrides } satisfies Schemas['StudySummaryResponse'];
}

export function member(overrides: Partial<Schemas['MemberResponse']> = {}): Schemas['MemberResponse'] {
  return {
    userId: me.id,
    login: me.githubLogin,
    avatarUrl: null,
    role: 'MEMBER',
    status: 'REMAINING',
    exemptReason: null,
    exemptionUsed: false,
    solvedCount: 0,
    result: null,
    exemptionsRemaining: 2,
    selfReportRatio: null,
    failCount: null,
    fineTotal: null,
    ...overrides,
  };
}

/** 오늘 현황. 하루는 2026-11-30 04:00(KST)부터 다음 날 04:00까지다. */
export function today(
  studyId: number,
  members: Schemas['MemberResponse'][],
  overrides: Partial<Schemas['StudyDayStatusResponse']> = {},
): Schemas['StudyDayStatusResponse'] {
  return {
    studyId,
    studyDay: '2026-11-30',
    today: true,
    startsAt: '2026-11-29T19:00:00Z',
    endsAt: '2026-11-30T19:00:00Z',
    graceEndsAt: '2026-11-30T20:00:00Z',
    dailyGoal: 2,
    restDay: false,
    inSeason: true,
    penaltyType: 'NONE',
    fineAmount: null,
    summary: { done: 0, remaining: members.length, exempt: 0 },
    members,
    recentSolves: [],
    ...overrides,
  };
}
