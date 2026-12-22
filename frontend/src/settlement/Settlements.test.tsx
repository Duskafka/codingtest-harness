import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { Schemas } from '../api/client';
import { browser } from '../browser';
import type { KakaoSdk } from '../share/kakao';
import { installFakeApi, json, problem } from '../test/fakeApi';
import {
  ledger,
  me,
  MONEY_NOTICE,
  settlementChange,
  settlementMember,
  settlementPage,
  studyDetail,
  weeklySettlement,
  weeklyShareCard,
} from '../test/fixtures';
import { renderRoute } from '../test/render';

const PATH = '/studies/1/settlement';
const SETTLEMENTS = 'GET /api/studies/1/settlements';
const CARD = 'GET /api/studies/1/share-card';

const ownerStudy = studyDetail(1, '알고리즘 아침반', { memberCount: 2 });
const memberStudy = studyDetail(1, '알고리즘 아침반', { myRole: 'MEMBER', ownerUserId: 8, memberCount: 2 });

const first = weeklySettlement({
  members: [
    settlementMember(7, 'octo-member', { amountOwed: 2500, change: settlementChange({ owed: 2500, charged: 4000, paid: 1500 }) }),
    settlementMember(8, 'octo-friend', { amountOwed: 1000, change: settlementChange({ owed: 1000, charged: 1000 }) }),
  ],
});
const second = weeklySettlement({
  periodStart: '2026-12-14',
  periodEnd: '2026-12-20',
  createdAt: '2026-12-21T00:05:00Z',
  previousPeriodStart: '2026-12-07',
  members: [
    settlementMember(7, 'octo-member', {
      amountOwed: 1000,
      amountRefundable: 6000,
      change: settlementChange({ owed: -1500, refundable: 6000, charged: 5000, paid: 2500, deposited: 10_000 }),
    }),
    settlementMember(8, 'octo-friend', { active: false, amountOwed: -500, amountRefundable: -1000 }),
  ],
});

function settlementApi(
  weekly: Schemas['SettlementResponse'][],
  { detail = ownerStudy, season = [], extra = {} }: {
    detail?: Schemas['StudyDetailResponse'];
    season?: Schemas['SettlementResponse'][];
    extra?: Record<string, () => Response | Promise<Response>>;
  } = {},
) {
  return {
    'GET /api/me': me,
    'GET /api/studies/1': detail,
    'GET /api/studies/1/ledger': ledger(),
    [SETTLEMENTS]: (request: Request) =>
      new URL(request.url).searchParams.get('period') === 'SEASON'
        ? json(settlementPage(season, { period: 'SEASON' }))
        : json(settlementPage(weekly)),
    [CARD]: () => json(weeklyShareCard()),
    ...extra,
  };
}

async function section() {
  return within(await screen.findByRole('region', { name: '정산 내역' }));
}

afterEach(() => {
  vi.restoreAllMocks();
  vi.unstubAllEnvs();
});

describe('주간·기수 정산 (화면 11, S21)', () => {
  it('S21: 주간 정산을 최근 것부터 멤버의 잔액·변동과 함께 보여 준다. 음수도 그대로 보인다', async () => {
    const fake = installFakeApi(settlementApi([second, first]));

    renderRoute(PATH);

    const area = await section();
    const latest = within(await area.findByRole('list', { name: '12월 14일 ~ 12월 20일 정산' }));
    const [mine, left] = latest.getAllByRole('listitem');
    expect(mine?.textContent).toContain('octo-member');
    expect(mine?.textContent).toContain('낼 돈 1,000원');
    expect(mine?.textContent).toContain('돌려받을 돈 6,000원');
    expect(mine?.textContent).toContain(
      '지난 정산 뒤 낼 돈 -1,500원 · 돌려받을 돈 +6,000원 (벌금 5,000원 · 납부 2,500원 · 보증금 10,000원)',
    );
    expect(left?.textContent).toContain('낼 돈 -500원');
    expect(left?.textContent).toContain('500원 더 냈어요');
    expect(left?.textContent).toContain('1,000원 모자라요');
    expect(left?.textContent).toContain('나간 멤버');
    expect(left?.textContent).toContain('지난 정산 뒤 변동 없음');
    const headings = area.getAllByText(/~ 12월/).map((node) => node.textContent);
    expect(headings[0]).toContain('12월 14일 ~ 12월 20일');
    const request = fake.requests.find((sent) => new URL(sent.url).pathname === '/api/studies/1/settlements');
    expect(new URL(request?.url ?? 'http://x').searchParams.get('period')).toBe('WEEK');
  });

  it('S21: 첫 정산은 견줄 앞 정산이 없어 처음부터의 합이라고 말한다. 만든 때와, 이후 정정은 다음 주간 정산에 나온다는 안내가 있다 (5.11)', async () => {
    installFakeApi(settlementApi([first]));

    renderRoute(PATH);

    const area = await section();
    const [mine] = within(await area.findByRole('list', { name: '12월 7일 ~ 12월 13일 정산' })).getAllByRole('listitem');
    expect(mine?.textContent).toContain('처음부터 벌금 4,000원 · 납부 1,500원');
    expect(area.getByText(/12월 14일 오전 9:00에 만든 값/).textContent).toContain('다음 주간 정산에 나와요');
  });

  it('S21: 첫 정산의 합이 모두 0원이면 기록이 없다고 하지 않는다. 적었다가 되돌린 기록일 수 있다 (CodeRabbit 리뷰)', async () => {
    installFakeApi(settlementApi([weeklySettlement({ members: [settlementMember(7, 'octo-member')] })]));

    renderRoute(PATH);

    const list = within(await (await section()).findByRole('list', { name: '12월 7일 ~ 12월 13일 정산' }));
    expect(list.getByRole('listitem').textContent).toContain('처음부터 합계 0원');
    expect(list.getByRole('listitem').textContent).not.toContain('기록 없음');
  });

  it('S21: 기수 정산으로 바꾸면 확정된 기수의 금액을 보여 준다', async () => {
    const season = weeklySettlement({
      periodStart: '2026-12-07',
      periodEnd: '2027-01-03',
      seasonSeq: 1,
      members: [settlementMember(7, 'octo-member', { amountOwed: 3000, change: null })],
    });
    installFakeApi(settlementApi([first], { season: [season] }));
    renderRoute(PATH);

    const area = await section();
    fireEvent.change(area.getByLabelText('정산 종류'), { target: { value: 'SEASON' } });

    const list = within(await area.findByRole('list', { name: '1기 (12월 7일 ~ 1월 3일) 정산' }));
    expect(list.getByRole('listitem').textContent).toContain('낼 돈 3,000원');
    expect(list.getByRole('listitem').textContent).not.toContain('지난 정산 뒤');
    expect(area.queryByRole('button', { name: '공유 문구 복사' })).toBeNull();
  });

  it('S21: 정산이 없으면 언제 만들어지는지 알려 주고 공유 버튼을 두지 않는다', async () => {
    installFakeApi(settlementApi([]));

    renderRoute(PATH);

    const area = await section();
    expect(await area.findByText(/아직 주간 정산이 없어요/)).toBeTruthy();
    expect(area.queryByRole('button', { name: '공유 문구 복사' })).toBeNull();
    fireEvent.change(area.getByLabelText('정산 종류'), { target: { value: 'SEASON' } });
    expect(await area.findByText(/아직 확정된 기수 정산이 없어요/)).toBeTruthy();
  });

  it('S21: 정산을 불러오지 못하면 그 칸에만 알리고 잔액은 그대로 보인다', async () => {
    installFakeApi(settlementApi([], { extra: { [SETTLEMENTS]: () => problem(500, '잠시 뒤 다시 해 주세요.') } }));

    renderRoute(PATH);

    const area = await section();
    expect((await area.findByRole('alert')).textContent).toContain('잠시 뒤 다시 해 주세요.');
    expect(await screen.findByRole('region', { name: '잔액' })).toBeTruthy();
  });

  it('S21: 정산이 많으면 더 보기로 이어 받는다', async () => {
    installFakeApi({
      ...settlementApi([]),
      [SETTLEMENTS]: (request: Request) =>
        new URL(request.url).searchParams.get('page') === '1'
          ? json(settlementPage([first], { page: 1, totalPages: 2 }))
          : json(settlementPage([second], { page: 0, totalPages: 2 })),
    });
    renderRoute(PATH);

    const area = await section();
    fireEvent.click(await area.findByRole('button', { name: '정산 더 보기' }));

    expect(await area.findByText('12월 7일 ~ 12월 13일')).toBeTruthy();
    expect(area.getByText('12월 14일 ~ 12월 20일')).toBeTruthy();
    expect(area.queryByRole('button', { name: '정산 더 보기' })).toBeNull();
  });

  it('S21: 계정을 삭제한 사람은 원장처럼 이름 뒤에 번호를 붙여 구별한다', async () => {
    installFakeApi(
      settlementApi([
        weeklySettlement({ members: [settlementMember(9, 'deleted-user', { active: false, deleted: true })] }),
      ]),
    );

    renderRoute(PATH);

    expect(await (await section()).findByText('deleted-user #9')).toBeTruthy();
  });
});

describe('주간 정산 공유 (화면 11, S21 만들 것 5, 5.9)', () => {
  it('S21: 방장은 주간 정산 문구를 복사한다. weekly 카드의 text를 클립보드에 넣는다', async () => {
    const copy = vi.spyOn(browser, 'copyText').mockResolvedValue(true);
    const fake = installFakeApi(settlementApi([first]));
    renderRoute(PATH);

    fireEvent.click(await (await section()).findByRole('button', { name: '공유 문구 복사' }));

    expect(await screen.findByText('복사했어요. 카톡방에 붙여 넣어 주세요.')).toBeTruthy();
    expect(copy).toHaveBeenCalledWith(weeklyShareCard().text);
    const card = fake.requests.find((request) => new URL(request.url).pathname === '/api/studies/1/share-card');
    expect(new URL(card?.url ?? 'http://x').searchParams.get('type')).toBe('weekly');
  });

  it('S21: 카카오 키가 있으면 주간 카드를 카카오톡으로 보낸다. 안내 문구가 들어가고 버튼은 "정산 보기"다', async () => {
    vi.stubEnv('VITE_KAKAO_JAVASCRIPT_KEY', 'test-key');
    const sendDefault = vi.fn();
    const sdk: KakaoSdk = { init: vi.fn(), isInitialized: () => true, Share: { sendDefault } };
    vi.spyOn(browser, 'loadKakao').mockResolvedValue(sdk);
    installFakeApi(settlementApi([first]));
    renderRoute(PATH);

    const button = await (await section()).findByRole('button', { name: '카카오톡으로 공유' });
    await waitFor(() => {
      expect(button.hasAttribute('disabled')).toBe(false);
    });
    act(() => {
      fireEvent.click(button);
    });

    const card = weeklyShareCard();
    expect(sendDefault).toHaveBeenCalledWith({
      objectType: 'text',
      text: `${card.title}\n${card.summary}\n${MONEY_NOTICE}`,
      link: { webUrl: card.url, mobileWebUrl: card.url },
      buttonTitle: '정산 보기',
    });
  });

  it('S21: 방장이 아니거나 혼자 쓰기 스터디면 정산은 보이고 공유 버튼은 없다 (R15)', async () => {
    for (const detail of [memberStudy, studyDetail(1, '혼자 하는 반', { mode: 'SOLO' })]) {
      installFakeApi(settlementApi([first], { detail }));
      const { unmount } = renderRoute(PATH);

      const area = await section();
      expect(await area.findByText('12월 7일 ~ 12월 13일')).toBeTruthy();
      expect(area.queryByRole('button', { name: '공유 문구 복사' })).toBeNull();
      unmount();
    }
  });
});
