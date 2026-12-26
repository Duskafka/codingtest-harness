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
    currentStreak: 0,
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
  showFineAmount: false,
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

/** 그날의 수동 인증 한 페이지 (GET …/days/{date}/self-reports). 한 줄의 모양은 최근 풀이와 같다. */
export function selfReportPage(
  content: Schemas['RecentSolveResponse'][],
  page = 0,
  totalPages = 1,
): Schemas['PagedModelRecentSolveResponse'] {
  return { content, page: { size: 50, number: page, totalElements: content.length, totalPages } };
}

/** 공유 카드 (GET …/share-card?type=today, 5.9 '카드 예시'). */
export function shareCard(overrides: Partial<Schemas['ShareCardResponse']> = {}) {
  return {
    type: 'today',
    studyId: 1,
    studyDay: '2026-12-12',
    periodStart: null,
    periodEnd: null,
    title: '[알고리즘 아침반] 12/12 인증 현황',
    summary: '완료 1명 · 남음 1명 (octo-member) · 마감 24:00',
    notice: null,
    url: 'https://example.com/studies/1/today',
    text: '[알고리즘 아침반] 12/12 인증 현황\n완료 1명 · 남음 1명 (octo-member) · 마감 24:00\n현황 보기: https://example.com/studies/1/today',
    counts: { done: 1, remaining: 1, exempt: 0 },
    kakaoCallbackToken: null,
    ...overrides,
  } satisfies Schemas['ShareCardResponse'];
}

/** 돈을 말하는 카드의 안내 (서버 Cards.MONEY_NOTICE). */
export const MONEY_NOTICE = '서비스는 돈을 받거나 보내지 않아요';

/** 주간 정산 공유 카드 (S21, type=weekly). 기본은 금액 표시를 끈 것이다. */
export function weeklyShareCard(overrides: Partial<Schemas['ShareCardResponse']> = {}) {
  const title = '[알고리즘 아침반] 12/7~12/13 주간 정산';
  const summary = '낼 돈 있음 2명 (octo-member, octo-friend)';
  const url = 'https://example.com/studies/1/settlement';
  return shareCard({
    type: 'weekly',
    studyDay: null,
    periodStart: '2026-12-07',
    periodEnd: '2026-12-13',
    title,
    summary,
    notice: MONEY_NOTICE,
    url,
    text: `${title}\n${summary}\n${MONEY_NOTICE}\n정산 보기: ${url}`,
    counts: null,
    ...overrides,
  });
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

/** 정산 스냅샷의 한 사람. 기본은 지금 멤버, 낼 돈 0원, 변동 없음이다. */
export function settlementMember(userId: number, login: string, overrides: Partial<Schemas['SettlementMember']> = {}) {
  return {
    userId,
    login,
    active: true,
    deleted: false,
    amountOwed: 0,
    amountRefundable: null,
    change: settlementChange(),
    ...overrides,
  } satisfies Schemas['SettlementMember'];
}

/** 앞 주간 정산 뒤의 변동. 기본은 모두 0이고 보증금 쪽은 없다. */
export function settlementChange(overrides: Partial<Schemas['SettlementChange']> = {}) {
  return {
    owed: 0,
    refundable: null,
    charged: 0,
    reversed: 0,
    paid: 0,
    deposited: 0,
    refunded: 0,
    ...overrides,
  } satisfies Schemas['SettlementChange'];
}

/** 주간 정산 하나. 기본은 12월 7일~13일의 첫 정산이다. */
export function weeklySettlement(overrides: Partial<Schemas['SettlementResponse']> = {}) {
  return {
    periodStart: '2026-12-07',
    periodEnd: '2026-12-13',
    createdAt: '2026-12-14T00:00:00Z',
    previousPeriodStart: null,
    seasonSeq: null,
    members: [],
    ...overrides,
  } satisfies Schemas['SettlementResponse'];
}

/** 스터디 1의 정산 한 페이지 (GET /api/studies/{id}/settlements). */
export function settlementPage(
  settlements: Schemas['SettlementResponse'][] = [],
  { period = 'WEEK', page = 0, totalPages = 1 }: { period?: 'WEEK' | 'SEASON'; page?: number; totalPages?: number } = {},
) {
  return {
    studyId: 1,
    period,
    settlements: {
      content: settlements,
      page: { size: 20, number: page, totalElements: settlements.length, totalPages },
    },
  } satisfies Schemas['SettlementListResponse'];
}

/** 이의에 나오는 사람 (GET …/appeals). */
export function appealPerson(userId: number, login: string, overrides: Partial<Schemas['AppealPerson']> = {}) {
  return { userId, login, avatarUrl: null, deleted: false, ...overrides } satisfies Schemas['AppealPerson'];
}

/** 이의 하나. 기본은 octo-friend가 낸 2026-12-11의 판정 정정이고 결정을 기다린다. 방장은 나다. */
export function appeal(id: number, overrides: Partial<Schemas['AppealResponse']> = {}) {
  return {
    id,
    type: 'JUDGMENT',
    status: 'OPEN',
    studyDay: '2026-12-11',
    applicant: appealPerson(8, 'octo-friend'),
    target: appealPerson(8, 'octo-friend'),
    selfReport: null,
    reason: '마감 전에 올렸어요',
    evidenceUrl: null,
    ownerRelated: false,
    createdAt: '2026-12-12T01:00:00Z',
    decideBy: '2026-12-19T01:00:00Z',
    decidedBy: null,
    decidedAt: null,
    resultBefore: null,
    resultAfter: null,
    replaced: false,
    ...overrides,
  } satisfies Schemas['AppealResponse'];
}

/** 수동 인증 반대. 기본은 octo-friend가 octo-target의 백준 1000번 수동 인증에 반대한 것이다. */
export function objection(id: number, overrides: Partial<Schemas['AppealResponse']> = {}) {
  return appeal(id, {
    type: 'SELF_REPORT_OBJECTION',
    target: appealPerson(9, 'octo-target'),
    selfReport: { id: 5, platform: 'BOJ', problemNo: '1000', evidenceUrl: null },
    reason: '제출 기록이 안 보여요',
    ...overrides,
  });
}

export function appealPage(content: Schemas['AppealResponse'][], page = 0, totalPages = 1): Schemas['PagedModelAppealResponse'] {
  return { content, page: { size: 20, number: page, totalElements: content.length, totalPages } };
}

/** 그 달 1일부터 하루씩. 준 만큼만 만든다. 아무것도 주지 않은 날은 판정 전이다. */
export function calendarDays(month: string, days: Partial<Omit<Schemas['CalendarDayResponse'], 'studyDay'>>[]) {
  return days.map(
    (day, index) =>
      ({
        studyDay: `${month}-${String(index + 1).padStart(2, '0')}`,
        result: null,
        notJudgedReason: null,
        ...day,
      }) satisfies Schemas['CalendarDayResponse'],
  );
}

/** 한 멤버의 기록 (S26). 기본은 내 것이고, 오늘은 2026-12-02다. */
export function memberStats(overrides: Partial<Schemas['MemberStatsResponse']> = {}) {
  return {
    studyId: 1,
    userId: me.id,
    login: me.githubLogin,
    avatarUrl: null,
    currentStreak: 0,
    longestStreak: 0,
    platforms: [],
    calendar: { month: '2026-12', firstMonth: '2026-12', today: '2026-12-02', days: calendarDays('2026-12', [{}, {}]) },
    ...overrides,
  } satisfies Schemas['MemberStatsResponse'];
}

/** 나에게 열려 있는 이어가기 질문 (S27, 스터디 상세의 `continuation`). 기본은 2027-01-03에 끝나는 1기이고 아직 답하지 않았다. */
export function continuation(overrides: Partial<Schemas['ContinuationResponse']> = {}) {
  return {
    seasonSeq: 1,
    lastDay: '2027-01-03',
    closesAt: '2027-01-03T15:00:00Z',
    answer: null,
    ...overrides,
  } satisfies Schemas['ContinuationResponse'];
}

/** 정산이 확정된 1기의 요약 (S27, GET …/seasons/summary). 기본은 앞뒤 기수가 없고 정산이 없는 기수다. */
export function seasonSummary(overrides: Partial<Schemas['SeasonSummaryResponse']> = {}) {
  return {
    studyId: 1,
    seq: 1,
    startDay: '2026-12-07',
    endDay: '2027-01-03',
    startedMembers: 3,
    completedMembers: 2,
    completionPercent: 67,
    totalSolves: 98,
    longestStreak: 21,
    myLongestStreak: 18,
    settlement: null,
    previousSeq: null,
    nextSeq: null,
    ...overrides,
  } satisfies Schemas['SeasonSummaryResponse'];
}

/** 기수 정산의 한 사람 (S27 요약). 기본은 지금 멤버, 낼 돈 0원이다. */
export function seasonSettlementMember(userId: number, login: string, overrides: Partial<Schemas['SeasonSettlementMember']> = {}) {
  return {
    userId,
    login,
    active: true,
    deleted: false,
    amountOwed: 0,
    amountRefundable: null,
    ...overrides,
  } satisfies Schemas['SeasonSettlementMember'];
}

/** 이어가기에서 그만해 막 나갔고 마지막 날의 유예가 남은 스터디 (S27, GET /api/me/grace-studies). */
export function graceStudy(
  id: number,
  name: string,
  overrides: Partial<Schemas['GraceStudyResponse']> = {},
): Schemas['GraceStudyResponse'] {
  return { id, name, timezone: 'Asia/Seoul', studyDay: '2026-12-11', graceEndsAt: '2026-12-11T15:30:00Z', ...overrides };
}

export function gracePage(
  content: Schemas['GraceStudyResponse'][],
  page = 0,
  totalPages = content.length === 0 ? 0 : 1,
): Schemas['PagedModelGraceStudyResponse'] {
  return { content, page: { size: 50, number: page, totalElements: content.length, totalPages } };
}
