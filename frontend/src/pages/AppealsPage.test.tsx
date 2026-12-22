import { onlineManager } from '@tanstack/react-query';
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import type { Schemas } from '../api/client';
import { browser } from '../browser';
import { appeal, appealPage, appealPerson, dayMember, me, objection, recentSolve, selfReportPage, studyDayStatus, studyDetail } from '../test/fixtures';
import { installFakeApi, json, loggedOut, problem } from '../test/fakeApi';
import { renderRoute } from '../test/render';

const PATH = '/studies/1/appeals';
const LIST = 'GET /api/studies/1/appeals';
const FILE = 'POST /api/studies/1/appeals';
const DAY = 'GET /api/studies/1/days/2026-12-11';
const PERIOD = 'GET /api/studies/1/appeals/filing-period';

const ownerStudy = studyDetail(1, '알고리즘 아침반', { memberCount: 3 });
const memberStudy = studyDetail(1, '알고리즘 아침반', { myRole: 'MEMBER', ownerUserId: 8, memberCount: 3 });

/** 2026-12-11을 12월 12일 00:35(한국 시간)에 판정했다. 신청 기한은 12월 15일 00:35다. */
const JUDGED_AT = '2026-12-11T15:35:00Z';

type Extra = Record<string, (() => Response | Promise<Response>) | Record<string, unknown>>;

function appealsApi(appeals: Schemas['AppealResponse'][], detail: Schemas['StudyDetailResponse'] = ownerStudy, extra: Extra = {}) {
  return { 'GET /api/me': me, 'GET /api/studies/1': detail, [LIST]: appealPage(appeals), ...extra };
}

/** 내가 실패했고 octo-friend가 수동 인증으로 성공한 날. */
const judgedDay = studyDayStatus({
  studyDay: '2026-12-11',
  today: false,
  members: [
    dayMember(me.id, me.githubLogin, { result: 'FAIL', judgedAt: JUDGED_AT }),
    dayMember(8, 'octo-friend', { status: 'DONE', result: 'SUCCESS', solvedCount: 1, judgedAt: JUDGED_AT }),
  ],
  recentSolves: [recentSolve({ source: 'SELF_REPORT', selfReport: { id: 5, evidenceUrl: 'https://example.com/submit/1' } })],
});

async function rows() {
  return within(await screen.findByRole('list', { name: '이의 목록' })).getAllByRole('listitem');
}

async function firstRow(): Promise<HTMLElement> {
  const [row] = await rows();
  if (row === undefined) {
    throw new Error('이의 줄이 없어요');
  }
  return row;
}

async function form() {
  return within(await screen.findByRole('region', { name: '이의 신청' }));
}

function sent(requests: Request[], method: string) {
  return requests.filter((request) => request.method === method);
}

function countOf(requests: Request[], path: string) {
  return requests.filter((request) => request.method === 'GET' && new URL(request.url).pathname === path).length;
}

beforeEach(() => {
  vi.spyOn(browser, 'now').mockReturnValue(Date.parse('2026-12-12T03:00:00Z'));
});

describe('이의함 (화면 12, /studies/{id}/appeals, 사람이 정함 2026-12-22)', () => {
  it('S22: 이의마다 종류·날짜·신청자·사유·증거 링크·결정 기한 시각을 보여 준다', async () => {
    installFakeApi(
      appealsApi([
        appeal(2, { evidenceUrl: 'https://example.com/commit/1' }),
        objection(1, { selfReport: { id: 5, platform: 'BOJ', problemNo: '1000', evidenceUrl: 'https://example.com/submit/1' } }),
      ]),
    );

    renderRoute(PATH);

    const [correction, objected] = await rows();
    if (correction === undefined || objected === undefined) {
      throw new Error('이의 두 줄이 있어야 해요');
    }
    expect(correction.textContent).toContain('octo-friend · 12월 11일 판정 정정');
    expect(correction.textContent).toContain('결정 대기');
    expect(correction.textContent).toContain('마감 전에 올렸어요');
    expect(correction.textContent).toContain('12월 19일 오전 10:00까지 결정하지 않으면 자동으로 기각돼요');
    const evidence = within(correction).getByRole('link', { name: '증거 링크' });
    expect(evidence.getAttribute('href')).toBe('https://example.com/commit/1');
    expect(evidence.getAttribute('rel')).toBe('noopener noreferrer');
    expect(objected.textContent).toContain('octo-target · 12월 11일 백준 1000 수동 인증 반대');
    expect(objected.textContent).toContain('octo-friend 신청');
    expect(within(objected).getByRole('link', { name: '수동 인증의 증거' }).getAttribute('href')).toBe(
      'https://example.com/submit/1',
    );
  });

  it("S22: 방장 본인 건에는 모든 멤버에게 '방장 본인 건' 표시와 결정이 보인다 (R11, OD-12)", async () => {
    installFakeApi(
      appealsApi(
        [
          appeal(3, {
            status: 'ACCEPTED',
            ownerRelated: true,
            decidedBy: appealPerson(8, 'octo-friend'),
            decidedAt: '2026-12-12T02:00:00Z',
            resultBefore: 'FAIL',
            resultAfter: 'SUCCESS',
          }),
        ],
        memberStudy,
      ),
    );

    renderRoute(PATH);

    const row = await firstRow();
    expect(row.textContent).toContain('방장 본인 건');
    expect(row.textContent).toContain('인정');
    expect(row.textContent).toContain('octo-friend 결정');
    expect(row.textContent).toContain('판정을 실패에서 성공으로 고쳤어요.');
    expect(within(row).queryByRole('button', { name: '인정' })).toBeNull();
  });

  it.each([
    ['대신 센 풀이로 그대로', { resultBefore: 'SUCCESS', resultAfter: 'SUCCESS', replaced: true }, '같은 문제를 GitHub으로도 풀어서 그 풀이로 대신 셌어요. 판정은 성공 그대로예요.'],
    ['수동 인증 없이도 그대로', { resultBefore: 'SUCCESS', resultAfter: 'SUCCESS' }, '수동 인증을 뺐어요. 판정은 성공 그대로예요.'],
    ['면제권 쓴 날', { resultBefore: 'SUCCESS', resultAfter: 'EXEMPT_TICKET' }, '수동 인증을 빼고 판정을 성공에서 면제권 사용으로 고쳤어요.'],
    ['판정 전', {}, '수동 인증을 뺐어요. 이미 난 판정은 바꾸지 않았어요.'],
  ] as const)('S22: 인정한 반대가 무엇을 바꿨는지 말한다: %s', async (_, result, text) => {
    installFakeApi(
      appealsApi([
        objection(1, { status: 'ACCEPTED', decidedBy: appealPerson(7, 'octo-member'), decidedAt: '2026-12-12T02:00:00Z', ...result }),
      ]),
    );

    renderRoute(PATH);

    const row = await firstRow();
    expect(row.textContent).toContain(text);
  });

  it('S22: 결정 없이 끝난 이의와, 계정을 삭제해 사유가 지워진 이의를 알아볼 수 있다', async () => {
    installFakeApi(
      appealsApi([
        appeal(4, {
          status: 'EXPIRED',
          reason: null,
          applicant: appealPerson(8, '탈퇴한 사용자', { deleted: true }),
          target: appealPerson(8, '탈퇴한 사용자', { deleted: true }),
          decidedAt: '2026-12-12T02:00:00Z',
        }),
      ]),
    );

    renderRoute(PATH);

    const row = await firstRow();
    expect(row.textContent).toContain('탈퇴한 사용자 #8');
    expect(row.textContent).toContain('결정 없이 끝남');
    expect(row.textContent).toContain('판정은 그대로예요.');
    expect(row.textContent).toContain('신청자가 계정을 삭제해 사유를 지웠어요.');
  });

  it('S22: 방장이 인정하면 무엇이 바뀌는지 확인한 뒤 결정을 보내고 스터디의 조회를 다시 불러온다', async () => {
    let decided = false;
    const accepted = appeal(2, { status: 'ACCEPTED', resultBefore: 'FAIL', resultAfter: 'SUCCESS', decidedAt: '2026-12-12T03:00:00Z' });
    const fake = installFakeApi(
      appealsApi([], ownerStudy, {
        [LIST]: () => json(appealPage([decided ? accepted : appeal(2)])),
        'POST /api/studies/1/appeals/2/decision': () => {
          decided = true;
          return json(accepted);
        },
      }),
    );
    renderRoute(PATH);

    const row = await firstRow();
    fireEvent.click(within(row).getByRole('button', { name: '인정' }));
    expect(row.textContent).toContain('실패를 성공으로 고치고, 매긴 벌금이 있으면 되돌려요. 결정은 되돌릴 수 없어요.');
    expect(sent(fake.requests, 'POST')).toHaveLength(0);
    fireEvent.click(within(row).getByRole('button', { name: '인정하기' }));

    expect((await screen.findByRole('status')).textContent).toContain('이의를 인정했어요.');
    expect(await sent(fake.requests, 'POST')[0]?.json()).toEqual({ decision: 'ACCEPTED' });
    await waitFor(async () => {
      expect((await firstRow()).textContent).toContain('판정을 실패에서 성공으로 고쳤어요.');
    });
    expect(countOf(fake.requests, '/api/studies/1')).toBe(2);
  });

  it('S22: 기각을 그만두면 아무것도 보내지 않고, 기각하면 REJECTED를 보낸다', async () => {
    const fake = installFakeApi(
      appealsApi([objection(1)], ownerStudy, {
        'POST /api/studies/1/appeals/1/decision': () => json(objection(1, { status: 'REJECTED' })),
      }),
    );
    renderRoute(PATH);

    const row = within(await firstRow());
    fireEvent.click(row.getByRole('button', { name: '기각' }));
    fireEvent.click(row.getByRole('button', { name: '그만두기' }));
    expect(row.queryByRole('button', { name: '기각하기' })).toBeNull();
    fireEvent.click(row.getByRole('button', { name: '기각' }));
    fireEvent.click(row.getByRole('button', { name: '기각하기' }));

    expect((await screen.findByRole('status')).textContent).toContain('이의를 기각했어요.');
    expect(await sent(fake.requests, 'POST')[0]?.json()).toEqual({ decision: 'REJECTED' });
  });

  it('S22: 결정한 이의의 결정 칸이 다시 받기가 끝나기 전에 사라져도 안내가 뜬다 (Chromium에서 발견)', async () => {
    let decided = false;
    const rejected = objection(1, { status: 'REJECTED', decidedAt: '2026-12-12T03:00:00Z' });
    installFakeApi(
      appealsApi([], ownerStudy, {
        [LIST]: () => json(appealPage([decided ? rejected : objection(1)])),
        'GET /api/studies/1': async () => {
          if (decided) {
            await new Promise((resolve) => setTimeout(resolve, 200));
          }
          return json(ownerStudy);
        },
        'POST /api/studies/1/appeals/1/decision': () => {
          decided = true;
          return json(rejected);
        },
      }),
    );
    renderRoute(PATH);

    const row = within(await firstRow());
    fireEvent.click(row.getByRole('button', { name: '기각' }));
    fireEvent.click(row.getByRole('button', { name: '기각하기' }));

    expect((await screen.findByRole('status')).textContent).toContain('이의를 기각했어요.');
  });

  it('S22: 그사이 끝난 이의의 결정이 거절되면 까닭을 보여 주고 목록을 다시 불러온다 (T22의 진 쪽)', async () => {
    const fake = installFakeApi(
      appealsApi([appeal(2)], ownerStudy, {
        'POST /api/studies/1/appeals/2/decision': () => problem(409, '이미 끝난 이의예요.', 'APPEAL_CLOSED'),
      }),
    );
    renderRoute(PATH);

    const row = within(await firstRow());
    fireEvent.click(row.getByRole('button', { name: '인정' }));
    fireEvent.click(row.getByRole('button', { name: '인정하기' }));

    expect((await screen.findByRole('alert')).textContent).toContain('이미 끝난 이의예요.');
    await waitFor(() => {
      expect(countOf(fake.requests, '/api/studies/1/appeals')).toBe(2);
    });
  });

  it('S22: 결정 기한이 지난 이의에는 결정 버튼이 없다', async () => {
    vi.spyOn(browser, 'now').mockReturnValue(Date.parse('2026-12-19T01:00:00Z'));
    installFakeApi(appealsApi([appeal(2)]));

    renderRoute(PATH);

    const row = await firstRow();
    expect(row.textContent).toContain('결정 기한이 지나서 곧 자동으로 기각돼요.');
    expect(within(row).queryByRole('button', { name: '인정' })).toBeNull();
  });

  it('S22: 판정 정정의 근거로 그날과 다음 날에 받은 풀이를 보여 주고 누락 복구와 확인 대기를 표시한다 (만들 것 9)', async () => {
    installFakeApi(
      appealsApi([appeal(2)], ownerStudy, {
        'GET /api/studies/1/appeals/2': {
          appeal: appeal(2),
          selfReportMemo: null,
          receivedSolves: [
            { source: 'RECOVERY', identified: true, platform: 'BOJ', problemNo: '1000', title: 'A+B', receivedAt: '2026-12-11T14:59:00Z' },
            { source: 'GITHUB', identified: false, platform: null, problemNo: null, title: null, receivedAt: '2026-12-11T15:20:00Z' },
          ],
        },
      }),
    );
    renderRoute(PATH);

    const row = within(await firstRow());
    fireEvent.click(row.getByRole('button', { name: '받은 풀이 보기' }));

    const solves = within(await row.findByRole('list', { name: '받은 풀이' })).getAllByRole('listitem');
    expect(solves[0]?.textContent).toContain('백준 1000 A+B');
    expect(solves[0]?.textContent).toContain('누락 복구');
    expect(solves[0]?.textContent).toContain('12월 11일 오후 11:59');
    expect(solves[1]?.textContent).toContain('문제를 알아보지 못한 커밋');
    expect(solves[1]?.textContent).toContain('GitHub');
  });

  it('S22: 반대에서는 수동 인증의 메모를 볼 수 있다', async () => {
    installFakeApi(
      appealsApi([objection(1)], ownerStudy, {
        'GET /api/studies/1/appeals/1': { appeal: objection(1), selfReportMemo: '학교 PC에서 풀었어요', receivedSolves: [] },
      }),
    );
    renderRoute(PATH);

    const row = within(await firstRow());
    fireEvent.click(row.getByRole('button', { name: '수동 인증 메모 보기' }));

    expect(await row.findByText('학교 PC에서 풀었어요')).toBeTruthy();
    expect(row.queryByRole('list', { name: '받은 풀이' })).toBeNull();
  });

  it('S22: 더 보기로 다음 페이지를 이어 받고 같은 이의는 한 번만 보인다', async () => {
    installFakeApi({
      ...appealsApi([]),
      [LIST]: (request: Request) =>
        json(new URL(request.url).searchParams.get('page') === '0' ? appealPage([appeal(9), appeal(8)], 0, 2) : appealPage([appeal(8), appeal(7)], 1, 2)),
    });
    renderRoute(PATH);
    expect(await rows()).toHaveLength(2);

    fireEvent.click(screen.getByRole('button', { name: '더 보기' }));

    await waitFor(async () => {
      expect(await rows()).toHaveLength(3);
    });
    expect(screen.queryByRole('button', { name: '더 보기' })).toBeNull();
  });

  it('S22: 이의가 없으면 없다고 하고, 멤버가 아니면 스터디를 찾을 수 없다고 한다', async () => {
    installFakeApi(appealsApi([]));
    const first = renderRoute(PATH);
    expect(await screen.findByText('아직 이의가 없어요.')).toBeTruthy();
    first.unmount();

    installFakeApi({ 'GET /api/me': me, 'GET /api/studies/1': () => problem(404, '스터디를 찾을 수 없어요.') });
    renderRoute(PATH);
    expect(await screen.findByText(/스터디를 찾지 못했어요/)).toBeTruthy();
  });

  it('S22: 혼자 쓰기 스터디는 이의가 없다고 알리고 신청 칸을 두지 않는다 (R15)', async () => {
    const fake = installFakeApi(appealsApi([], studyDetail(1, '혼자 풀기', { mode: 'SOLO' })));

    renderRoute(PATH);

    expect(await screen.findByText('혼자 쓰는 스터디에는 이의가 없어요.')).toBeTruthy();
    expect(screen.queryByRole('region', { name: '이의 신청' })).toBeNull();
    expect(countOf(fake.requests, '/api/studies/1/appeals')).toBe(0);
  });

  it('S22: 로그인하지 않으면 로그인을 안내한다', async () => {
    installFakeApi({ 'GET /api/me': loggedOut });

    renderRoute(PATH);

    expect(await screen.findByText(/이의는 스터디 멤버만/)).toBeTruthy();
  });
});

describe('이의 신청 (S22 만들 것 2·10)', () => {
  it('S22: 그날 상세에서 온 판정 정정은 날짜가 채워지고 신청 기한 시각을 보여 주며, 신청하면 본인 판정의 정정을 보낸다', async () => {
    const fake = installFakeApi(
      appealsApi([], memberStudy, { [DAY]: judgedDay, [FILE]: () => json(appeal(2), 201) }),
    );
    renderRoute(`${PATH}?day=2026-12-11`);

    const filing = await form();
    expect(filing.getByLabelText<HTMLInputElement>('정정할 날').value).toBe('2026-12-11');
    expect(await filing.findByText('12월 11일은 실패로 판정됐어요. 12월 15일 오전 12:35까지 신청할 수 있어요.')).toBeTruthy();
    fireEvent.change(filing.getByLabelText('사유'), { target: { value: ' 마감 전에 올렸어요 ' } });
    fireEvent.change(filing.getByLabelText('증거 링크 (선택)'), { target: { value: 'https://example.com/commit/1' } });
    fireEvent.click(filing.getByRole('button', { name: '이의 신청하기' }));

    expect((await screen.findByRole('status')).textContent).toContain('이의를 신청했어요. 방장이 7일 안에 결정해요.');
    expect(await sent(fake.requests, 'POST')[0]?.json()).toEqual({
      type: 'JUDGMENT',
      studyDay: '2026-12-11',
      reason: '마감 전에 올렸어요',
      evidenceUrl: 'https://example.com/commit/1',
    });
    await waitFor(() => {
      expect(countOf(fake.requests, '/api/studies/1/appeals')).toBe(2);
    });
  });

  it('S22: 수동 인증 줄에서 온 반대는 누구의 무엇인지 보여 주고 그 수동 인증 ID만 보낸다', async () => {
    const fake = installFakeApi(
      appealsApi([], ownerStudy, { [DAY]: judgedDay, [FILE]: () => json(objection(3), 201) }),
    );
    renderRoute(`${PATH}?day=2026-12-11&report=5`);

    const filing = await form();
    expect(await filing.findByText('octo-friend · 12월 11일 백준 1000 A+B')).toBeTruthy();
    // 대상을 골라 왔으면 신청 칸이 목록보다 먼저다
    expect(screen.getAllByRole('heading', { level: 2 }).map((heading) => heading.textContent)).toEqual(['이의 신청', '이의 목록']);
    expect(filing.getByText('12월 15일 오전 12:35까지 반대할 수 있어요.')).toBeTruthy();
    expect(filing.getByRole('link', { name: '수동 인증의 증거' }).getAttribute('href')).toBe('https://example.com/submit/1');
    fireEvent.change(filing.getByLabelText('사유'), { target: { value: '제출 기록이 안 보여요' } });
    fireEvent.click(filing.getByRole('button', { name: '반대하기' }));

    await screen.findByRole('status');
    expect(await sent(fake.requests, 'POST')[0]?.json()).toEqual({
      type: 'SELF_REPORT_OBJECTION',
      selfReportId: 5,
      reason: '제출 기록이 안 보여요',
    });
  });

  it('S22: 반대할 수동 인증을 그날에서 찾지 못하면 신청 칸 대신 돌아갈 길을 준다', async () => {
    installFakeApi(appealsApi([], ownerStudy, { [DAY]: judgedDay }));

    renderRoute(`${PATH}?day=2026-12-11&report=99`);

    const filing = await form();
    expect(await filing.findByText(/반대할 수동 인증을 찾지 못했어요/)).toBeTruthy();
    expect(filing.getByRole('link', { name: '그날 상세로' }).getAttribute('href')).toBe('/studies/1/days/2026-12-11');
    expect(filing.queryByRole('button', { name: '반대하기' })).toBeNull();
  });

  it('S22: 실패로 판정된 날이 아니거나 신청 기한이 지났으면 미리 알린다', async () => {
    const success = studyDayStatus({ ...judgedDay, members: [dayMember(me.id, me.githubLogin, { result: 'SUCCESS', judgedAt: JUDGED_AT })] });
    installFakeApi(appealsApi([], memberStudy, { [DAY]: success }));
    const first = renderRoute(`${PATH}?day=2026-12-11`);
    expect(await screen.findByText('12월 11일은 실패로 판정된 날이 아니라서 신청할 수 없어요.')).toBeTruthy();
    first.unmount();

    vi.spyOn(browser, 'now').mockReturnValue(Date.parse('2026-12-14T15:35:00Z'));
    installFakeApi(appealsApi([], memberStudy, { [DAY]: judgedDay, [PERIOD]: { fileBy: '2026-12-14T15:35:00Z' } }));
    renderRoute(`${PATH}?day=2026-12-11`);
    expect(await screen.findByText('12월 11일의 신청 기한이 12월 15일 오전 12:35에 끝났어요.')).toBeTruthy();
  });

  it('S22: 반대가 인정돼 실패로 바뀐 날이면 신청 칸도 서버가 준 기한을 알린다 (사람이 정함 2026-12-22)', async () => {
    vi.spyOn(browser, 'now').mockReturnValue(Date.parse('2026-12-20T03:00:00Z'));
    installFakeApi(
      appealsApi([], memberStudy, {
        [DAY]: judgedDay,
        [PERIOD]: { fileBy: '2026-12-21T15:35:00Z' },
      }),
    );

    renderRoute(`${PATH}?day=2026-12-11`);

    expect(await screen.findByText('12월 11일은 실패로 판정됐어요. 12월 22일 오전 12:35까지 신청할 수 있어요.')).toBeTruthy();
  });

  it('S22: 신청 기한을 받지 못했고 처음 판정하고 3일이 지났으면, 끝났다고 하지 않고 확인하지 못했다고 알린다', async () => {
    vi.spyOn(browser, 'now').mockReturnValue(Date.parse('2026-12-20T03:00:00Z'));
    installFakeApi(appealsApi([], memberStudy, { [DAY]: judgedDay, [PERIOD]: () => problem(500, '잠시 뒤 다시 시도해 주세요.') }));

    renderRoute(`${PATH}?day=2026-12-11`);

    expect(await screen.findByText('12월 11일의 신청 기한을 확인하지 못했어요. 기한이 지났으면 신청할 때 알려 드려요.')).toBeTruthy();
    expect(screen.queryByText(/끝났어요/)).toBeNull();
  });

  it('S22: 내 수동 인증에 대한 반대로 실패가 됐으면 그 줄에 신청 기한과 길이 있다. 이미 신청했거나 기한이 지났거나 남의 것이면 없다', async () => {
    const accepted = (overrides: Partial<Schemas['AppealResponse']> = {}) =>
      objection(4, {
        status: 'ACCEPTED',
        target: appealPerson(me.id, me.githubLogin),
        decidedBy: appealPerson(8, 'octo-friend'),
        decidedAt: '2026-12-18T15:35:00Z',
        resultBefore: 'SUCCESS',
        resultAfter: 'FAIL',
        ...overrides,
      });
    const mine = appeal(5, { applicant: appealPerson(me.id, me.githubLogin), target: appealPerson(me.id, me.githubLogin) });
    const link = { name: '이의를 신청' };
    const now = vi.spyOn(browser, 'now').mockReturnValue(Date.parse('2026-12-20T03:00:00Z'));

    installFakeApi(appealsApi([accepted()], memberStudy));
    const told = renderRoute(PATH);
    const row = await firstRow();
    expect(row.textContent).toContain('판정이 틀렸다면 12월 22일 오전 12:35까지 이의를 신청할 수 있어요.');
    expect(within(row).getByRole('link', link).getAttribute('href')).toBe('/studies/1/appeals?day=2026-12-11');
    told.unmount();

    // 정정이 먼저 인정된 뒤 반대가 인정되면 다시 실패다. 정정의 ID가 더 커도 신청할 수 있다
    const before = { status: 'ACCEPTED', decidedBy: appealPerson(8, 'octo-friend'), resultBefore: 'FAIL', resultAfter: 'SUCCESS' } as const;
    installFakeApi(appealsApi([{ ...mine, ...before, decidedAt: '2026-12-17T01:00:00Z' }, accepted()], memberStudy));
    const again = renderRoute(PATH);
    expect(await screen.findByRole('link', link)).toBeTruthy();
    again.unmount();

    for (const appeals of [
      [mine, accepted()],
      [{ ...mine, ...before, decidedAt: '2026-12-19T01:00:00Z' }, accepted()],
      [accepted({ target: appealPerson(9, 'octo-target') })],
      [accepted({ resultBefore: 'FAIL' })],
      [accepted({ resultAfter: 'EXEMPT_TICKET' })],
    ]) {
      installFakeApi(appealsApi(appeals, memberStudy));
      const page = renderRoute(PATH);
      await firstRow();
      expect(screen.queryByRole('link', link)).toBeNull();
      page.unmount();
    }

    now.mockReturnValue(Date.parse('2026-12-21T15:35:00Z'));
    installFakeApi(appealsApi([accepted()], memberStudy));
    renderRoute(PATH);
    await firstRow();
    expect(screen.queryByRole('link', link)).toBeNull();
  });

  it('S22: 날짜나 사유가 없거나 링크가 http(s)가 아니면 보내지 않고 알린다', async () => {
    const fake = installFakeApi(appealsApi([], memberStudy, { [DAY]: judgedDay }));
    renderRoute(PATH);
    const filing = await form();
    const submit = filing.getByRole('button', { name: '이의 신청하기' });

    fireEvent.click(submit);
    expect(filing.getByRole('alert').textContent).toBe('정정할 날을 골라 주세요.');
    fireEvent.change(filing.getByLabelText('정정할 날'), { target: { value: '2026-12-11' } });
    fireEvent.click(submit);
    expect(filing.getByRole('alert').textContent).toBe('사유를 적어 주세요.');
    fireEvent.change(filing.getByLabelText('사유'), { target: { value: '올렸어요' } });
    fireEvent.change(filing.getByLabelText('증거 링크 (선택)'), { target: { value: 'javascript:alert(1)' } });
    fireEvent.click(submit);

    expect(filing.getByRole('alert').textContent).toBe('증거 링크는 http:// 또는 https://로 시작해야 해요.');
    expect(sent(fake.requests, 'POST')).toHaveLength(0);
  });

  it('S22: 서버가 거절하면 까닭을 보여 주고 적은 내용을 남긴다', async () => {
    installFakeApi(
      appealsApi([], memberStudy, {
        [DAY]: judgedDay,
        [FILE]: () => problem(409, '같은 대상에 결정을 기다리는 이의가 이미 있어요.', 'APPEAL_ALREADY_OPEN'),
      }),
    );
    renderRoute(`${PATH}?day=2026-12-11`);
    const filing = await form();
    fireEvent.change(filing.getByLabelText('사유'), { target: { value: '올렸어요' } });
    fireEvent.click(filing.getByRole('button', { name: '이의 신청하기' }));

    expect((await filing.findByRole('alert')).textContent).toBe('같은 대상에 결정을 기다리는 이의가 이미 있어요.');
    expect(filing.getByLabelText<HTMLTextAreaElement>('사유').value).toBe('올렸어요');
  });

  it('S22: 누가 이의를 보는지 신청하기 전에 알린다 (사람이 정함 2026-12-22 "당사자와 방장만")', async () => {
    installFakeApi(appealsApi([], memberStudy, { [DAY]: judgedDay }));
    const first = renderRoute(PATH);
    expect(await (await form()).findByText('방장과 나만 봐요. 내가 그날과 다음 날 GitHub으로 올린 풀이도 함께 보여요.')).toBeTruthy();
    first.unmount();

    installFakeApi(appealsApi([], ownerStudy, { [DAY]: judgedDay }));
    renderRoute(PATH);
    expect(await (await form()).findByText('방장 본인 건이라 스터디 멤버 모두가 봐요. 내가 그날과 다음 날 GitHub으로 올린 풀이도 함께 보여요.')).toBeTruthy();
  });

  it('S22: 최근 풀이 50개에 들지 않아 찾지 못한 수동 인증을 철회했다고만 하지 않는다', async () => {
    // 센 풀이는 51개인데 목록에는 최근 것만 온다
    const crowded = studyDayStatus({ ...judgedDay, members: [dayMember(me.id, me.githubLogin, { result: 'SUCCESS', judgedAt: JUDGED_AT, solvedCount: 51 })] });
    installFakeApi(appealsApi([], ownerStudy, { [DAY]: crowded }));

    renderRoute(`${PATH}?day=2026-12-11&report=99`);

    expect(await (await form()).findByText(/그날 풀이가 많아 최근 것만 불러와서/)).toBeTruthy();
  });

  it('R7: 최근 풀이에서 빠진 수동 인증도 그날의 수동 인증에서 찾아 반대할 수 있다', async () => {
    const crowded = studyDayStatus({
      ...judgedDay,
      members: [
        dayMember(me.id, me.githubLogin, { result: 'SUCCESS', judgedAt: JUDGED_AT, solvedCount: 1 }),
        dayMember(8, 'octo-friend', { result: 'SUCCESS', judgedAt: JUDGED_AT, solvedCount: 50 }),
      ],
    });
    const older = recentSolve({ problemNo: '1005', title: null, source: 'SELF_REPORT', selfReport: { id: 99, evidenceUrl: null } });
    const other = recentSolve({ problemNo: '1006', title: null, source: 'SELF_REPORT', selfReport: { id: 98, evidenceUrl: null } });
    const fake = installFakeApi({
      ...appealsApi([], ownerStudy, { [DAY]: crowded, [FILE]: () => json(objection(3), 201) }),
      // 두 번째 페이지에 있어도 찾는다
      [`${DAY}/self-reports`]: (request: Request) =>
        json(new URL(request.url).searchParams.get('page') === '1' ? selfReportPage([older], 1, 2) : selfReportPage([other], 0, 2)),
    });
    renderRoute(`${PATH}?day=2026-12-11&report=99`);

    const filing = await form();
    expect(await filing.findByText('octo-friend · 12월 11일 백준 1005')).toBeTruthy();
    expect(filing.getByText('12월 15일 오전 12:35까지 반대할 수 있어요.')).toBeTruthy();
    fireEvent.change(filing.getByLabelText('사유'), { target: { value: '제출 기록이 안 보여요' } });
    fireEvent.click(filing.getByRole('button', { name: '반대하기' }));
    await screen.findByRole('status');
    expect(await sent(fake.requests, 'POST')[0]?.json()).toMatchObject({ type: 'SELF_REPORT_OBJECTION', selfReportId: 99 });
  });

  it('S22: 그날의 수동 인증을 받지 못하면 없다고 단정하지 않고 다시 열어 보라고 한다', async () => {
    const crowded = studyDayStatus({ ...judgedDay, members: [dayMember(me.id, me.githubLogin, { result: 'SUCCESS', judgedAt: JUDGED_AT, solvedCount: 51 })] });
    installFakeApi({
      ...appealsApi([], ownerStudy, { [DAY]: crowded }),
      [`${DAY}/self-reports`]: () => problem(500, '잠시 뒤 다시 시도해 주세요.'),
    });

    renderRoute(`${PATH}?day=2026-12-11&report=99`);

    expect(await (await form()).findByText(/그사이 철회했을 수 있어요\. 잠시 뒤 다시 열어 주세요/)).toBeTruthy();
  });

  it('S22: 네트워크가 끊겨 아직 찾아보지 못한 동안에는 찾지 못했다고 하지 않는다', async () => {
    const crowded = studyDayStatus({ ...judgedDay, members: [dayMember(me.id, me.githubLogin, { result: 'SUCCESS', judgedAt: JUDGED_AT, solvedCount: 51 })] });
    const older = recentSolve({ problemNo: '1005', title: null, source: 'SELF_REPORT', selfReport: { id: 99, evidenceUrl: null } });
    installFakeApi({
      ...appealsApi([], ownerStudy, {
        [DAY]: () => {
          // 그날 현황을 받은 바로 뒤에 끊긴다
          onlineManager.setOnline(false);
          return json(crowded);
        },
      }),
      [`${DAY}/self-reports`]: selfReportPage([older]),
    });
    try {
      renderRoute(`${PATH}?day=2026-12-11&report=99`);
      const filing = await form();
      expect(await filing.findByText('불러오는 중…')).toBeTruthy();
      await waitFor(() => {
        expect(onlineManager.isOnline()).toBe(false);
      });
      await act(() => new Promise((resolve) => setTimeout(resolve, 50)));
      expect(filing.queryByText(/찾지 못했어요/)).toBeNull();
    } finally {
      act(() => {
        onlineManager.setOnline(true);
      });
    }
    expect(await screen.findByText('octo-friend · 12월 11일 백준 1005')).toBeTruthy();
  });

  it('S22: 그날의 수동 인증을 모두 봐도 없으면 최근 것만 불러왔다고 하지 않는다', async () => {
    const crowded = studyDayStatus({ ...judgedDay, members: [dayMember(me.id, me.githubLogin, { result: 'SUCCESS', judgedAt: JUDGED_AT, solvedCount: 51 })] });
    installFakeApi({ ...appealsApi([], ownerStudy, { [DAY]: crowded }), [`${DAY}/self-reports`]: selfReportPage([]) });

    renderRoute(`${PATH}?day=2026-12-11&report=99`);

    const filing = await form();
    expect(await filing.findByText(/그사이 철회했거나 반대가 인정돼 세지 않을 수 있어요/)).toBeTruthy();
    expect(filing.queryByText(/최근 것만 불러와서/)).toBeNull();
  });
});
