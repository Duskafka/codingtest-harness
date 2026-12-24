import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import type { Schemas } from '../api/client';
import { installFakeApi, json, problem } from '../test/fakeApi';
import { continuation, me, seasonSettlementMember, seasonSummary, studyDetail } from '../test/fixtures';
import { renderRoute } from '../test/render';

type Detail = Schemas['StudyDetailResponse'];
type Summary = Schemas['SeasonSummaryResponse'];

const PATH = '/studies/1/season';
const CONFIRM = 'POST /api/studies/1/seasons/next/confirm';
const SUMMARY = 'GET /api/studies/1/seasons/summary';

const member = studyDetail(1, '알고리즘 아침반', { myRole: 'MEMBER', ownerUserId: 8 });
const owner = studyDetail(1, '알고리즘 아침반');
const notSettled = () => problem(404, '아직 정산이 확정된 기수가 없어요.', 'SEASON_SUMMARY_NOT_FOUND');

/** 스터디 상세와 요약. 요약은 요청의 seq를 보고 답한다. */
function seasonApi(detail: Detail | (() => Response), summary: Summary | ((seq: string | null) => Response) = notSettled) {
  return {
    'GET /api/me': me,
    'GET /api/studies/1': typeof detail === 'function' ? detail : () => json(detail),
    [SUMMARY]: (request: Request) =>
      typeof summary === 'function' ? summary(new URL(request.url).searchParams.get('seq')) : json(summary),
  };
}

/** 답을 기억하는 서버. 답을 바꾸면 스터디 상세에 새 답이 담겨 온다. */
function questionApi(answer: Schemas['ContinuationResponse']['answer'] = null) {
  let detail: Detail = { ...member, continuation: continuation({ answer }) };
  return {
    ...seasonApi(() => json(detail)),
    [CONFIRM]: async (request: Request) => {
      const body = (await request.clone().json()) as Schemas['ConfirmNextSeasonRequest'];
      detail = { ...detail, continuation: continuation({ answer: body.answer }) };
      return json(detail);
    },
  };
}

function question() {
  return screen.findByRole('region', { name: '다음 기수 이어가기' });
}

function posted(requests: Request[]) {
  return Promise.all(requests.filter((request) => request.method === 'POST').map((request) => request.json() as Promise<unknown>));
}

describe('이어가기 (화면 14, R13·R14, S27)', () => {
  it('S27: 질문 기간에 이어가기라고 답하고 그만하기로 바꾼다. 보던 기수의 번호를 함께 보낸다', async () => {
    const { requests } = installFakeApi(questionApi());
    renderRoute(PATH);

    const card = within(await question());
    expect(card.getByText('1기는 1월 3일에 끝나요. 다음 기수도 이어갈까요?')).toBeTruthy();
    expect(card.getByText(/답하지 않으면 이어가요/)).toBeTruthy();
    expect(card.getByText(/1월 3일 24:00까지 몇 번이든 바꿀 수 있어요/)).toBeTruthy();
    const proceed = card.getByRole('button', { name: '이어가기' });
    const stop = card.getByRole('button', { name: '그만하기' });
    expect([proceed, stop].map((button) => button.getAttribute('aria-pressed'))).toEqual(['false', 'false']);

    fireEvent.click(proceed);

    await waitFor(() => {
      expect(proceed.getAttribute('aria-pressed')).toBe('true');
    });
    expect(card.getByRole('status').textContent).toContain('이어가기로 했어요');

    fireEvent.click(stop);

    await waitFor(() => {
      expect(stop.getAttribute('aria-pressed')).toBe('true');
    });
    expect(proceed.getAttribute('aria-pressed')).toBe('false');
    expect(card.getByRole('status').textContent).toContain('그만하기로 했어요. 1월 3일까지는 평소대로 풀이를 세고 판정해요.');
    expect(await posted(requests)).toEqual([
      { seasonSeq: 1, answer: 'CONTINUE' },
      { seasonSeq: 1, answer: 'STOP' },
    ]);
  });

  it('S27: 이미 그만하기로 했으면 그 답과, 나간 뒤에 달라지는 것을 보여 준다', async () => {
    installFakeApi(questionApi('STOP'));
    renderRoute(PATH);

    const card = within(await question());
    expect(card.getByRole('button', { name: '그만하기' }).getAttribute('aria-pressed')).toBe('true');
    expect(card.getByRole('status').textContent).toContain('나간 뒤에는 이 스터디의 현황과 정산을 볼 수 없고, 이의도 신청할 수 없어요.');
  });

  it.each([
    ['마지막 날이 끝나', 'CONTINUATION_CLOSED', member],
    ['방장이 닫기를 예약해', 'STUDY_CLOSING', { ...member, closingDay: '2027-01-02' }],
  ])('S27: 그새 %s 답할 수 없으면(409 %s) 질문이 사라져도 까닭은 남는다', async (_why, code, after) => {
    let detail: Detail = { ...member, continuation: continuation() };
    installFakeApi({
      ...seasonApi(() => json(detail)),
      [CONFIRM]: () => {
        detail = after;
        return problem(409, '지금은 답할 수 없어요.', code);
      },
    });
    renderRoute(PATH);
    fireEvent.click(within(await question()).getByRole('button', { name: '그만하기' }));

    expect((await screen.findByRole('alert')).textContent).toBe('지금은 답할 수 없어요.');
    await waitFor(() => {
      expect(screen.queryByRole('button', { name: '그만하기' })).toBeNull();
    });
    expect(screen.getByRole('alert').textContent).toBe('지금은 답할 수 없어요.');
  });

  it('S27: 질문 기간이 아니면 언제부터 답할 수 있는지 알린다', async () => {
    installFakeApi(seasonApi(member));
    renderRoute(PATH);

    const card = within(await question());
    expect(card.getByText(/기수가 끝나기 7일 전부터 여기서 다음 기수를 이어갈지 답할 수 있어요/)).toBeTruthy();
    expect(card.queryByRole('button')).toBeNull();
  });

  it('S27: 방장에게는 묻지 않고 그만하는 법(위임한 뒤 탈퇴, 닫기 예약)을 안내한다 (R13)', async () => {
    installFakeApi(seasonApi(owner));
    renderRoute(PATH);

    const card = within(await question());
    expect(card.getByText(/방장은 늘 다음 기수로 이어가요/).textContent).toContain(
      '다른 멤버에게 방장을 넘긴 뒤 나가거나, 스터디 닫기를 예약해 주세요.',
    );
    expect(card.getByRole('link', { name: '스터디 설정' }).getAttribute('href')).toBe('/studies/1/settings');
    expect(card.queryByRole('button')).toBeNull();
  });

  it('S27: 혼자 쓰기 스터디에는 닫기 예약만 안내한다. 넘길 사람이 없다 (R13, R15)', async () => {
    installFakeApi(seasonApi({ ...owner, mode: 'SOLO' }));
    renderRoute(PATH);

    const card = within(await question());
    expect(card.getByText(/혼자 쓰기 스터디는 늘 다음 기수로 이어가요/).textContent).not.toContain('넘긴');
    expect(card.getByRole('link', { name: '스터디 설정' })).toBeTruthy();
  });

  it('S27: 닫기를 예약한 스터디에는 다음 기수가 없어 이어가기 대신 닫힌다는 안내만 있다 (R14)', async () => {
    installFakeApi(seasonApi({ ...member, status: 'ACTIVE', closingDay: '2026-12-20' }));
    renderRoute(PATH);

    expect(await screen.findByText(/12월 20일까지 하고 닫히는 스터디예요/)).toBeTruthy();
    expect(screen.queryByRole('region', { name: '다음 기수 이어가기' })).toBeNull();
  });
});

describe('기수 요약 (화면 14, R13, 5.13, S27)', () => {
  it('S27: 완주율·총 풀이·스터디 최고 스트릭(이름 없이)·내 스트릭과 정산을 보여 준다', async () => {
    const { requests } = installFakeApi(
      seasonApi(
        member,
        seasonSummary({
          settlement: {
            createdAt: '2027-01-06T15:40:00Z',
            members: [
              seasonSettlementMember(8, 'octo-owner', { amountOwed: 1000 }),
              seasonSettlementMember(9, 'octo-left', { amountOwed: 2500, active: false }),
              seasonSettlementMember(12, 'deleted', { amountOwed: 0, active: false, deleted: true }),
            ],
          },
        }),
      ),
    );
    renderRoute(PATH);

    const summary = within(await screen.findByRole('region', { name: '1기 요약' }));
    expect(summary.getByText('12월 7일 ~ 1월 3일')).toBeTruthy();
    expect(summary.getByText('완주율').nextSibling?.textContent).toBe('67%3명 중 2명');
    expect(summary.getByText('총 풀이').nextSibling?.textContent).toBe('98개');
    expect(summary.getByText('스터디 가장 긴 스트릭').nextSibling?.textContent).toBe('21일');
    expect(summary.getByText('내 가장 긴 스트릭').nextSibling?.textContent).toBe('18일');
    const rows = within(summary.getByRole('list', { name: '1기 정산' })).getAllByRole('listitem');
    expect(rows.map((row) => row.textContent)).toEqual([
      'octo-owner낼 돈 1,000원',
      'octo-left나간 멤버낼 돈 2,500원',
      'deleted #12나간 멤버낼 돈 0원',
    ]);
    expect(summary.getByText(/1월 7일 오전 12:40에 확정한 값이에요/)).toBeTruthy();
    expect(summary.getByText(/서비스는 돈을 받거나 보내지 않아요/)).toBeTruthy();
    expect(requests.filter((request) => request.url.includes('/summary')).map((request) => new URL(request.url).search)).toEqual(['']);
    expect(screen.queryByRole('navigation', { name: '다른 기수' })).toBeNull();
  });

  it('S27: 알림의 ?seq=로 그 기수를 열고, 앞뒤 기수로 넘긴다', async () => {
    const first = seasonSummary({ nextSeq: 2 });
    const second = seasonSummary({ seq: 2, startDay: '2027-01-04', endDay: '2027-01-31', previousSeq: 1 });
    installFakeApi(seasonApi(member, (seq) => json(seq === '1' ? first : second)));
    renderRoute(`${PATH}?seq=1`);

    await screen.findByRole('region', { name: '1기 요약' });
    const nav = within(screen.getByRole('navigation', { name: '다른 기수' }));
    expect(nav.getAllByRole('link').map((link) => link.getAttribute('href'))).toEqual(['/studies/1/season?seq=2']);
    fireEvent.click(nav.getByRole('link', { name: '2기 →' }));

    await screen.findByRole('region', { name: '2기 요약' });
    fireEvent.click(screen.getByRole('link', { name: '← 1기' }));

    expect(await screen.findByRole('region', { name: '1기 요약' })).toBeTruthy();
  });

  it('S27: 그 기수에 없던 멤버는 내 스트릭이 없다. 정산을 남기지 않은 기수는 그렇다고 알린다 (5.11)', async () => {
    installFakeApi(seasonApi(member, seasonSummary({ myLongestStreak: null })));
    renderRoute(PATH);

    const summary = within(await screen.findByRole('region', { name: '1기 요약' }));
    expect(summary.getByText('내 가장 긴 스트릭').nextSibling?.textContent).toBe('기록 없음');
    expect(summary.getByText(/이 기수에는 남긴 정산이 없어요/)).toBeTruthy();
    expect(summary.queryByRole('list')).toBeNull();
  });

  it('S27: 확정된 기수가 없으면 언제 볼 수 있는지 알린다', async () => {
    installFakeApi(seasonApi(member));
    renderRoute(PATH);

    expect(await screen.findByText(/아직 요약할 기수가 없어요/)).toBeTruthy();
    expect(screen.queryByRole('alert')).toBeNull();
  });

  it('S27: 확정된 기수가 없다고 받아 둔 뒤 다시 받지 못하면, 지금은 다를 수 있다고 알리고 다시 받을 길을 준다 (CodeRabbit 리뷰)', async () => {
    let respond = notSettled;
    installFakeApi(seasonApi(member, () => respond()));
    const { queryClient } = renderRoute(PATH);
    await screen.findByText(/아직 요약할 기수가 없어요/);

    respond = () => problem(500, '서버 오류');
    await act(() => queryClient.invalidateQueries({ queryKey: ['studies'] }));

    const alert = within(await screen.findByRole('alert'));
    expect(alert.getByText(/기수 요약을 새로 불러오지 못했어요/)).toBeTruthy();
    expect(screen.getByText(/아직 요약할 기수가 없어요/)).toBeTruthy();

    respond = () => json(seasonSummary());
    fireEvent.click(alert.getByRole('button', { name: '다시 불러오기' }));

    expect(await screen.findByRole('region', { name: '1기 요약' })).toBeTruthy();
    expect(screen.queryByRole('alert')).toBeNull();
  });

  it.each(['99', 'first', '0'])('S27: 주소의 기수(seq=%s)에 요약이 없으면 최근 기수로 가는 길을 준다', async (seq) => {
    const { requests } = installFakeApi(
      seasonApi(member, (asked) => (asked === null ? json(seasonSummary()) : notSettled())),
    );
    renderRoute(`${PATH}?seq=${seq}`);

    expect(await screen.findByText(/그 기수의 요약이 없어요/)).toBeTruthy();
    expect(requests.some((request) => /seq=(first|0)$/.test(request.url))).toBe(false);
    fireEvent.click(screen.getByRole('link', { name: '가장 최근 기수 보기' }));

    expect(await screen.findByRole('region', { name: '1기 요약' })).toBeTruthy();
  });

  it('S27: 질문이 열려 있으면 요약보다 먼저, 아니면 요약 뒤에 이어가기를 둔다', async () => {
    installFakeApi(seasonApi({ ...member, continuation: continuation({ seasonSeq: 2 }) }, seasonSummary()));
    const { unmount } = renderRoute(PATH);
    await screen.findByRole('region', { name: '1기 요약' });
    const headings = () => screen.getAllByRole('heading', { level: 2 }).map((heading) => heading.textContent);
    expect(headings()).toEqual(['다음 기수 이어가기', '1기 요약']);
    unmount();

    installFakeApi(seasonApi(member, seasonSummary()));
    renderRoute(PATH);

    await screen.findByRole('region', { name: '1기 요약' });
    expect(headings()).toEqual(['1기 요약', '다음 기수 이어가기']);
  });

  it('S27: 요약을 불러오지 못해도 이어가기에는 답할 수 있다', async () => {
    installFakeApi({ ...questionApi(), [SUMMARY]: () => problem(500, '서버 오류') });
    renderRoute(PATH);

    expect((await screen.findByRole('alert')).textContent).toContain('서버 오류');
    expect(within(await question()).getByRole('button', { name: '이어가기' })).toBeTruthy();
  });

  it('T19: 멤버가 아니면 스터디를 찾지 못했다고만 알린다', async () => {
    installFakeApi({ ...seasonApi(() => problem(404, '스터디를 찾을 수 없어요.')), [SUMMARY]: () => problem(404, '스터디를 찾을 수 없어요.') });
    renderRoute(PATH);

    expect((await screen.findByRole('alert')).textContent).toContain('스터디를 찾지 못했어요');
    expect(screen.queryByText(/요약/, { selector: 'p' })).toBeNull();
  });
});
