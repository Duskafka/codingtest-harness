import { focusManager } from '@tanstack/react-query';
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { Schemas } from '../api/client';
import { browser } from '../browser';
import type { KakaoSdk } from '../share/kakao';
import {
  continuation,
  dayMember,
  exemptionResponse,
  me,
  recentSolve,
  selfReportPage,
  shareCard,
  studyDayStatus,
  studyDetail,
} from '../test/fixtures';
import { installFakeApi, json, loggedOut, problem } from '../test/fakeApi';
import { renderRoute } from '../test/render';

type Member = Schemas['MemberResponse'];

const TODAY = '/studies/1/today';
const memberStudy = studyDetail(1, '알고리즘 아침반', { myRole: 'MEMBER', ownerUserId: 8 });
const ownerStudy = studyDetail(1, '알고리즘 아침반');

/** 스터디 1의 상세와 오늘 현황을 주는 가짜 API. 기본은 방장이 아닌 멤버로 본다. */
function dayApi(
  today: Schemas['StudyDayStatusResponse'] = studyDayStatus(),
  detail: Schemas['StudyDetailResponse'] = memberStudy,
) {
  return { 'GET /api/me': me, 'GET /api/studies/1': detail, 'GET /api/studies/1/today': today };
}

function memberRow(login: string): HTMLElement {
  const list = screen.getByRole('list', { name: '멤버별 현황' });
  const row = within(list)
    .getAllByRole('listitem')
    .find((item) => within(item).queryByText(login) !== null);
  if (row === undefined) {
    throw new Error(`멤버 줄이 없어요: ${login}`);
  }
  return row;
}

function stubClipboard(writeText: (text: string) => Promise<void>) {
  const fake = vi.fn(writeText);
  Object.defineProperty(navigator, 'clipboard', { value: { writeText: fake }, configurable: true });
  return fake;
}

afterEach(() => {
  Object.defineProperty(navigator, 'clipboard', { value: undefined, configurable: true });
});

describe('오늘 현황 (화면 6)', () => {
  it('S16: 오늘 현황에 스터디 이름, 날짜, 마감(스터디 날짜의 0시부터 센 시각)과 유예, 상태별 요약을 보여 준다 (2.6 화면 6, 5.9 마감 표기)', async () => {
    installFakeApi(dayApi(studyDayStatus({ summary: { done: 3, remaining: 2, exempt: 1 } })));

    renderRoute(TODAY);

    expect(await screen.findByRole('heading', { name: '알고리즘 아침반', level: 1 })).toBeTruthy();
    expect(screen.getByText('오늘 현황 · 12월 12일')).toBeTruthy();
    expect(screen.getByText(/마감 24:00 · 유예 24:30까지/)).toBeTruthy();
    expect(screen.getByText(/시각은 한국 시간 기준이에요/)).toBeTruthy();
    expect(screen.getByText('완료 3명 · 남음 2명 · 면제 1명')).toBeTruthy();
  });

  it('S16: 하루 기준 시각이 새벽이면 마감을 24시를 넘겨 센다 (5.9, 사람이 정함 2026-11-28)', async () => {
    installFakeApi(
      dayApi(
        studyDayStatus({
          startsAt: '2026-12-11T19:00:00Z',
          endsAt: '2026-12-12T19:00:00Z',
          graceEndsAt: '2026-12-12T20:00:00Z',
        }),
      ),
    );

    renderRoute(TODAY);

    expect(await screen.findByText(/마감 28:00 · 유예 29:00까지/)).toBeTruthy();
  });

  it('S16: 멤버마다 완료·남음·쉬는 날·면제권 사용·판정하지 않는 날과 센 수를 보여 준다 (2.6 화면 6)', async () => {
    installFakeApi(
      dayApi(
        studyDayStatus({
          dailyGoal: 2,
          members: [
            dayMember(me.id, me.githubLogin, { solvedCount: 1 }),
            dayMember(8, 'octo-owner', { role: 'OWNER', status: 'DONE', solvedCount: 2 }),
            dayMember(9, 'octo-rest', { status: 'EXEMPT', exemptReason: 'REST_DAY' }),
            dayMember(10, 'octo-ticket', { status: 'EXEMPT', exemptReason: 'TICKET', exemptionUsed: true }),
            dayMember(11, 'octo-new', { status: 'NOT_JUDGED', exemptionsRemaining: 4 }),
          ],
        }),
      ),
    );

    renderRoute(TODAY);

    await screen.findByRole('list', { name: '멤버별 현황' });
    const mine = memberRow(me.githubLogin);
    expect(within(mine).getByText('남음')).toBeTruthy();
    expect(within(mine).getByText('1/2문제')).toBeTruthy();
    expect(within(mine).getByText('나')).toBeTruthy();
    const owner = memberRow('octo-owner');
    expect(within(owner).getByText('완료')).toBeTruthy();
    expect(within(owner).getByText('2/2문제')).toBeTruthy();
    expect(within(owner).getByText('방장')).toBeTruthy();
    expect(within(memberRow('octo-rest')).getByText('쉬는 날')).toBeTruthy();
    expect(within(memberRow('octo-ticket')).getByText('면제권 사용')).toBeTruthy();
    expect(within(memberRow('octo-new')).getByText('판정하지 않는 날')).toBeTruthy();
    expect(within(memberRow('octo-rest')).queryByText(/문제$/)).toBeNull();
  });

  it('S16: 판정 결과가 있으면 지금 상태보다 결과를 먼저 보여 준다 (S10 응답 설명)', async () => {
    installFakeApi({
      ...dayApi(),
      'GET /api/studies/1/days/2026-12-11': studyDayStatus({
        today: false,
        studyDay: '2026-12-11',
        members: [
          dayMember(me.id, me.githubLogin, { status: 'REMAINING', result: 'FAIL' }),
          dayMember(8, 'octo-owner', { status: 'DONE', solvedCount: 1, result: 'SUCCESS' }),
        ],
      }),
    });

    renderRoute('/studies/1/days/2026-12-11');

    await screen.findByRole('list', { name: '멤버별 현황' });
    expect(within(memberRow(me.githubLogin)).getByText('실패')).toBeTruthy();
    expect(within(memberRow(me.githubLogin)).queryByText('남음')).toBeNull();
    expect(within(memberRow('octo-owner')).getByText('성공')).toBeTruthy();
  });

  it('S16: 쉬는 날과 기수 밖의 날은 그렇다고 안내한다 (R9)', async () => {
    installFakeApi(dayApi(studyDayStatus({ restDay: true })));
    const first = renderRoute(TODAY);
    expect(await screen.findByText('쉬는 날이에요. 이날은 아무도 실패로 판정하지 않아요.')).toBeTruthy();
    first.unmount();

    installFakeApi(dayApi(studyDayStatus({ inSeason: false })));
    renderRoute(TODAY);
    expect(await screen.findByText('기수 밖의 날이라 아무도 판정하지 않아요.')).toBeTruthy();
  });

  it('S16: 벌금 방식이 있으면 멤버마다 실패 횟수와 금액을 보여 준다 (api.md 4.4 정산 표시)', async () => {
    installFakeApi(
      dayApi(
        studyDayStatus({
          penaltyType: 'FINE',
          fineAmount: 1000,
          members: [dayMember(me.id, me.githubLogin, { failCount: 2, fineTotal: 2000 })],
        }),
      ),
    );
    const first = renderRoute(TODAY);
    await screen.findByRole('list', { name: '멤버별 현황' });
    expect(within(memberRow(me.githubLogin)).getByText('실패 2번 · 2,000원')).toBeTruthy();
    first.unmount();

    installFakeApi(
      dayApi(
        studyDayStatus({
          penaltyType: 'DEPOSIT_REFUND',
          fineAmount: 1000,
          members: [dayMember(me.id, me.githubLogin, { failCount: 2, fineTotal: 2000 })],
        }),
      ),
    );
    renderRoute(TODAY);
    await screen.findByRole('list', { name: '멤버별 현황' });
    expect(within(memberRow(me.githubLogin)).getByText('실패 2번 · 보증금에서 2,000원')).toBeTruthy();
  });

  it('S16: 벌금 방식이 없으면 실패 횟수와 금액을 보여 주지 않는다', async () => {
    installFakeApi(dayApi());

    renderRoute(TODAY);

    await screen.findByRole('list', { name: '멤버별 현황' });
    expect(within(memberRow(me.githubLogin)).queryByText(/실패 \d+번/)).toBeNull();
  });

  it('S16: 수동 인증 비율은 서버가 값을 준 때(방장이 볼 때)만 보여 준다 (api.md 4.4)', async () => {
    installFakeApi(
      dayApi(
        studyDayStatus({
          members: [
            dayMember(me.id, me.githubLogin, { role: 'OWNER', selfReportRatio: 0.4 }),
            dayMember(8, 'octo-friend', { selfReportRatio: null }),
          ],
        }),
        ownerStudy,
      ),
    );

    renderRoute(TODAY);

    await screen.findByRole('list', { name: '멤버별 현황' });
    expect(within(memberRow(me.githubLogin)).getByText('수동 인증 40%')).toBeTruthy();
    expect(within(memberRow('octo-friend')).queryByText(/수동 인증/)).toBeNull();
  });

  it('S16: 그날 센 최근 풀이를 보여 주고, 수동 인증은 따로 표시한다 (2.6 화면 6)', async () => {
    installFakeApi(
      dayApi(
        studyDayStatus({
          recentSolves: [
            recentSolve(),
            recentSolve({ userId: me.id, login: me.githubLogin, platform: 'PROGRAMMERS', problemNo: '42576', title: null, source: 'SELF_REPORT' }),
          ],
        }),
      ),
    );

    renderRoute(TODAY);

    const list = await screen.findByRole('list', { name: '최근 풀이' });
    const [first, second, ...rest] = within(list).getAllByRole('listitem');
    if (first === undefined || second === undefined) {
      throw new Error('최근 풀이가 두 개가 아니에요');
    }
    expect(rest).toHaveLength(0);
    expect(within(first).getByText('백준 1000 A+B')).toBeTruthy();
    expect(within(first).getByText('octo-friend')).toBeTruthy();
    expect(within(second).getByText('프로그래머스 42576')).toBeTruthy();
    expect(within(second).getByText('수동 인증')).toBeTruthy();
    expect(within(first).queryByText('수동 인증')).toBeNull();
  });

  it('S16: 센 풀이가 없으면 없다고 안내한다', async () => {
    installFakeApi(dayApi());

    renderRoute(TODAY);

    expect(await screen.findByText('아직 센 풀이가 없어요.')).toBeTruthy();
  });

  it('S16: 그날 상세(/studies/{id}/days/{날짜})는 같은 모양으로 그날을 보여 주고, 오늘 현황과 앞뒤 날로 가는 링크가 있다 (2.6 화면 경로)', async () => {
    const fake = installFakeApi({
      ...dayApi(),
      'GET /api/studies/1/days/2026-12-11': studyDayStatus({ today: false, studyDay: '2026-12-11' }),
    });

    renderRoute('/studies/1/days/2026-12-11');

    expect(await screen.findByText('그날 상세 · 12월 11일')).toBeTruthy();
    expect(screen.getByRole('link', { name: '오늘 현황으로' }).getAttribute('href')).toBe('/studies/1/today');
    expect(screen.getByRole('link', { name: /12월 10일/ }).getAttribute('href')).toBe('/studies/1/days/2026-12-10');
    expect(screen.getByRole('link', { name: /12월 12일/ }).getAttribute('href')).toBe('/studies/1/days/2026-12-12');
    expect(fake.requests.some((request) => new URL(request.url).pathname === '/api/studies/1/today')).toBe(false);
  });

  it('S16: 오늘 현황에는 전날로 가는 링크만 있고 다음 날 링크는 없다 (아직 오지 않은 날은 400)', async () => {
    installFakeApi(dayApi());

    renderRoute(TODAY);

    await screen.findByRole('list', { name: '멤버별 현황' });
    expect(screen.getByRole('link', { name: /12월 11일/ }).getAttribute('href')).toBe('/studies/1/days/2026-12-11');
    expect(screen.queryByRole('link', { name: /12월 13일/ })).toBeNull();
    expect(screen.queryByRole('link', { name: '오늘 현황으로' })).toBeNull();
  });

  it('S16: 스터디를 만든 날(firstStudyDay)에는 전날 링크를 두지 않는다 (api.md 4.4 스터디 상세 firstStudyDay)', async () => {
    installFakeApi(dayApi(studyDayStatus(), studyDetail(1, '알고리즘 아침반', { myRole: 'MEMBER', ownerUserId: 8, firstStudyDay: '2026-12-12' })));

    renderRoute(TODAY);

    await screen.findByRole('list', { name: '멤버별 현황' });
    expect(screen.queryByRole('link', { name: /12월 11일/ })).toBeNull();
  });

  it('S16: 만든 날의 그날 상세에는 전날 링크 없이 오늘 현황과 다음 날 링크만 있고, 그다음 날에는 전날 링크가 있다', async () => {
    const created = studyDetail(1, '알고리즘 아침반', { myRole: 'MEMBER', ownerUserId: 8, firstStudyDay: '2026-12-10' });
    installFakeApi({
      ...dayApi(studyDayStatus(), created),
      'GET /api/studies/1/days/2026-12-10': studyDayStatus({ today: false, studyDay: '2026-12-10' }),
      'GET /api/studies/1/days/2026-12-11': studyDayStatus({ today: false, studyDay: '2026-12-11' }),
    });

    renderRoute('/studies/1/days/2026-12-10');

    await screen.findByText('그날 상세 · 12월 10일');
    expect(screen.queryByRole('link', { name: /12월 9일/ })).toBeNull();
    expect(screen.getByRole('link', { name: '오늘 현황으로' }).getAttribute('href')).toBe('/studies/1/today');
    fireEvent.click(screen.getByRole('link', { name: /12월 11일/ }));

    expect(await screen.findByText('그날 상세 · 12월 11일')).toBeTruthy();
    expect(screen.getByRole('link', { name: /12월 10일/ }).getAttribute('href')).toBe('/studies/1/days/2026-12-10');
  });

  it('S16: 지난 날 상세에는 내 오늘 칸(면제권)과 공유 버튼이 없다', async () => {
    installFakeApi({
      ...dayApi(studyDayStatus(), ownerStudy),
      'GET /api/studies/1/days/2026-12-11': studyDayStatus({ today: false, studyDay: '2026-12-11' }),
    });

    renderRoute('/studies/1/days/2026-12-11');

    await screen.findByRole('list', { name: '멤버별 현황' });
    expect(screen.queryByRole('heading', { name: '내 오늘' })).toBeNull();
    expect(screen.queryByRole('button', { name: '면제권 쓰기' })).toBeNull();
    expect(screen.queryByRole('button', { name: '공유 문구 복사' })).toBeNull();
  });

  it('S16: 멤버가 아니거나 없는 스터디(404)면 찾지 못했다고 알리고 홈 링크를 준다', async () => {
    installFakeApi({
      'GET /api/me': me,
      'GET /api/studies/1': () => problem(404, '스터디를 찾을 수 없어요.'),
      'GET /api/studies/1/today': () => problem(404, '스터디를 찾을 수 없어요.'),
    });

    renderRoute(TODAY);

    expect(await screen.findByText('스터디를 찾지 못했어요. 탈퇴했거나 없는 스터디예요.')).toBeTruthy();
    expect(screen.getByRole('link', { name: '홈으로' }).getAttribute('href')).toBe('/');
  });

  it('S16: 아직 오지 않은 날(400)은 서버 안내를 보여 준다', async () => {
    installFakeApi({
      ...dayApi(),
      'GET /api/studies/1/days/2026-12-20': () => problem(400, '아직 오지 않은 날이에요.'),
    });

    renderRoute('/studies/1/days/2026-12-20');

    expect(await screen.findByText('아직 오지 않은 날이에요.')).toBeTruthy();
  });

  it('S16: 그날 상세를 열 수 없으면(400: 스터디가 생기기 전 날 등) 서버 안내와 함께 오늘 현황으로 가는 링크를 준다 (CodeRabbit 리뷰)', async () => {
    installFakeApi({
      ...dayApi(),
      'GET /api/studies/1/days/2026-12-01': () => problem(400, '스터디가 생기기 전 날이에요.'),
    });

    renderRoute('/studies/1/days/2026-12-01');

    expect(await screen.findByText('스터디가 생기기 전 날이에요.')).toBeTruthy();
    expect(screen.getByRole('link', { name: '오늘 현황으로' }).getAttribute('href')).toBe('/studies/1/today');
  });

  it('S16: 로그인하지 않았으면 로그인 안내를 보여 주고 현황을 부르지 않는다', async () => {
    const fake = installFakeApi({ 'GET /api/me': loggedOut });

    renderRoute(TODAY);

    expect(await screen.findByRole('heading', { name: '오늘 현황' })).toBeTruthy();
    expect(screen.getByRole('link', { name: 'GitHub로 로그인' })).toBeTruthy();
    expect(fake.requests.some((request) => new URL(request.url).pathname.startsWith('/api/studies/'))).toBe(false);
  });
});

describe('공유 문구 복사 (화면 6 공유 버튼, 5.9 텍스트 복사)', () => {
  it('S16: 그룹 스터디의 방장은 공유 문구를 복사할 수 있다. 공유 카드의 text를 클립보드에 넣는다', async () => {
    const writeText = stubClipboard(() => Promise.resolve());
    const fake = installFakeApi({ ...dayApi(studyDayStatus(), ownerStudy), 'GET /api/studies/1/share-card': shareCard() });

    renderRoute(TODAY);

    fireEvent.click(await screen.findByRole('button', { name: '공유 문구 복사' }));

    expect(await screen.findByText('복사했어요. 카톡방에 붙여 넣어 주세요.')).toBeTruthy();
    expect(writeText).toHaveBeenCalledWith(shareCard().text);
    const request = fake.requests.find((candidate) => new URL(candidate.url).pathname === '/api/studies/1/share-card');
    expect(new URL(request?.url ?? 'http://x').searchParams.get('type')).toBe('today');
  });

  it('S16: 클립보드를 쓸 수 없으면 공유 문구 칸을 보여 줘서 직접 복사하게 한다', async () => {
    stubClipboard(() => Promise.reject(new Error('denied')));
    installFakeApi({ ...dayApi(studyDayStatus(), ownerStudy), 'GET /api/studies/1/share-card': shareCard() });

    renderRoute(TODAY);

    fireEvent.click(await screen.findByRole('button', { name: '공유 문구 복사' }));

    const box = await screen.findByLabelText<HTMLTextAreaElement>('공유 문구');
    expect(box.value).toBe(shareCard().text);
    expect(screen.getByText('칸을 눌러 선택한 뒤 복사해 주세요.')).toBeTruthy();
  });

  it('S16: 공유 카드를 받지 못하면 서버 안내를 보여 준다', async () => {
    stubClipboard(() => Promise.resolve());
    installFakeApi({
      ...dayApi(studyDayStatus(), ownerStudy),
      'GET /api/studies/1/share-card': () => problem(503, '잠시 뒤 다시 시도해 주세요.'),
    });

    renderRoute(TODAY);

    fireEvent.click(await screen.findByRole('button', { name: '공유 문구 복사' }));

    expect(await screen.findByText('잠시 뒤 다시 시도해 주세요.')).toBeTruthy();
  });

  it('S16: 방장이 아니면 공유 버튼이 없다', async () => {
    installFakeApi(dayApi());

    renderRoute(TODAY);

    await screen.findByRole('list', { name: '멤버별 현황' });
    expect(screen.queryByRole('button', { name: '공유 문구 복사' })).toBeNull();
  });

  it('S16: 혼자 쓰기 스터디는 방장이어도 공유 버튼이 없다 (R15)', async () => {
    installFakeApi(dayApi(studyDayStatus(), studyDetail(1, '혼자 풀기', { mode: 'SOLO' })));

    renderRoute(TODAY);

    await screen.findByRole('list', { name: '멤버별 현황' });
    expect(screen.queryByRole('button', { name: '공유 문구 복사' })).toBeNull();
  });
});

describe('카카오톡 공유 (화면 6 공유 버튼, 5.9, S16 만들 것 5)', () => {
  /** 카카오 SDK의 가짜. 화면은 browser.loadKakao로 받는다. */
  function fakeKakao() {
    const sendDefault = vi.fn();
    const sdk: KakaoSdk = { init: vi.fn(), isInitialized: () => true, Share: { sendDefault } };
    return { sdk, sendDefault };
  }

  function shareRequests(fake: { requests: Request[] }) {
    return fake.requests.filter((request) => new URL(request.url).pathname === '/api/studies/1/share-card');
  }

  it('S16: 키가 있으면 그룹 스터디의 방장은 카카오톡으로 공유할 수 있다. 공유 카드로 만든 텍스트 템플릿을 보낸다', async () => {
    vi.stubEnv('VITE_KAKAO_JAVASCRIPT_KEY', 'test-key');
    const { sdk, sendDefault } = fakeKakao();
    const load = vi.spyOn(browser, 'loadKakao').mockResolvedValue(sdk);
    const fake = installFakeApi({ ...dayApi(studyDayStatus(), ownerStudy), 'GET /api/studies/1/share-card': shareCard() });

    renderRoute(TODAY);

    const button = await screen.findByRole('button', { name: '카카오톡으로 공유' });
    await waitFor(() => {
      expect(button.hasAttribute('disabled')).toBe(false);
    });
    fireEvent.click(button);

    expect(load).toHaveBeenCalledWith('test-key');
    expect(sendDefault).toHaveBeenCalledTimes(1);
    expect(sendDefault).toHaveBeenCalledWith({
      objectType: 'text',
      text: '[알고리즘 아침반] 12/12 인증 현황\n완료 1명 · 남음 1명 (octo-member) · 마감 24:00',
      link: { webUrl: 'https://example.com/studies/1/today', mobileWebUrl: 'https://example.com/studies/1/today' },
      buttonTitle: '현황 보기',
    });
    expect(new URL(shareRequests(fake)[0]?.url ?? 'http://x').searchParams.get('type')).toBe('today');
    expect(screen.getByRole('button', { name: '공유 문구 복사' })).toBeTruthy();
  });

  it('S29: 서버가 카드에 넣어 준 토큰을 카카오톡 공유의 콜백 인자로 보낸다', async () => {
    vi.stubEnv('VITE_KAKAO_JAVASCRIPT_KEY', 'test-key');
    const { sdk, sendDefault } = fakeKakao();
    vi.spyOn(browser, 'loadKakao').mockResolvedValue(sdk);
    installFakeApi({
      ...dayApi(studyDayStatus(), ownerStudy),
      'GET /api/studies/1/share-card': shareCard({ kakaoCallbackToken: 'signed-token' }),
    });

    renderRoute(TODAY);

    const button = await screen.findByRole('button', { name: '카카오톡으로 공유' });
    await waitFor(() => {
      expect(button.hasAttribute('disabled')).toBe(false);
    });
    fireEvent.click(button);

    expect(sendDefault).toHaveBeenCalledTimes(1);
    expect(sendDefault).toHaveBeenCalledWith(
      expect.objectContaining({ serverCallbackArgs: { token: 'signed-token' } }),
    );
  });

  it('S16: 누른 그 자리에서 공유를 연다. 카드를 미리 받아 두어 PC의 공유 팝업이 막히지 않게 한다', async () => {
    vi.stubEnv('VITE_KAKAO_JAVASCRIPT_KEY', 'test-key');
    const { sdk, sendDefault } = fakeKakao();
    vi.spyOn(browser, 'loadKakao').mockResolvedValue(sdk);
    const fake = installFakeApi({ ...dayApi(studyDayStatus(), ownerStudy), 'GET /api/studies/1/share-card': shareCard() });

    renderRoute(TODAY);

    const button = await screen.findByRole('button', { name: '카카오톡으로 공유' });
    await waitFor(() => {
      expect(button.hasAttribute('disabled')).toBe(false);
    });
    // 누르기 전에 카드를 이미 받아 두었다
    expect(shareRequests(fake)).toHaveLength(1);
    fireEvent.click(button);

    // 누른 뒤 기다리지 않고 바로 불렸다(누른 뒤 요청을 보내고 기다렸다면 아직 불리지 않음)
    expect(sendDefault).toHaveBeenCalledTimes(1);
    expect(shareRequests(fake)).toHaveLength(1);
  });

  it('S16: 공유 카드와 SDK를 받는 동안에는 카카오톡 버튼이 꺼져 있다', async () => {
    vi.stubEnv('VITE_KAKAO_JAVASCRIPT_KEY', 'test-key');
    vi.spyOn(browser, 'loadKakao').mockReturnValue(new Promise<KakaoSdk>(() => undefined));
    installFakeApi({ ...dayApi(studyDayStatus(), ownerStudy), 'GET /api/studies/1/share-card': shareCard() });

    renderRoute(TODAY);

    const button = await screen.findByRole('button', { name: '카카오톡으로 공유' });
    expect(button.hasAttribute('disabled')).toBe(true);
  });

  it('S16: SDK가 준비돼도 공유 카드를 받기 전에는 카카오톡 버튼이 꺼져 있고, 받으면 켜진다 (CodeRabbit 리뷰)', async () => {
    vi.stubEnv('VITE_KAKAO_JAVASCRIPT_KEY', 'test-key');
    const { sdk, sendDefault } = fakeKakao();
    vi.spyOn(browser, 'loadKakao').mockResolvedValue(sdk);
    const held: (() => void)[] = [];
    const fake = installFakeApi({
      ...dayApi(studyDayStatus(), ownerStudy),
      'GET /api/studies/1/share-card': () =>
        new Promise<Response>((resolve) => {
          held.push(() => {
            resolve(json(shareCard()));
          });
        }),
    });

    renderRoute(TODAY);

    const button = await screen.findByRole('button', { name: '카카오톡으로 공유' });
    await waitFor(() => {
      expect(shareRequests(fake)).toHaveLength(1);
    });
    // SDK는 준비됐다(바로 풀리는 Promise). 카드 응답만 기다리는 중이다
    await act(() => Promise.resolve());
    expect(button.hasAttribute('disabled')).toBe(true);
    fireEvent.click(button);
    expect(sendDefault).not.toHaveBeenCalled();

    act(() => {
      held.forEach((release) => {
        release();
      });
    });
    await waitFor(() => {
      expect(button.hasAttribute('disabled')).toBe(false);
    });
    fireEvent.click(button);
    expect(sendDefault).toHaveBeenCalledTimes(1);
  });

  it('S16: 화면을 보는 동안 공유 카드를 1분마다 다시 받아, 누르면 새 현황을 보낸다', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    try {
      vi.stubEnv('VITE_KAKAO_JAVASCRIPT_KEY', 'test-key');
      const { sdk, sendDefault } = fakeKakao();
      vi.spyOn(browser, 'loadKakao').mockResolvedValue(sdk);
      let summary = '완료 0명 · 남음 2명 (octo-member, octo-friend) · 마감 24:00';
      installFakeApi({
        ...dayApi(studyDayStatus(), ownerStudy),
        'GET /api/studies/1/share-card': () => json(shareCard({ summary })),
      });

      renderRoute(TODAY);

      const button = await screen.findByRole('button', { name: '카카오톡으로 공유' });
      await waitFor(() => {
        expect(button.hasAttribute('disabled')).toBe(false);
      });
      summary = '완료 1명 · 남음 1명 (octo-friend) · 마감 24:00';
      await act(() => vi.advanceTimersByTimeAsync(60_000));
      fireEvent.click(button);

      expect(sendDefault).toHaveBeenCalledWith(
        expect.objectContaining({ text: '[알고리즘 아침반] 12/12 인증 현황\n완료 1명 · 남음 1명 (octo-friend) · 마감 24:00' }),
      );
    } finally {
      vi.useRealTimers();
    }
  });

  it('S16: 탭이 뒤에 있다 돌아오면 공유 카드를 새로 받을 때까지 카카오톡 버튼을 끈다. 받은 지 2분이 넘은 카드는 보내지 않는다 (spec-reviewer)', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    try {
      vi.stubEnv('VITE_KAKAO_JAVASCRIPT_KEY', 'test-key');
      const { sdk, sendDefault } = fakeKakao();
      vi.spyOn(browser, 'loadKakao').mockResolvedValue(sdk);
      let summary = '완료 0명 · 남음 2명 (octo-member, octo-friend) · 마감 24:00';
      let hold = false;
      const held: (() => void)[] = [];
      installFakeApi({
        ...dayApi(studyDayStatus(), ownerStudy),
        'GET /api/studies/1/share-card': () => {
          const body = shareCard({ summary });
          if (!hold) {
            return json(body);
          }
          return new Promise<Response>((resolve) => {
            held.push(() => {
              resolve(json(body));
            });
          });
        },
      });

      renderRoute(TODAY);

      const button = await screen.findByRole('button', { name: '카카오톡으로 공유' });
      await waitFor(() => {
        expect(button.hasAttribute('disabled')).toBe(false);
      });
      // 탭이 뒤에 있는 동안은 다시 받지 않는다 (쿼리 기본값). 알림을 누르면 이 창으로 돌아온다 (sw.js notificationclick)
      act(() => {
        focusManager.setFocused(false);
      });
      await act(() => vi.advanceTimersByTimeAsync(10 * 60_000));
      summary = '완료 1명 · 남음 1명 (octo-friend) · 마감 24:00';
      hold = true;
      act(() => {
        focusManager.setFocused(true);
      });

      await waitFor(() => {
        expect(button.hasAttribute('disabled')).toBe(true);
      });
      fireEvent.click(button);
      expect(sendDefault).not.toHaveBeenCalled();

      act(() => {
        held.forEach((release) => {
          release();
        });
      });
      await waitFor(() => {
        expect(button.hasAttribute('disabled')).toBe(false);
      });
      fireEvent.click(button);
      expect(sendDefault).toHaveBeenCalledTimes(1);
      expect(sendDefault).toHaveBeenCalledWith(
        expect.objectContaining({ text: '[알고리즘 아침반] 12/12 인증 현황\n완료 1명 · 남음 1명 (octo-friend) · 마감 24:00' }),
      );
    } finally {
      focusManager.setFocused(undefined);
      vi.useRealTimers();
    }
  });

  it('S16: 화면이 다시 그려지기 전에 눌러도(기기가 잠들었다 깬 직후 등) 받은 지 2분이 넘은 카드는 보내지 않고 새로 받는다', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    try {
      vi.stubEnv('VITE_KAKAO_JAVASCRIPT_KEY', 'test-key');
      const { sdk, sendDefault } = fakeKakao();
      vi.spyOn(browser, 'loadKakao').mockResolvedValue(sdk);
      let summary = '완료 0명 · 남음 2명 (octo-member, octo-friend) · 마감 24:00';
      const fake = installFakeApi({
        ...dayApi(studyDayStatus(), ownerStudy),
        'GET /api/studies/1/share-card': () => json(shareCard({ summary })),
      });

      renderRoute(TODAY);

      const button = await screen.findByRole('button', { name: '카카오톡으로 공유' });
      await waitFor(() => {
        expect(button.hasAttribute('disabled')).toBe(false);
      });
      act(() => {
        focusManager.setFocused(false);
      });
      await act(() => vi.advanceTimersByTimeAsync(3 * 60_000));
      summary = '완료 1명 · 남음 1명 (octo-friend) · 마감 24:00';
      // 그동안 다시 받지도, 다시 그리지도 않아 버튼은 켜진 채다
      expect(button.hasAttribute('disabled')).toBe(false);
      const before = shareRequests(fake).length;
      fireEvent.click(button);

      expect(sendDefault).not.toHaveBeenCalled();
      await waitFor(() => {
        expect(shareRequests(fake)).toHaveLength(before + 1);
      });
      await waitFor(() => {
        expect(button.hasAttribute('disabled')).toBe(false);
      });
      fireEvent.click(button);
      expect(sendDefault).toHaveBeenCalledWith(
        expect.objectContaining({ text: '[알고리즘 아침반] 12/12 인증 현황\n완료 1명 · 남음 1명 (octo-friend) · 마감 24:00' }),
      );
    } finally {
      focusManager.setFocused(undefined);
      vi.useRealTimers();
    }
  });

  it('S16: 공유 카드를 다시 받지 못하면 받아 둔 카드가 있어도 카카오톡 버튼을 끄고 다시 받기를 준다 (옛 현황을 보내지 않음)', async () => {
    vi.stubEnv('VITE_KAKAO_JAVASCRIPT_KEY', 'test-key');
    const { sdk, sendDefault } = fakeKakao();
    vi.spyOn(browser, 'loadKakao').mockResolvedValue(sdk);
    let fail = false;
    installFakeApi({
      ...dayApi(studyDayStatus(), ownerStudy),
      'GET /api/studies/1/share-card': () => (fail ? problem(503, '잠시 뒤 다시 시도해 주세요.') : json(shareCard())),
      'POST /api/studies/1/exemptions': exemptionResponse({ exemptionsRemaining: 3 }),
    });

    renderRoute(TODAY);

    const button = await screen.findByRole('button', { name: '카카오톡으로 공유' });
    await waitFor(() => {
      expect(button.hasAttribute('disabled')).toBe(false);
    });
    fail = true;
    fireEvent.click(screen.getByRole('button', { name: '면제권 쓰기' }));

    expect(await screen.findByText('잠시 뒤 다시 시도해 주세요.')).toBeTruthy();
    expect(button.hasAttribute('disabled')).toBe(true);
    fireEvent.click(button);
    expect(sendDefault).not.toHaveBeenCalled();
    expect(screen.getByRole('button', { name: '공유 카드 다시 받기' })).toBeTruthy();
  });

  it('S16: 방장이 면제권을 쓰면 공유 카드도 다시 받는다 (카드의 면제 수가 바뀜)', async () => {
    vi.stubEnv('VITE_KAKAO_JAVASCRIPT_KEY', 'test-key');
    const { sdk } = fakeKakao();
    vi.spyOn(browser, 'loadKakao').mockResolvedValue(sdk);
    const fake = installFakeApi({
      ...dayApi(studyDayStatus(), ownerStudy),
      'GET /api/studies/1/share-card': shareCard(),
      'POST /api/studies/1/exemptions': exemptionResponse({ exemptionsRemaining: 3 }),
    });

    renderRoute(TODAY);

    await waitFor(() => {
      expect(shareRequests(fake)).toHaveLength(1);
    });
    fireEvent.click(await screen.findByRole('button', { name: '면제권 쓰기' }));

    await waitFor(() => {
      expect(shareRequests(fake)).toHaveLength(2);
    });
  });

  it('S16: 키가 없으면 카카오톡 버튼이 없고 SDK와 공유 카드를 미리 받지 않는다 (복사만)', async () => {
    vi.stubEnv('VITE_KAKAO_JAVASCRIPT_KEY', '');
    const load = vi.spyOn(browser, 'loadKakao');
    const fake = installFakeApi({ ...dayApi(studyDayStatus(), ownerStudy), 'GET /api/studies/1/share-card': shareCard() });

    renderRoute(TODAY);

    expect(await screen.findByRole('button', { name: '공유 문구 복사' })).toBeTruthy();
    expect(screen.queryByRole('button', { name: '카카오톡으로 공유' })).toBeNull();
    expect(load).not.toHaveBeenCalled();
    expect(shareRequests(fake)).toHaveLength(0);
  });

  it('S16: SDK를 불러오지 못하면(차단·오프라인) 카카오톡 버튼을 끄고 문구 복사를 안내한다', async () => {
    vi.stubEnv('VITE_KAKAO_JAVASCRIPT_KEY', 'test-key');
    vi.spyOn(browser, 'loadKakao').mockRejectedValue(new Error('blocked'));
    installFakeApi({ ...dayApi(studyDayStatus(), ownerStudy), 'GET /api/studies/1/share-card': shareCard() });

    renderRoute(TODAY);

    expect(await screen.findByText('카카오톡 공유를 불러오지 못했어요. 공유 문구를 복사해 주세요.')).toBeTruthy();
    expect(screen.getByRole('button', { name: '카카오톡으로 공유' }).hasAttribute('disabled')).toBe(true);
    expect(screen.getByRole('button', { name: '공유 문구 복사' }).hasAttribute('disabled')).toBe(false);
  });

  it('S16: SDK를 불러오지 못하면 공유 카드를 더 받지 않는다 (카카오톡 버튼을 켤 수 없어 쓸 데가 없음, spec-reviewer)', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    try {
      vi.stubEnv('VITE_KAKAO_JAVASCRIPT_KEY', 'test-key');
      vi.spyOn(browser, 'loadKakao').mockRejectedValue(new Error('blocked'));
      const fake = installFakeApi({ ...dayApi(studyDayStatus(), ownerStudy), 'GET /api/studies/1/share-card': shareCard() });

      renderRoute(TODAY);

      expect(await screen.findByText('카카오톡 공유를 불러오지 못했어요. 공유 문구를 복사해 주세요.')).toBeTruthy();
      const before = shareRequests(fake).length;
      await act(() => vi.advanceTimersByTimeAsync(3 * 60_000));
      expect(shareRequests(fake)).toHaveLength(before);
    } finally {
      vi.useRealTimers();
    }
  });

  it('S16: 공유 카드를 받지 못하면 카카오톡 버튼을 끄고 서버 안내와 다시 받기를 준다', async () => {
    vi.stubEnv('VITE_KAKAO_JAVASCRIPT_KEY', 'test-key');
    const { sdk, sendDefault } = fakeKakao();
    vi.spyOn(browser, 'loadKakao').mockResolvedValue(sdk);
    let fail = true;
    installFakeApi({
      ...dayApi(studyDayStatus(), ownerStudy),
      'GET /api/studies/1/share-card': () => (fail ? problem(503, '잠시 뒤 다시 시도해 주세요.') : json(shareCard())),
    });

    renderRoute(TODAY);

    expect(await screen.findByText('잠시 뒤 다시 시도해 주세요.')).toBeTruthy();
    const button = screen.getByRole('button', { name: '카카오톡으로 공유' });
    expect(button.hasAttribute('disabled')).toBe(true);

    fail = false;
    fireEvent.click(screen.getByRole('button', { name: '공유 카드 다시 받기' }));

    await waitFor(() => {
      expect(button.hasAttribute('disabled')).toBe(false);
    });
    expect(screen.queryByText('잠시 뒤 다시 시도해 주세요.')).toBeNull();
    fireEvent.click(button);
    expect(sendDefault).toHaveBeenCalledTimes(1);
  });

  it('S16: 카카오 SDK가 공유를 열지 못하고 예외를 던지면 문구 복사를 안내한다', async () => {
    vi.stubEnv('VITE_KAKAO_JAVASCRIPT_KEY', 'test-key');
    const { sdk, sendDefault } = fakeKakao();
    sendDefault.mockImplementation(() => {
      throw new Error('unsupported');
    });
    vi.spyOn(browser, 'loadKakao').mockResolvedValue(sdk);
    installFakeApi({ ...dayApi(studyDayStatus(), ownerStudy), 'GET /api/studies/1/share-card': shareCard() });

    renderRoute(TODAY);

    const button = await screen.findByRole('button', { name: '카카오톡으로 공유' });
    await waitFor(() => {
      expect(button.hasAttribute('disabled')).toBe(false);
    });
    fireEvent.click(button);

    expect(await screen.findByText('카카오톡 공유를 열지 못했어요. 공유 문구를 복사해 주세요.')).toBeTruthy();
  });

  it('S16: 방장이 아니면 카카오톡 버튼이 없고 SDK를 불러오지 않는다', async () => {
    vi.stubEnv('VITE_KAKAO_JAVASCRIPT_KEY', 'test-key');
    const load = vi.spyOn(browser, 'loadKakao');
    installFakeApi(dayApi());

    renderRoute(TODAY);

    await screen.findByRole('list', { name: '멤버별 현황' });
    expect(screen.queryByRole('button', { name: '카카오톡으로 공유' })).toBeNull();
    expect(load).not.toHaveBeenCalled();
  });

  it('S16: 혼자 쓰기 스터디는 방장이어도 카카오톡 버튼이 없고 SDK를 불러오지 않는다 (R15)', async () => {
    vi.stubEnv('VITE_KAKAO_JAVASCRIPT_KEY', 'test-key');
    const load = vi.spyOn(browser, 'loadKakao');
    installFakeApi(dayApi(studyDayStatus(), studyDetail(1, '혼자 풀기', { mode: 'SOLO' })));

    renderRoute(TODAY);

    await screen.findByRole('list', { name: '멤버별 현황' });
    expect(screen.queryByRole('button', { name: '카카오톡으로 공유' })).toBeNull();
    expect(load).not.toHaveBeenCalled();
  });

  it('S16: 지난 날 상세에는 카카오톡 버튼이 없고 SDK를 불러오지 않는다', async () => {
    vi.stubEnv('VITE_KAKAO_JAVASCRIPT_KEY', 'test-key');
    const load = vi.spyOn(browser, 'loadKakao');
    installFakeApi({
      ...dayApi(studyDayStatus(), ownerStudy),
      'GET /api/studies/1/days/2026-12-11': studyDayStatus({ today: false, studyDay: '2026-12-11' }),
    });

    renderRoute('/studies/1/days/2026-12-11');

    await screen.findByRole('list', { name: '멤버별 현황' });
    expect(screen.queryByRole('button', { name: '카카오톡으로 공유' })).toBeNull();
    expect(load).not.toHaveBeenCalled();
  });
});

describe('면제권 (화면 8, 오늘 현황의 내 오늘 칸, 사람이 정함 2026-12-12)', () => {
  /** 내 멤버 일을 서버처럼 기억한다. 면제권을 쓰면 면제(면제권), 취소하면 남음으로 돌아간다. */
  function exemptionApi(initial: Member) {
    let mine = initial;
    return {
      ...dayApi(),
      'GET /api/studies/1/today': () => json(studyDayStatus({ members: [mine] })),
      'POST /api/studies/1/exemptions': () => {
        const remaining = (mine.exemptionsRemaining ?? 0) - 1;
        mine = { ...mine, status: 'EXEMPT', exemptReason: 'TICKET', exemptionUsed: true, exemptionsRemaining: remaining };
        return json(exemptionResponse({ exemptionsRemaining: remaining }));
      },
      'DELETE /api/studies/1/exemptions/2026-12-12': () => {
        const remaining = (mine.exemptionsRemaining ?? 0) + 1;
        mine = { ...mine, status: 'REMAINING', exemptReason: null, exemptionUsed: false, exemptionsRemaining: remaining };
        return json(exemptionResponse({ exemptionUsed: false, exemptionsRemaining: remaining }));
      },
    };
  }

  function myPanel(): HTMLElement {
    return screen.getByRole('region', { name: '내 오늘' });
  }

  it('S16: 내 오늘 칸에 내 상태, 남은 면제권, 마감 시각, 수동 인증 링크를 보여 준다 (2.6 화면 8 마감 시각 표시)', async () => {
    installFakeApi(dayApi(studyDayStatus({ members: [dayMember(me.id, me.githubLogin, { exemptionsRemaining: 3 })] })));

    renderRoute(TODAY);

    await screen.findByRole('heading', { name: '내 오늘' });
    const panel = myPanel();
    expect(within(panel).getByText('남음')).toBeTruthy();
    expect(within(panel).getByText('남은 면제권 3/4개')).toBeTruthy();
    expect(within(panel).getByRole('button', { name: '면제권 쓰기' })).toBeTruthy();
    expect(within(panel).getByText('마감(24:00) 전까지 쓰고 취소할 수 있어요.')).toBeTruthy();
    expect(within(panel).getByRole('link', { name: '수동 인증하기' }).getAttribute('href')).toBe('/solves?study=1');
  });

  it('S16: 면제권 쓰기를 누르면 오늘 날짜로 쓰고, 다시 불러온 현황에 면제권 사용과 취소 버튼을 보여 준다 (R8)', async () => {
    const fake = installFakeApi(exemptionApi(dayMember(me.id, me.githubLogin, { exemptionsRemaining: 3 })));

    renderRoute(TODAY);

    fireEvent.click(await screen.findByRole('button', { name: '면제권 쓰기' }));

    expect(await screen.findByRole('button', { name: '면제권 취소' })).toBeTruthy();
    const panel = myPanel();
    expect(within(panel).getByText('오늘 면제권을 썼어요.')).toBeTruthy();
    expect(within(panel).getByText('남은 면제권 2/4개')).toBeTruthy();
    expect(within(panel).getByText('목표를 채우면 판정 때 성공이 되고 면제권은 돌려받아요.')).toBeTruthy();
    const post = fake.requests.find((request) => request.method === 'POST');
    expect(await post?.json()).toEqual({ studyDay: '2026-12-12' });
  });

  it('S16: 면제권 취소를 누르면 오늘 날짜의 면제권을 취소하고 쓰기 버튼으로 돌아간다 (R8)', async () => {
    const fake = installFakeApi(
      exemptionApi(
        dayMember(me.id, me.githubLogin, { status: 'EXEMPT', exemptReason: 'TICKET', exemptionUsed: true, exemptionsRemaining: 2 }),
      ),
    );

    renderRoute(TODAY);

    fireEvent.click(await screen.findByRole('button', { name: '면제권 취소' }));

    expect(await screen.findByRole('button', { name: '면제권 쓰기' })).toBeTruthy();
    expect(within(myPanel()).getByText('남은 면제권 3/4개')).toBeTruthy();
    expect(fake.requests.some((request) => request.method === 'DELETE')).toBe(true);
  });

  it('S16: 면제권을 쓴 날도 판정 전에는 센 수를 보여 준다. 목표를 채우면 성공이 되기 때문이다 (R8)', async () => {
    installFakeApi(
      dayApi(
        studyDayStatus({
          dailyGoal: 2,
          members: [
            dayMember(me.id, me.githubLogin, { status: 'EXEMPT', exemptReason: 'TICKET', exemptionUsed: true, solvedCount: 1 }),
          ],
        }),
      ),
    );

    renderRoute(TODAY);

    await screen.findByRole('heading', { name: '내 오늘' });
    expect(within(myPanel()).getByText('1/2문제')).toBeTruthy();
    expect(within(memberRow(me.githubLogin)).getByText('1/2문제')).toBeTruthy();
  });

  it.each([
    ['목표를 채운 날', dayMember(me.id, me.githubLogin, { status: 'DONE', solvedCount: 1 })],
    ['면제권이 남지 않은 날', dayMember(me.id, me.githubLogin, { exemptionsRemaining: 0 })],
  ])('S16: %s에는 면제권 쓰기 버튼이 없다', async (_name, mine) => {
    installFakeApi(dayApi(studyDayStatus({ members: [mine] })));

    renderRoute(TODAY);

    await screen.findByRole('heading', { name: '내 오늘' });
    expect(within(myPanel()).queryByRole('button', { name: '면제권 쓰기' })).toBeNull();
  });

  it('S16: 이번 기수 면제권을 다 썼으면 그렇다고 안내한다', async () => {
    installFakeApi(dayApi(studyDayStatus({ members: [dayMember(me.id, me.githubLogin, { exemptionsRemaining: 0 })] })));

    renderRoute(TODAY);

    await screen.findByRole('heading', { name: '내 오늘' });
    expect(within(myPanel()).getByText('이번 기수 면제권을 다 썼어요.')).toBeTruthy();
  });

  it('S16: 이번 기수 규칙의 기수당 면제권이 0개면 다 썼다고 하지 않고 이번 기수에는 면제권이 없다고 안내한다 (R1 범위 0~10, R2 다음 기수부터 바뀜)', async () => {
    const noTickets = studyDetail(1, '알고리즘 아침반', {
      myRole: 'MEMBER',
      ownerUserId: 8,
      rule: { ...memberStudy.rule, exemptionsPerSeason: 0 },
    });
    installFakeApi(dayApi(studyDayStatus({ members: [dayMember(me.id, me.githubLogin, { exemptionsRemaining: 0 })] }), noTickets));

    renderRoute(TODAY);

    await screen.findByRole('heading', { name: '내 오늘' });
    expect(within(myPanel()).getByText('이번 기수에는 면제권이 없어요.')).toBeTruthy();
    expect(within(myPanel()).queryByText(/남은 면제권/)).toBeNull();
    expect(within(myPanel()).queryByText('이번 기수 면제권을 다 썼어요.')).toBeNull();
    expect(within(myPanel()).queryByRole('button', { name: '면제권 쓰기' })).toBeNull();
  });

  it.each([
    ['쉬는 날', studyDayStatus({ restDay: true, members: [dayMember(me.id, me.githubLogin, { status: 'EXEMPT', exemptReason: 'REST_DAY' })] })],
    ['가입한 날(판정하지 않는 날)', studyDayStatus({ members: [dayMember(me.id, me.githubLogin, { status: 'NOT_JUDGED' })] })],
    ['기수 밖의 날', studyDayStatus({ inSeason: false, members: [dayMember(me.id, me.githubLogin, { status: 'NOT_JUDGED', exemptionsRemaining: null })] })],
  ])('S16: %s에는 면제권 칸이 없다 (서버도 400)', async (_name, today) => {
    installFakeApi(dayApi(today));

    renderRoute(TODAY);

    await screen.findByRole('heading', { name: '내 오늘' });
    expect(within(myPanel()).queryByText(/남은 면제권/)).toBeNull();
    expect(within(myPanel()).queryByRole('button', { name: /면제권/ })).toBeNull();
  });

  it('S16: 면제권을 쓰지 못하면(409) 서버 안내를 보여 준다', async () => {
    installFakeApi({
      ...dayApi(),
      'POST /api/studies/1/exemptions': () => problem(409, '오늘 목표를 이미 채워서 면제권을 쓸 수 없어요.', 'GOAL_ALREADY_MET'),
    });

    renderRoute(TODAY);

    fireEvent.click(await screen.findByRole('button', { name: '면제권 쓰기' }));

    expect(await screen.findByText('오늘 목표를 이미 채워서 면제권을 쓸 수 없어요.')).toBeTruthy();
  });

  it('S16: 면제권을 쓴 뒤 현황을 다시 받지 못하면 그렇다고 알리고 쓰기·취소 버튼을 숨기며, 다시 불러오면 새 상태를 보여 준다 (CodeRabbit 리뷰)', async () => {
    let failToday = false;
    let mine = dayMember(me.id, me.githubLogin, { exemptionsRemaining: 3 });
    installFakeApi({
      ...dayApi(),
      'GET /api/studies/1/today': () => (failToday ? new Response(null, { status: 500 }) : json(studyDayStatus({ members: [mine] }))),
      'POST /api/studies/1/exemptions': () => {
        mine = { ...mine, status: 'EXEMPT', exemptReason: 'TICKET', exemptionUsed: true, exemptionsRemaining: 2 };
        failToday = true;
        return json(exemptionResponse({ exemptionsRemaining: 2 }));
      },
    });

    renderRoute(TODAY);

    fireEvent.click(await screen.findByRole('button', { name: '면제권 쓰기' }));

    expect(
      await screen.findByText('현황을 새로 불러오지 못했어요. 아래는 마지막으로 받은 내용이라 지금과 다를 수 있어요.'),
    ).toBeTruthy();
    expect(within(myPanel()).queryByRole('button', { name: '면제권 쓰기' })).toBeNull();
    expect(within(myPanel()).queryByRole('button', { name: '면제권 취소' })).toBeNull();

    failToday = false;
    fireEvent.click(screen.getByRole('button', { name: '다시 불러오기' }));

    expect(await within(myPanel()).findByRole('button', { name: '면제권 취소' })).toBeTruthy();
    expect(within(myPanel()).getByText('남은 면제권 2/4개')).toBeTruthy();
    expect(screen.queryByText(/새로 불러오지 못했어요/)).toBeNull();
  });

  it('S16: 면제권을 쓰는 동안 버튼을 끈다 (두 번 누르지 않게)', async () => {
    let release: () => void = () => undefined;
    installFakeApi({
      ...dayApi(),
      'POST /api/studies/1/exemptions': () =>
        new Promise<Response>((resolve) => {
          release = () => {
            resolve(json(exemptionResponse()));
          };
        }),
    });

    renderRoute(TODAY);

    const button = await screen.findByRole('button', { name: '면제권 쓰기' });
    fireEvent.click(button);

    await waitFor(() => {
      expect((button as HTMLButtonElement).disabled).toBe(true);
    });
    release();
  });
});

describe('오늘 현황에서 상세·설정으로', () => {
  it('S16: 오늘 현황에 스터디 정보 링크가 있고, 스터디 설정 링크는 방장에게만 보인다 (/studies/{id}, /studies/{id}/settings)', async () => {
    installFakeApi(dayApi());
    const { unmount } = renderRoute(TODAY);

    const info = await screen.findByRole('link', { name: '스터디 정보' });
    expect(info.getAttribute('href')).toBe('/studies/1');
    expect(screen.queryByRole('link', { name: '스터디 설정' })).toBeNull();
    unmount();

    installFakeApi(dayApi(studyDayStatus(), ownerStudy));
    renderRoute(TODAY);

    const settings = await screen.findByRole('link', { name: '스터디 설정' });
    expect(settings.getAttribute('href')).toBe('/studies/1/settings');
  });
});

describe('오늘 현황에서 기록으로 (S26, 사람이 정함 2026-12-23)', () => {
  it('S26: 기록 링크는 내 기록으로, 멤버 이름은 그 멤버의 기록으로 간다. 나간 멤버의 이름은 링크가 아니다', async () => {
    installFakeApi(
      dayApi(
        studyDayStatus({
          members: [
            dayMember(me.id, me.githubLogin),
            dayMember(8, 'octo-friend'),
            dayMember(9, 'octo-left', { active: false }),
          ],
        }),
      ),
    );

    renderRoute(TODAY);

    expect((await screen.findByRole('link', { name: '기록' })).getAttribute('href')).toBe('/studies/1/stats');
    expect(screen.getByRole('link', { name: 'octo-friend' }).getAttribute('href')).toBe('/studies/1/stats?user=8');
    const mine = within(memberRow(me.githubLogin));
    await mine.findByText('나');
    expect(mine.getByRole('link', { name: me.githubLogin }).getAttribute('href')).toBe('/studies/1/stats');
    expect(within(memberRow('octo-left')).queryByRole('link')).toBeNull();
  });
});

describe('이의로 가는 길 (S22 만들 것 10)', () => {
  const DAY_PATH = '/studies/1/days/2026-12-11';
  const DAY = 'GET /api/studies/1/days/2026-12-11';
  const PERIOD = 'GET /api/studies/1/appeals/filing-period';
  const JUDGED_AT = '2026-12-11T15:35:00Z';
  const failed = dayMember(me.id, me.githubLogin, { result: 'FAIL', judgedAt: JUDGED_AT });
  const friend = dayMember(8, 'octo-friend', { status: 'DONE', result: 'SUCCESS', solvedCount: 1, judgedAt: JUDGED_AT });
  const reported = recentSolve({ source: 'SELF_REPORT', selfReport: { id: 5, evidenceUrl: 'https://example.com/submit/1' } });

  function pastDay(overrides: Partial<Schemas['StudyDayStatusResponse']> = {}) {
    return studyDayStatus({ studyDay: '2026-12-11', today: false, members: [failed, friend], ...overrides });
  }

  function feedRow(title: string): HTMLElement {
    const row = within(screen.getByRole('list', { name: '최근 풀이' }))
      .getAllByRole('listitem')
      .find((item) => item.textContent.includes(title));
    if (row === undefined) {
      throw new Error(`풀이 줄이 없어요: ${title}`);
    }
    return row;
  }

  function at(instant: string) {
    vi.spyOn(browser, 'now').mockReturnValue(Date.parse(instant));
  }

  it('S22: 이의함 링크가 있고, 내가 실패한 날에는 기한 시각과 신청 링크를 보여 준다', async () => {
    at('2026-12-12T03:00:00Z');
    installFakeApi({ ...dayApi(), [DAY]: pastDay() });

    renderRoute(DAY_PATH);

    expect((await screen.findByRole('link', { name: '이의함' })).getAttribute('href')).toBe('/studies/1/appeals');
    expect(screen.getByText(/판정이 틀렸다면 12월 15일 오전 12:35까지/)).toBeTruthy();
    expect(screen.getByRole('link', { name: '이의를 신청' }).getAttribute('href')).toBe('/studies/1/appeals?day=2026-12-11');
  });

  it('S22: 판정하고 3일이 지났거나, 실패가 아니거나, 혼자 쓰는 스터디면 신청 링크가 없다 (R11, R15)', async () => {
    at('2026-12-14T15:35:00Z');
    installFakeApi({ ...dayApi(), [DAY]: pastDay({ recentSolves: [reported] }), [PERIOD]: { fileBy: '2026-12-14T15:35:00Z' } });
    const late = renderRoute(DAY_PATH);
    await screen.findByRole('list', { name: '멤버별 현황' });
    expect(screen.queryByRole('link', { name: '이의를 신청' })).toBeNull();
    expect(screen.queryByRole('link', { name: '반대하기' })).toBeNull();
    late.unmount();

    at('2026-12-12T03:00:00Z');
    installFakeApi({
      ...dayApi(),
      [DAY]: pastDay({ members: [dayMember(me.id, me.githubLogin, { status: 'DONE', result: 'SUCCESS', judgedAt: JUDGED_AT })] }),
    });
    const success = renderRoute(DAY_PATH);
    await screen.findByRole('list', { name: '멤버별 현황' });
    expect(screen.queryByRole('link', { name: '이의를 신청' })).toBeNull();
    success.unmount();

    installFakeApi({ ...dayApi(undefined, studyDetail(1, '혼자 풀기', { mode: 'SOLO' })), [DAY]: pastDay({ members: [failed] }) });
    renderRoute(DAY_PATH);
    await screen.findByRole('list', { name: '멤버별 현황' });
    expect(screen.queryByRole('link', { name: '이의를 신청' })).toBeNull();
    expect(screen.queryByRole('link', { name: '이의함' })).toBeNull();
  });

  it('S22: 반대가 인정돼 실패로 바뀐 날은 처음 판정하고 3일이 지났어도 서버가 준 기한과 신청 링크를 보여 준다 (사람이 정함 2026-12-22)', async () => {
    at('2026-12-20T03:00:00Z');
    const fake = installFakeApi({
      ...dayApi(),
      [DAY]: pastDay(),
      [PERIOD]: { fileBy: '2026-12-21T15:35:00Z' },
    });

    renderRoute(DAY_PATH);

    expect(await screen.findByText(/판정이 틀렸다면 12월 22일 오전 12:35까지/)).toBeTruthy();
    expect(screen.getByRole('link', { name: '이의를 신청' }).getAttribute('href')).toBe('/studies/1/appeals?day=2026-12-11');
    const asked = fake.requests.find((request) => request.url.includes('/appeals/filing-period'));
    expect(new URL(asked?.url ?? '').searchParams.get('studyDay')).toBe('2026-12-11');
  });

  it('S22: 신청 기한을 받지 못했고 처음 판정하고 3일이 지났으면 확인하지 못했다고 알리고 이의함으로 보낸다', async () => {
    at('2026-12-20T03:00:00Z');
    installFakeApi({ ...dayApi(), [DAY]: pastDay(), [PERIOD]: () => problem(500, '잠시 뒤 다시 시도해 주세요.') });

    renderRoute(DAY_PATH);

    expect(await screen.findByText(/이의 신청 기한을 확인하지 못했어요/)).toBeTruthy();
    expect(screen.getByRole('link', { name: '이의함에서 신청' }).getAttribute('href')).toBe('/studies/1/appeals?day=2026-12-11');
  });

  it('S22: 다른 멤버의 수동 인증 줄에 증거 링크와 반대 링크가 있고, 내 것과 GitHub 풀이에는 반대 링크가 없다', async () => {
    at('2026-12-12T03:00:00Z');
    const mine = recentSolve({
      userId: me.id,
      login: me.githubLogin,
      problemNo: '1001',
      source: 'SELF_REPORT',
      selfReport: { id: 6, evidenceUrl: null },
    });
    installFakeApi({ ...dayApi(), [DAY]: pastDay({ recentSolves: [reported, mine, recentSolve({ problemNo: '1002' })] }) });

    renderRoute(DAY_PATH);

    await screen.findByRole('list', { name: '최근 풀이' });
    const other = within(feedRow('백준 1000'));
    expect(other.getByRole('link', { name: '증거 링크' }).getAttribute('href')).toBe('https://example.com/submit/1');
    expect(other.getByRole('link', { name: '반대하기' }).getAttribute('href')).toBe('/studies/1/appeals?day=2026-12-11&report=5');
    expect(within(feedRow('백준 1001')).queryByRole('link')).toBeNull();
    expect(within(feedRow('백준 1002')).queryByRole('link')).toBeNull();
  });

  it('S22: 아직 판정하지 않은 오늘의 수동 인증에도 반대할 수 있다 (R7)', async () => {
    installFakeApi(
      dayApi(
        studyDayStatus({
          members: [dayMember(me.id, me.githubLogin), dayMember(8, 'octo-friend', { status: 'DONE', solvedCount: 1 })],
          recentSolves: [reported],
        }),
      ),
    );

    renderRoute(TODAY);

    expect((await screen.findByRole('link', { name: '반대하기' })).getAttribute('href')).toBe('/studies/1/appeals?day=2026-12-12&report=5');
  });
});

describe('그날의 수동 인증 모두 보기 (R7, 사람이 정함 2026-12-22 "S23 전에 작은 PR")', () => {
  const DAY_PATH = '/studies/1/days/2026-12-11';
  const DAY = 'GET /api/studies/1/days/2026-12-11';
  const REPORTS = 'GET /api/studies/1/days/2026-12-11/self-reports';
  const JUDGED_AT = '2026-12-11T15:35:00Z';
  const OPEN = { name: '수동 인증 모두 보기' };

  /** 센 풀이는 51개인데 최근 풀이에는 서버가 자른 50개만 온 날. */
  function crowdedDay(overrides: Partial<Schemas['StudyDayStatusResponse']> = {}) {
    return studyDayStatus({
      studyDay: '2026-12-11',
      today: false,
      members: [
        dayMember(me.id, me.githubLogin, { result: 'SUCCESS', status: 'DONE', solvedCount: 1, judgedAt: JUDGED_AT }),
        dayMember(8, 'octo-friend', { result: 'SUCCESS', status: 'DONE', solvedCount: 50, judgedAt: JUDGED_AT }),
      ],
      recentSolves: Array.from({ length: 50 }, (_, index) => recentSolve({ problemNo: String(2000 + index) })),
      ...overrides,
    });
  }

  function report(id: number, problemNo: string, overrides: Partial<Schemas['RecentSolveResponse']> = {}) {
    return recentSolve({
      problemNo,
      title: null,
      source: 'SELF_REPORT',
      selfReport: { id, evidenceUrl: `https://example.com/submit/${String(id)}` },
      ...overrides,
    });
  }

  async function reportRows() {
    return within(await screen.findByRole('list', { name: '그날의 수동 인증' })).getAllByRole('listitem');
  }

  beforeEach(() => {
    vi.spyOn(browser, 'now').mockReturnValue(Date.parse('2026-12-12T03:00:00Z'));
  });

  it('R7: 풀이가 많아 최근 풀이에 다 나오지 않으면, 눌러서 그날의 수동 인증을 모두 보고 반대할 수 있다', async () => {
    const fake = installFakeApi({
      ...dayApi(),
      [DAY]: crowdedDay(),
      [REPORTS]: selfReportPage([report(5, '1000'), report(6, '1001', { userId: me.id, login: me.githubLogin })]),
    });
    renderRoute(DAY_PATH);

    const open = await screen.findByRole('button', OPEN);
    expect(screen.getByText(/최근 풀이는 일부만 보여요/)).toBeTruthy();
    // 누르기 전에는 부르지 않는다
    expect(fake.requests.some((request) => request.url.includes('self-reports'))).toBe(false);
    fireEvent.click(open);

    const [other, mine] = await reportRows();
    if (other === undefined || mine === undefined) {
      throw new Error('수동 인증이 두 개가 아니에요');
    }
    expect(within(other).getByText('octo-friend')).toBeTruthy();
    expect(within(other).getByRole('link', { name: '증거 링크' }).getAttribute('href')).toBe('https://example.com/submit/5');
    expect(within(other).getByRole('link', { name: '반대하기' }).getAttribute('href')).toBe('/studies/1/appeals?day=2026-12-11&report=5');
    expect(within(mine).queryByRole('link', { name: '반대하기' })).toBeNull();
    expect(screen.queryByRole('button', OPEN)).toBeNull();
  });

  it('S22: 최근 풀이가 그날 풀이의 전부이거나 혼자 쓰는 스터디면 모두 보기가 없다', async () => {
    installFakeApi({
      ...dayApi(),
      [DAY]: crowdedDay({ members: [dayMember(8, 'octo-friend', { status: 'DONE', solvedCount: 50 })] }),
    });
    const all = renderRoute(DAY_PATH);
    await screen.findByRole('list', { name: '최근 풀이' });
    expect(screen.queryByRole('button', OPEN)).toBeNull();
    all.unmount();

    installFakeApi({ ...dayApi(studyDayStatus(), { ...ownerStudy, mode: 'SOLO' }), [DAY]: crowdedDay() });
    renderRoute(DAY_PATH);
    await screen.findByRole('list', { name: '최근 풀이' });
    expect(screen.queryByRole('button', OPEN)).toBeNull();
  });

  it('S22: 계정을 삭제한 멤버의 센 수만 남은 날에는 최근 풀이가 잘렸다고 하지 않는다', async () => {
    // 계정 삭제는 풀이를 지우고 센 수는 남긴다 (security.md 9.8). 그날 풀이가 적으면 잘린 것이 아니다
    installFakeApi({ ...dayApi(), [DAY]: crowdedDay({ recentSolves: [recentSolve({ problemNo: '2000' })] }) });

    renderRoute(DAY_PATH);

    await screen.findByRole('list', { name: '최근 풀이' });
    expect(screen.queryByRole('button', OPEN)).toBeNull();
    expect(screen.queryByText(/최근 풀이는 일부만 보여요/)).toBeNull();
  });

  it('S22: 오늘 현황에서도 오늘 날짜의 수동 인증을 모두 볼 수 있다', async () => {
    installFakeApi({
      ...dayApi(crowdedDay({ studyDay: '2026-12-12', today: true })),
      'GET /api/studies/1/days/2026-12-12/self-reports': selfReportPage([report(5, '1000')]),
    });
    renderRoute(TODAY);

    fireEvent.click(await screen.findByRole('button', OPEN));

    const [row] = await reportRows();
    expect(row?.textContent).toContain('백준 1000');
    expect(screen.getByRole('link', { name: '반대하기' }).getAttribute('href')).toBe('/studies/1/appeals?day=2026-12-12&report=5');
  });

  it('S22: 한 페이지를 넘으면 더 보기로 이어 받고, 겹쳐 온 것은 한 번만 보여 준다', async () => {
    const fake = installFakeApi({
      ...dayApi(),
      [DAY]: crowdedDay(),
      [REPORTS]: (request: Request) =>
        json(
          new URL(request.url).searchParams.get('page') === '1'
            ? selfReportPage([report(6, '1001'), report(5, '1000')], 1, 2)
            : selfReportPage([report(7, '1002'), report(6, '1001')], 0, 2),
        ),
    });
    renderRoute(DAY_PATH);
    fireEvent.click(await screen.findByRole('button', OPEN));
    expect(await reportRows()).toHaveLength(2);

    fireEvent.click(screen.getByRole('button', { name: '수동 인증 더 보기' }));

    await waitFor(async () => {
      expect(await reportRows()).toHaveLength(3);
    });
    expect(screen.queryByRole('button', { name: '수동 인증 더 보기' })).toBeNull();
    expect(fake.requests.filter((request) => request.url.includes('self-reports'))).toHaveLength(2);
  });

  it('S22: 수동 인증이 없으면 없다고, 받지 못하면 다시 눌러 받게 한다', async () => {
    let failing = true;
    installFakeApi({
      ...dayApi(),
      [DAY]: crowdedDay(),
      [REPORTS]: () => (failing ? problem(500, '잠시 뒤 다시 시도해 주세요.') : json(selfReportPage([]))),
    });
    renderRoute(DAY_PATH);
    fireEvent.click(await screen.findByRole('button', OPEN));
    expect(await screen.findByRole('alert')).toBeTruthy();

    failing = false;
    fireEvent.click(screen.getByRole('button', { name: '다시 불러오기' }));

    expect(await screen.findByText('이날 센 수동 인증이 없어요.')).toBeTruthy();
  });

  describe('이어가기 질문 안내 (S27, R13)', () => {
    it('S27: 질문이 열려 있고 답하지 않았으면 언제 끝나는지와 답할 곳을 안내한다', async () => {
      installFakeApi(dayApi(studyDayStatus(), { ...memberStudy, continuation: continuation({ lastDay: '2026-12-15' }) }));

      renderRoute(TODAY);

      const notice = await screen.findByText(/1기는 12월 15일에 끝나요. 다음 기수도 이어갈지 알려 주세요/);
      expect(notice.textContent).toContain('답하지 않으면 이어가요.');
      expect(within(notice).getByRole('link', { name: '답하기' }).getAttribute('href')).toBe('/studies/1/season');
    });

    it('S27: 그만하기로 했으면 언제까지인지와 바꿀 곳을 안내하고, 이어가기로 했으면 안내하지 않는다', async () => {
      installFakeApi(dayApi(studyDayStatus(), { ...memberStudy, continuation: continuation({ answer: 'STOP' }) }));
      const { unmount } = renderRoute(TODAY);

      const notice = await screen.findByText(/1월 3일까지 하고 이 스터디를 그만하기로 했어요/);
      expect(within(notice).getByRole('link', { name: '바꾸기' }).getAttribute('href')).toBe('/studies/1/season');
      unmount();

      installFakeApi(dayApi(studyDayStatus(), { ...memberStudy, continuation: continuation({ answer: 'CONTINUE' }) }));
      renderRoute(TODAY);

      await screen.findByRole('heading', { name: '알고리즘 아침반', level: 1 });
      expect(screen.queryByText(/다음 기수도 이어갈지|그만하기로 했어요/)).toBeNull();
    });

    it('S27: 질문이 없는 때(방장 포함)와 지난 날 상세에는 안내가 없고, 기수 요약으로 가는 링크만 있다', async () => {
      const asked = { ...memberStudy, continuation: continuation() };
      installFakeApi({
        ...dayApi(studyDayStatus(), ownerStudy),
        'GET /api/studies/1/days/2026-12-11': studyDayStatus({ studyDay: '2026-12-11', today: false }),
      });
      const { unmount } = renderRoute(TODAY);
      expect((await screen.findByRole('link', { name: '기수 요약' })).getAttribute('href')).toBe('/studies/1/season');
      expect(screen.queryByText(/이어갈지/)).toBeNull();
      unmount();

      installFakeApi({
        ...dayApi(studyDayStatus(), asked),
        'GET /api/studies/1/days/2026-12-11': studyDayStatus({ studyDay: '2026-12-11', today: false }),
      });
      renderRoute('/studies/1/days/2026-12-11');

      expect(await screen.findByText('그날 상세 · 12월 11일')).toBeTruthy();
      expect(screen.queryByText(/이어갈지/)).toBeNull();
    });
  });

  describe('스터디 닫기 (S23, R14)', () => {
    const closed = { ...ownerStudy, closingDay: '2026-12-11' };

    it('S23: 닫히는 날의 오늘 현황은 닫힌다고 알리고 평소대로 내 오늘 칸을 보여 준다', async () => {
      installFakeApi(dayApi(studyDayStatus(), { ...memberStudy, closingDay: '2026-12-12' }));

      renderRoute(TODAY);

      expect(await screen.findByText(/12월 12일까지 하고 닫히는 스터디예요/)).toBeTruthy();
      expect(screen.getByRole('button', { name: '면제권 쓰기' })).toBeTruthy();
      expect(screen.getByRole('link', { name: '수동 인증하기' })).toBeTruthy();
    });

    it('S23: 닫히는 날 뒤에는(판정 전이라 아직 ACTIVE여도) 닫혔다고 알리고 면제권·수동 인증·공유를 숨긴다', async () => {
      installFakeApi(dayApi(studyDayStatus({ inSeason: false, members: [dayMember(me.id, me.githubLogin, { status: 'NOT_JUDGED' })] }), closed));

      renderRoute(TODAY);

      expect(await screen.findByText(/닫힌 스터디예요. 12월 11일까지의 풀이만 세요/)).toBeTruthy();
      expect(screen.queryByRole('region', { name: '내 오늘' })).toBeNull();
      expect(screen.queryByRole('link', { name: '수동 인증하기' })).toBeNull();
      expect(screen.queryByRole('button', { name: /공유|복사/ })).toBeNull();
      expect(screen.queryByText(/기수 밖의 날/)).toBeNull();
      expect(screen.getByRole('link', { name: '이의함' })).toBeTruthy();
    });

    it('S23: 닫힌 스터디에서도 닫히는 날까지의 그날 상세는 평소대로다', async () => {
      installFakeApi({
        ...dayApi(studyDayStatus(), { ...closed, status: 'CLOSED' }),
        'GET /api/studies/1/days/2026-12-11': studyDayStatus({ studyDay: '2026-12-11', today: false }),
      });

      renderRoute('/studies/1/days/2026-12-11');

      expect(await screen.findByText('그날 상세 · 12월 11일')).toBeTruthy();
      expect(screen.queryByText(/닫힌 스터디예요/)).toBeNull();
    });
  });
});
