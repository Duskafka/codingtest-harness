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
    timezone: 'Asia/Seoul',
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

/** 스터디 상세 (만들기 응답). 규칙은 R1 기본값, 1기는 2026-12-07~2027-01-03. 만든 날은 2026-12-01이다. */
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
    firstStudyDay: '2026-12-01',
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

/** 서버의 조직 레포 안내 (GithubConnectionResponses.ORGANIZATION_NOTICE). */
export const ORGANIZATION_NOTICE =
  '조직(Organization) 레포는 조직 관리자의 승인이 있어야 연결할 수 있어요. 개인 계정의 레포를 골라 주세요.';

export const activeInstallation = { accountLogin: me.githubLogin, status: 'ACTIVE' } satisfies Schemas['InstallationResponse'];

export function repository(repoId: number, fullName: string, overrides: Partial<Schemas['RepositoryResponse']> = {}) {
  return { repoId, fullName, defaultBranch: 'main', private: false, linked: false, ...overrides } satisfies Schemas['RepositoryResponse'];
}

/** 내 설치와 레포 목록 한 페이지 (GET /api/me/github/repositories). 기본은 설치 전이다. */
export function repositoriesResponse({
  installation = null,
  linkedRepository = null,
  repositories = [],
  page = 0,
  totalPages = 1,
  totalElements = repositories.length,
}: {
  installation?: Schemas['InstallationResponse'] | null;
  linkedRepository?: Schemas['LinkedRepositoryResponse'] | null;
  repositories?: Schemas['RepositoryResponse'][];
  page?: number;
  totalPages?: number;
  totalElements?: number;
} = {}): Schemas['RepositoriesResponse'] {
  return {
    installation,
    linkedRepository,
    notice: ORGANIZATION_NOTICE,
    repositories: { content: repositories, page: { size: 30, number: page, totalElements, totalPages } },
  };
}

/** 내 풀이 한 건 (GET /api/me/solves). 기본은 push 웹훅으로 받아 인증된 백준 1000번이다. */
export function mySolve(id: number, overrides: Partial<Schemas['MySolveResponse']> = {}) {
  return {
    id,
    platform: 'BOJ',
    problemNo: '1000',
    title: 'A+B',
    rawPath: null,
    receivedAt: '2026-12-06T03:10:00Z',
    source: 'GITHUB',
    status: 'CONFIRMED',
    selfReport: null,
    ...overrides,
  } satisfies Schemas['MySolveResponse'];
}

export function solvePage(
  content: Schemas['MySolveResponse'][],
  page = 0,
  totalPages = 1,
): Schemas['PagedModelMySolveResponse'] {
  return { content, page: { size: 20, number: page, totalElements: content.length, totalPages } };
}

/** 하루 현황의 멤버 한 명 (GET …/today, …/days/{date}). 기본은 지금 멤버, 남음(0문제), 기수 안, 면제권 4개 남음, 벌금 없음. */
export function dayMember(userId: number, login: string, overrides: Partial<Schemas['MemberResponse']> = {}) {
  return {
    userId,
    login,
    avatarUrl: null,
    role: 'MEMBER',
    status: 'REMAINING',
    exemptReason: null,
    exemptionUsed: false,
    solvedCount: 0,
    result: null,
    exemptionsRemaining: 4,
    selfReportRatio: null,
    failCount: null,
    fineTotal: null,
    active: true,
    ...overrides,
  } satisfies Schemas['MemberResponse'];
}

/**
 * 하루 현황 (GET …/today, …/days/{date}). 기본은 스터디 1의 오늘 2026-12-12: 하루 기준 시각 0시(한국 시간), 유예 30분,
 * 하루 1문제, 기수 안, 벌금 없음. 멤버는 나 하나(남음).
 */
export function studyDayStatus(overrides: Partial<Schemas['StudyDayStatusResponse']> = {}) {
  return {
    studyId: 1,
    studyDay: '2026-12-12',
    today: true,
    startsAt: '2026-12-11T15:00:00Z',
    endsAt: '2026-12-12T15:00:00Z',
    graceEndsAt: '2026-12-12T15:30:00Z',
    dailyGoal: 1,
    restDay: false,
    inSeason: true,
    penaltyType: 'NONE',
    fineAmount: null,
    summary: { done: 0, remaining: 1, exempt: 0 },
    members: [dayMember(me.id, me.githubLogin)],
    recentSolves: [],
    ...overrides,
  } satisfies Schemas['StudyDayStatusResponse'];
}

/** 오늘 현황의 최근 풀이 한 건. 기본은 다른 멤버가 GitHub로 받은 백준 1000번이다. */
export function recentSolve(overrides: Partial<Schemas['RecentSolveResponse']> = {}) {
  return {
    userId: 8,
    login: 'octo-friend',
    platform: 'BOJ',
    problemNo: '1000',
    title: 'A+B',
    receivedAt: '2026-12-12T03:10:00Z',
    source: 'GITHUB',
    ...overrides,
  } satisfies Schemas['RecentSolveResponse'];
}

/** 공유 카드 (GET …/share-card?type=today, 5.9 '카드 예시'). */
export function shareCard(overrides: Partial<Schemas['ShareCardResponse']> = {}) {
  return {
    type: 'today',
    studyId: 1,
    studyDay: '2026-12-12',
    title: '[알고리즘 아침반] 12/12 인증 현황',
    summary: '완료 1명 · 남음 1명 (octo-member) · 마감 24:00',
    url: 'https://example.com/studies/1/today',
    text: '[알고리즘 아침반] 12/12 인증 현황\n완료 1명 · 남음 1명 (octo-member) · 마감 24:00\n현황 보기: https://example.com/studies/1/today',
    counts: { done: 1, remaining: 1, exempt: 0 },
    ...overrides,
  } satisfies Schemas['ShareCardResponse'];
}

/** 면제권 사용·취소 응답 (api.md 4.4 '면제권'). */
export function exemptionResponse(overrides: Partial<Schemas['ExemptionResponse']> = {}) {
  return { studyDay: '2026-12-12', exemptionUsed: true, exemptionsPerSeason: 4, exemptionsRemaining: 3, ...overrides } satisfies Schemas['ExemptionResponse'];
}

/** 수동 인증 제출 응답 (api.md 4.4 '수동 인증'). */
export function selfReport(id: number, overrides: Partial<Schemas['SelfReportResponse']> = {}) {
  return {
    id,
    studyId: 1,
    studyDay: '2026-12-12',
    platform: 'BOJ',
    problemNo: '1000',
    evidenceUrl: null,
    memo: null,
    status: 'ACCEPTED',
    createdAt: '2026-12-12T05:00:00Z',
    ...overrides,
  } satisfies Schemas['SelfReportResponse'];
}

/** 원장의 기수 (GET /api/studies/{id}/ledger). 기본은 시작한 1기, 벌금 방식이다. */
export function ledgerSeason(id: number, seq: number, overrides: Partial<Schemas['LedgerSeason']> = {}) {
  return {
    id,
    seq,
    startDay: '2026-12-07',
    endDay: '2027-01-03',
    status: 'ACTIVE',
    penaltyType: 'FINE',
    started: true,
    ...overrides,
  } satisfies Schemas['LedgerSeason'];
}

/** 한 기수의 원장 합. 기본은 모두 0이다. */
export function ledgerSeasonBalance(seasonId: number, overrides: Partial<Schemas['LedgerSeasonBalance']> = {}) {
  return {
    seasonId,
    charged: 0,
    reversed: 0,
    paid: 0,
    deposited: 0,
    refunded: 0,
    balance: 0,
    ...overrides,
  } satisfies Schemas['LedgerSeasonBalance'];
}

/** 원장의 멤버 잔액. 기본은 지금 멤버, 벌금 방식, 낼 돈 0원, 원장 줄 없음. */
export function ledgerBalance(userId: number, login: string, overrides: Partial<Schemas['LedgerBalance']> = {}) {
  return {
    userId,
    login,
    avatarUrl: null,
    active: true,
    deleted: false,
    amountOwed: 0,
    amountRefundable: null,
    seasons: [],
    ...overrides,
  } satisfies Schemas['LedgerBalance'];
}

/** 원장 한 줄. 기본은 1기(id 11)의 12월 8일 벌금 1,000원이다. */
export function ledgerEntry(id: number, userId: number, login: string, overrides: Partial<Schemas['LedgerEntryResponse']> = {}) {
  return {
    id,
    userId,
    login,
    seasonId: 11,
    seasonSeq: 1,
    entryType: 'CHARGE',
    amount: 1000,
    studyDay: '2026-12-08',
    memo: null,
    recordedBy: null,
    createdAt: '2026-12-08T15:40:00Z',
    ...overrides,
  } satisfies Schemas['LedgerEntryResponse'];
}

/** 스터디 1의 원장 한 페이지. 기본은 벌금 방식 1기(id 11) 하나다. */
export function ledger({
  seasons = [ledgerSeason(11, 1)],
  balances = [],
  entries = [],
  formerMembers = [],
  page = 0,
  totalPages = 1,
}: {
  seasons?: Schemas['LedgerSeason'][];
  balances?: Schemas['LedgerBalance'][];
  entries?: Schemas['LedgerEntryResponse'][];
  formerMembers?: Schemas['LedgerFormerMember'][];
  page?: number;
  totalPages?: number;
} = {}): Schemas['LedgerResponse'] {
  return {
    studyId: 1,
    currentSeasonId: seasons.at(-1)?.id ?? 0,
    seasons,
    balances,
    formerMembers,
    entries: { content: entries, page: { size: 20, number: page, totalElements: entries.length, totalPages } },
  };
}
