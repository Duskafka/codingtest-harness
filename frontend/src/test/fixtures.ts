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

const defaultRule = {
  dailyGoal: 1,
  dayBoundary: '00:00',
  graceMinutes: 30,
  restDays: [],
  penaltyType: 'NONE',
  fineAmount: 1000,
  exemptionsPerSeason: 4,
  selfReportMode: 'IMMEDIATE',
  seasonLengthDays: 28,
} satisfies Schemas['RulePreview'];

/** 스터디 상세 (만들기 응답). 규칙은 R1 기본값, 1기는 2026-12-07~2027-01-03. */
export function studyDetail(id: number, name: string, overrides: Partial<Schemas['StudyDetailResponse']> = {}) {
  return {
    id,
    name,
    mode: 'GROUP',
    timezone: 'Asia/Seoul',
    status: 'ACTIVE',
    myRole: 'OWNER',
    ownerUserId: me.id,
    memberCount: 1,
    capacity: 30,
    rule: { ...defaultRule, id: 501, effectiveFrom: '2026-12-07', reminderOffsetMinutes: 120 },
    upcomingRules: [],
    season: { seq: 1, startDay: '2026-12-07', endDay: '2027-01-03', status: 'SCHEDULED' },
    ...overrides,
  } satisfies Schemas['StudyDetailResponse'];
}

/** 초대 미리보기. 규칙은 R1 기본값. */
export function invitationPreview(overrides: Partial<Schemas['InvitationPreviewResponse']> = {}) {
  return {
    study: { name: '알고리즘 아침반', timezone: 'Asia/Seoul' },
    rule: defaultRule,
    upcomingRules: [],
    season: { seq: 1, startDay: '2026-12-07', endDay: '2027-01-03' },
    expiresAt: '2026-12-13T03:00:00Z',
    ...overrides,
  } satisfies Schemas['InvitationPreviewResponse'];
}

export { defaultRule };
