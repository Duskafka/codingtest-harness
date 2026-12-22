import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import type { Schemas } from '../api/client';
import {
  ledger,
  ledgerBalance,
  ledgerEntry,
  ledgerSeason,
  ledgerSeasonBalance,
  me,
  studyDayStatus,
  studyDetail,
} from '../test/fixtures';
import { installFakeApi, json, loggedOut, problem } from '../test/fakeApi';
import { renderRoute } from '../test/render';

const PATH = '/studies/1/settlement';
const LEDGER = 'GET /api/studies/1/ledger';
const RECORD = 'POST /api/studies/1/ledger/entries';
const UUID = /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/;

const ownerStudy = studyDetail(1, '알고리즘 아침반', { memberCount: 2 });
const memberStudy = studyDetail(1, '알고리즘 아침반', { myRole: 'MEMBER', ownerUserId: 8, memberCount: 2 });

const balances = [
  ledgerBalance(7, 'octo-member', { amountOwed: 2000, seasons: [ledgerSeasonBalance(11, { charged: 3000, reversed: 1000, balance: 2000 })] }),
  ledgerBalance(8, 'octo-friend', { amountOwed: -500, seasons: [ledgerSeasonBalance(11, { charged: 1000, paid: 1500, balance: -500 })] }),
];
const payment = ledgerEntry(3, 8, 'octo-friend', {
  entryType: 'PAYMENT',
  amount: 1500,
  studyDay: null,
  memo: '계좌 확인',
  recordedBy: 'octo-member',
  createdAt: '2026-12-10T03:00:00Z',
});
const entries = [payment, ledgerEntry(2, 7, 'octo-member', { entryType: 'REVERSAL' }), ledgerEntry(1, 7, 'octo-member')];

function settlementApi(
  body: Schemas['LedgerResponse'] = ledger({ balances, entries }),
  detail: Schemas['StudyDetailResponse'] = ownerStudy,
  extra: Record<string, () => Response | Promise<Response>> = {},
) {
  return { 'GET /api/me': me, 'GET /api/studies/1': detail, [LEDGER]: body, ...extra };
}

function posts(requests: Request[]) {
  return requests.filter((request) => request.method === 'POST');
}

async function openForm() {
  return within(await screen.findByRole('region', { name: '주고받은 돈 기록' }));
}

function fill(form: { getByLabelText: (label: string) => HTMLElement }, values: Record<string, string>) {
  for (const [label, value] of Object.entries(values)) {
    fireEvent.change(form.getByLabelText(label), { target: { value } });
  }
}

describe('정산 (화면 11, /studies/{id}/settlement, 사람이 정함 2026-12-21)', () => {
  it('S20: 멤버마다의 낼 돈과 기수별 내역을 보여 준다. 더 내서 음수인 잔액도 그대로 보인다 (R12, 5.11)', async () => {
    installFakeApi(settlementApi());

    renderRoute(PATH);

    const section = within(await screen.findByRole('region', { name: '잔액' }));
    const [mine, friend] = section.getAllByRole('listitem');
    expect(mine?.textContent).toContain('octo-member');
    expect(mine?.textContent).toContain('낼 돈 2,000원');
    expect(mine?.textContent).toContain('1기 · 벌금 3,000원 · 되돌린 벌금 1,000원');
    expect(friend?.textContent).toContain('낼 돈 -500원');
    expect(friend?.textContent).toContain('500원 더 냈어요');
    expect(section.queryByText(/돌려받을 돈/)).toBeNull();
    expect(screen.getByRole('heading', { name: '알고리즘 아침반', level: 1 })).toBeTruthy();
    expect(screen.getByText(/서비스는 돈을 받거나 보내지 않아요/)).toBeTruthy();
  });

  it('S20: 벌금 기수와 보증금 기수가 섞이면 낼 돈과 돌려받을 돈을 따로 보여 준다 (사람이 정함 2026-12-21)', async () => {
    const mixed = ledgerBalance(7, 'octo-member', { amountOwed: 1000, amountRefundable: 9000 });
    const minus = ledgerBalance(8, 'octo-friend', { active: false, amountOwed: 0, amountRefundable: -3000 });
    installFakeApi(settlementApi(ledger({ balances: [mixed, minus] })));

    renderRoute(PATH);

    const section = within(await screen.findByRole('region', { name: '잔액' }));
    const [mine, left] = section.getAllByRole('listitem');
    expect(mine?.textContent).toContain('낼 돈 1,000원');
    expect(mine?.textContent).toContain('돌려받을 돈 9,000원');
    expect(left?.textContent).toContain('돌려받을 돈 -3,000원');
    // 환급을 너무 많이 한 때도 음수라 벌금 탓이라고 하지 않는다 (CodeRabbit PR #115)
    expect(left?.textContent).toContain('3,000원 모자라요');
    expect(left?.textContent).not.toContain('벌금이 보증금보다');
    expect(left?.textContent).toContain('나간 멤버');
  });

  it('S20: 원장 줄마다 종류·금액·날짜·메모·기록한 사람을 보여 준다', async () => {
    installFakeApi(settlementApi());

    renderRoute(PATH);

    const list = within(await screen.findByRole('list', { name: '원장 기록' }));
    const [paid, reversed, charged] = list.getAllByRole('listitem');
    expect(paid?.textContent).toContain('octo-friend · 납부');
    expect(paid?.textContent).toContain('1,500원');
    expect(paid?.textContent).toContain('계좌 확인');
    expect(paid?.textContent).toContain('octo-member 기록');
    expect(reversed?.textContent).toContain('octo-member · 벌금 되돌림');
    expect(charged?.textContent).toContain('octo-member · 벌금');
    expect(charged?.textContent).toContain('12월 8일 판정');
  });

  it('S20: 방장이 납부를 기록하면 Idempotency-Key와 함께 보내고, 원장을 다시 불러온다', async () => {
    const fake = installFakeApi(settlementApi(undefined, ownerStudy, { [RECORD]: () => json(payment, 201) }));
    renderRoute(PATH);

    const form = await openForm();
    fill(form, { 멤버: '8', '금액 (원)': '1,500', '메모 (선택)': ' 계좌 확인 ' });
    fireEvent.click(form.getByRole('button', { name: '기록하기' }));

    expect((await form.findByRole('status')).textContent).toContain('octo-friend · 납부 1,500원을 기록했어요.');
    const [request] = posts(fake.requests);
    expect(request?.headers.get('Idempotency-Key')).toMatch(UUID);
    expect(await request?.json()).toEqual({ userId: 8, seasonId: 11, entryType: 'PAYMENT', amount: 1500, memo: '계좌 확인' });
    await waitFor(() => {
      expect(fake.requests.filter((sent) => new URL(sent.url).pathname === '/api/studies/1/ledger')).toHaveLength(2);
    });
    expect(form.getByLabelText<HTMLInputElement>('금액 (원)').value).toBe('');
  });

  it('S20: 전송에 실패해 같은 내용을 다시 보내면 같은 키를 쓰고, 내용을 바꾸거나 새로 기록하면 새 키를 쓴다 (5.11 두 번 눌림)', async () => {
    let attempt = 0;
    const fake = installFakeApi(
      settlementApi(undefined, ownerStudy, {
        [RECORD]: () => {
          attempt += 1;
          if (attempt <= 2) {
            throw new TypeError('Failed to fetch');
          }
          return json(payment, attempt === 3 ? 200 : 201);
        },
      }),
    );
    renderRoute(PATH);
    const form = await openForm();
    const send = () => {
      fireEvent.click(form.getByRole('button', { name: '기록하기' }));
    };

    fill(form, { 멤버: '8', '금액 (원)': '1500' });
    send();
    expect((await form.findByRole('alert')).textContent).toContain('같은 내용이면 두 번 기록되지 않아요');
    fill(form, { '금액 (원)': '1600' });
    send();
    await waitFor(() => {
      expect(posts(fake.requests)).toHaveLength(2);
    });
    await form.findByRole('alert');
    fill(form, { '금액 (원)': '1500' });
    send();
    await form.findByRole('status');
    fill(form, { '금액 (원)': '1500' });
    send();
    await waitFor(() => {
      expect(posts(fake.requests)).toHaveLength(4);
    });

    const [first, changed, retried, again] = posts(fake.requests).map((request) => request.headers.get('Idempotency-Key'));
    expect(changed).not.toBe(first);
    expect(retried).toBe(first);
    expect(again).not.toBe(first);
  });

  it('S20: 서버가 이미 기록한 줄이라고 답하면(200) 새로 기록했다고 하지 않고, 다음에는 새 키로 보낸다 (5.11 두 번 눌림)', async () => {
    let attempt = 0;
    const fake = installFakeApi(
      settlementApi(undefined, ownerStudy, {
        [RECORD]: () => {
          attempt += 1;
          if (attempt === 1) {
            throw new TypeError('Failed to fetch');
          }
          return json(payment, attempt === 2 ? 200 : 201);
        },
      }),
    );
    renderRoute(PATH);
    const form = await openForm();
    const send = () => {
      fill(form, { 멤버: '8', '금액 (원)': '1500' });
      fireEvent.click(form.getByRole('button', { name: '기록하기' }));
    };

    send();
    await form.findByRole('alert');
    send();
    const replayed = (await form.findByRole('status')).textContent;
    expect(replayed).toContain('이미 기록돼 있어요');
    expect(replayed).toContain('새로 주고받은 돈이면');
    expect(replayed).not.toContain('기록했어요');

    send();
    await waitFor(() => {
      expect(form.getByRole('status').textContent).toContain('기록했어요');
    });
    const keys = posts(fake.requests).map((request) => request.headers.get('Idempotency-Key'));
    expect(keys[1]).toBe(keys[0]);
    expect(keys[2]).not.toBe(keys[0]);
  });

  it.each([
    ['', '금액을 1원 이상의 정수로'],
    ['0', '금액을 1원 이상의 정수로'],
    ['-1000', '금액을 1원 이상의 정수로'],
    ['1000.5', '금액을 1원 이상의 정수로'],
    ['10000001', '10,000,000원까지'],
  ])('S20: 금액 "%s"은 보내지 않고 알린다', async (amount, message) => {
    const fake = installFakeApi(settlementApi());
    renderRoute(PATH);
    const form = await openForm();

    fill(form, { 멤버: '8', '금액 (원)': amount });
    fireEvent.click(form.getByRole('button', { name: '기록하기' }));

    expect(form.getByRole('alert').textContent).toContain(message);
    expect(posts(fake.requests)).toHaveLength(0);
  });

  it('S20: 보증금 방식 기수를 고르면 보증금 받음·환급을, 벌금 방식 기수를 고르면 납부를 기록한다. 시작 전·벌금 없는 기수는 고를 수 없다', async () => {
    const seasons = [
      ledgerSeason(11, 1),
      ledgerSeason(12, 2, { penaltyType: 'DEPOSIT_REFUND' }),
      ledgerSeason(13, 3, { penaltyType: 'NONE' }),
      ledgerSeason(14, 4, { started: false }),
    ];
    const fake = installFakeApi(
      settlementApi({ ...ledger({ seasons, balances }), currentSeasonId: 12 }, ownerStudy, { [RECORD]: () => json(payment, 201) }),
    );
    renderRoute(PATH);
    const form = await openForm();

    const season = form.getByLabelText<HTMLSelectElement>('기수');
    expect(season.value).toBe('12');
    expect([...season.options].map((option) => option.value)).toEqual(['11', '12']);
    fireEvent.click(form.getByRole('radio', { name: '환급함' }));
    fill(form, { 멤버: '7', '금액 (원)': '3000' });
    fireEvent.click(form.getByRole('button', { name: '기록하기' }));
    await form.findByRole('status');
    expect(await posts(fake.requests)[0]?.json()).toEqual({ userId: 7, seasonId: 12, entryType: 'REFUND', amount: 3000 });

    fill(form, { 기수: '11' });
    expect(form.queryByRole('radio')).toBeNull();
    fill(form, { 멤버: '7', '금액 (원)': '4000' });
    fireEvent.click(form.getByRole('button', { name: '기록하기' }));
    await waitFor(() => {
      expect(posts(fake.requests)).toHaveLength(2);
    });
    expect(await posts(fake.requests)[1]?.json()).toMatchObject({ seasonId: 11, entryType: 'PAYMENT' });
  });

  it('S20: 잘못 적은 줄은 메모를 적어 반대 금액으로 바로잡는다. 벌금 줄에는 바로잡기가 없다 (사람이 정함 2026-12-21)', async () => {
    const fake = installFakeApi(settlementApi(undefined, ownerStudy, { [RECORD]: () => json({ ...payment, amount: -1500 }, 201) }));
    renderRoute(PATH);
    const list = within(await screen.findByRole('list', { name: '원장 기록' }));

    fireEvent.click(list.getByRole('button', { name: '바로잡기' }));
    fireEvent.click(list.getByRole('button', { name: '-1,500원 기록하기' }));
    expect(list.getByRole('alert').textContent).toContain('이유를 적어 주세요');
    expect(posts(fake.requests)).toHaveLength(0);

    fireEvent.change(list.getByLabelText('바로잡는 이유'), { target: { value: '금액을 잘못 적음' } });
    fireEvent.click(list.getByRole('button', { name: '-1,500원 기록하기' }));

    await waitFor(() => {
      expect(list.queryByLabelText('바로잡는 이유')).toBeNull();
    });
    const [request] = posts(fake.requests);
    expect(request?.headers.get('Idempotency-Key')).toMatch(UUID);
    expect(await request?.json()).toEqual({
      userId: 8,
      seasonId: 11,
      entryType: 'PAYMENT',
      amount: -1500,
      memo: '금액을 잘못 적음',
    });
  });

  it('S20: 방장이 아닌 멤버는 잔액과 기록을 모두 보지만 기록하거나 바로잡을 수 없다', async () => {
    installFakeApi(settlementApi(undefined, memberStudy));

    renderRoute(PATH);

    const list = within(await screen.findByRole('list', { name: '원장 기록' }));
    expect(list.getByText('계좌 확인')).toBeTruthy();
    expect(screen.getByRole('region', { name: '잔액' }).textContent).toContain('octo-friend');
    expect(screen.queryByRole('region', { name: '주고받은 돈 기록' })).toBeNull();
    expect(screen.queryByRole('button', { name: '바로잡기' })).toBeNull();
  });

  it('S20: 서버가 거절하면 그 이유를 보여 준다', async () => {
    installFakeApi(
      settlementApi(undefined, ownerStudy, {
        [RECORD]: () => problem(409, '이 기수의 벌금 방식에는 맞지 않는 기록이에요.', 'PENALTY_TYPE_MISMATCH'),
      }),
    );
    renderRoute(PATH);
    const form = await openForm();

    fill(form, { 멤버: '8', '금액 (원)': '1000' });
    fireEvent.click(form.getByRole('button', { name: '기록하기' }));

    expect((await form.findByRole('alert')).textContent).toBe('이 기수의 벌금 방식에는 맞지 않는 기록이에요.');
  });

  it('S20: 벌금 방식이 없는 스터디면 금액 대신 안내를 보여 주고 기록 폼을 두지 않는다', async () => {
    const free = ledger({
      seasons: [ledgerSeason(11, 1, { penaltyType: 'NONE' })],
      balances: [ledgerBalance(7, 'octo-member', { amountOwed: null })],
    });
    installFakeApi(settlementApi(free));

    renderRoute(PATH);

    expect(await screen.findByText(/벌금 방식이 있는 기수가 아직 없어요/)).toBeTruthy();
    expect(screen.queryByText(/낼 돈/)).toBeNull();
    expect(screen.queryByRole('region', { name: '주고받은 돈 기록' })).toBeNull();
    expect(screen.getByText('아직 원장 기록이 없어요.')).toBeTruthy();
  });

  it('S20: 멤버를 고르면 그 사람의 기록만 부르고, 잔액은 모두 그대로 보인다', async () => {
    const fake = installFakeApi({
      ...settlementApi(),
      [LEDGER]: (request: Request) =>
        new URL(request.url).searchParams.get('userId') === '8'
          ? json(ledger({ balances: balances.slice(1), entries: [payment] }))
          : json(ledger({ balances, entries })),
    });
    renderRoute(PATH);

    fireEvent.change(await screen.findByLabelText('누구의 기록'), { target: { value: '8' } });

    await waitFor(() => {
      expect(within(screen.getByRole('list', { name: '원장 기록' })).getAllByRole('listitem')).toHaveLength(1);
    });
    expect(within(screen.getByRole('region', { name: '잔액' })).getAllByRole('listitem')).toHaveLength(2);
    expect(fake.requests.some((request) => new URL(request.url).searchParams.get('userId') === '8')).toBe(true);
  });

  it('S20: 답을 못 받은 바로잡기는 목록을 거르느라 줄이 사라졌다 돌아와도 같은 키로 다시 보낸다. 다른 줄은 이유가 같아도 새 키다', async () => {
    const twin = { ...payment, id: 5 };
    let attempt = 0;
    const fake = installFakeApi({
      ...settlementApi(undefined, ownerStudy, {
        [RECORD]: () => {
          attempt += 1;
          if (attempt === 1) {
            throw new TypeError('Failed to fetch');
          }
          return json(payment, attempt === 2 ? 200 : 201);
        },
      }),
      [LEDGER]: (request: Request) =>
        new URL(request.url).searchParams.get('userId') === '7'
          ? json(ledger({ balances, entries: [ledgerEntry(1, 7, 'octo-member')] }))
          : json(ledger({ balances, entries: [twin, payment] })),
    });
    renderRoute(PATH);
    const rows = async (count: number) => {
      await waitFor(() => {
        expect(within(screen.getByRole('list', { name: '원장 기록' })).getAllByRole('listitem')).toHaveLength(count);
      });
      return within(screen.getByRole('list', { name: '원장 기록' })).getAllByRole('listitem');
    };
    const correct = async (index: number) => {
      const item = (await rows(2)).at(index);
      if (item === undefined) {
        throw new Error(`원장 줄이 없어요: ${String(index)}`);
      }
      const row = within(item);
      fireEvent.click(row.getByRole('button', { name: '바로잡기' }));
      fireEvent.change(row.getByLabelText('바로잡는 이유'), { target: { value: '두 번 적음' } });
      fireEvent.click(row.getByRole('button', { name: '-1,500원 기록하기' }));
      return row;
    };

    await screen.findByRole('list', { name: '원장 기록' });
    await (await correct(1)).findByRole('alert');
    fireEvent.change(screen.getByLabelText('누구의 기록'), { target: { value: '7' } });
    await rows(1);
    fireEvent.change(screen.getByLabelText('누구의 기록'), { target: { value: '' } });
    await correct(1);
    await waitFor(() => {
      expect(posts(fake.requests)).toHaveLength(2);
    });
    await correct(0);
    await waitFor(() => {
      expect(posts(fake.requests)).toHaveLength(3);
    });

    const [lost, retried, other] = posts(fake.requests).map((request) => request.headers.get('Idempotency-Key'));
    expect(retried).toBe(lost);
    expect(other).not.toBe(lost);
  });

  it('S20: 화면을 옮긴 사이 늦게 온 앞 요청의 답은, 같은 내용으로 새로 보낸 요청의 키를 지우지 않는다 (CodeRabbit 2차)', async () => {
    const answers: { resolve: (response: Response) => void; reject: (error: Error) => void }[] = [];
    const fake = installFakeApi(
      settlementApi(undefined, ownerStudy, {
        [RECORD]: () =>
          new Promise<Response>((resolve, reject) => {
            answers.push({ resolve, reject });
          }),
      }),
    );
    const { router } = renderRoute(PATH);
    const send = async (count: number) => {
      const form = await openForm();
      fill(form, { 멤버: '8', '금액 (원)': '1500' });
      fireEvent.click(form.getByRole('button', { name: '기록하기' }));
      await waitFor(() => {
        expect(answers).toHaveLength(count);
      });
      return form;
    };

    await send(1);
    await act(() => router.navigate('/studies/1'));
    expect(screen.queryByRole('region', { name: '주고받은 돈 기록' })).toBeNull();
    await act(() => router.navigate(PATH));
    const form = await send(2);
    answers[1]?.resolve(json(payment, 200));
    await form.findByRole('status');

    await send(3);
    await act(async () => {
      answers[0]?.resolve(json(payment, 201));
      await new Promise((resolve) => setTimeout(resolve, 0));
    });
    answers[2]?.reject(new TypeError('Failed to fetch'));
    await form.findByRole('alert');
    await send(4);

    const [late, retried, next, nextRetried] = posts(fake.requests).map((request) => request.headers.get('Idempotency-Key'));
    expect(retried).toBe(late);
    expect(next).not.toBe(late);
    expect(nextRetried).toBe(next);
  });

  it('S20: 같은 키로 보낸 앞 요청이 먼저 성공해도, 뒤 요청의 답을 못 받으면 같은 키로 다시 보낸다 (CodeRabbit 3차)', async () => {
    const answers: { resolve: (response: Response) => void; reject: (error: Error) => void }[] = [];
    const fake = installFakeApi(
      settlementApi(undefined, ownerStudy, {
        [RECORD]: () =>
          new Promise<Response>((resolve, reject) => {
            answers.push({ resolve, reject });
          }),
      }),
    );
    const { router } = renderRoute(PATH);
    const send = async (count: number) => {
      const form = await openForm();
      fill(form, { 멤버: '8', '금액 (원)': '1500' });
      fireEvent.click(form.getByRole('button', { name: '기록하기' }));
      await waitFor(() => {
        expect(answers).toHaveLength(count);
      });
      return form;
    };

    await send(1);
    await act(() => router.navigate('/studies/1'));
    await act(() => router.navigate(PATH));
    const form = await send(2);
    await act(async () => {
      answers[0]?.resolve(json(payment, 201));
      await new Promise((resolve) => setTimeout(resolve, 0));
    });
    answers[1]?.reject(new TypeError('Failed to fetch'));
    await form.findByRole('alert');
    await send(3);
    answers[2]?.resolve(json(payment, 200));
    expect((await form.findByRole('status')).textContent).toContain('이미 기록돼 있어요');
    await send(4);

    const [first, second, retried, next] = posts(fake.requests).map((request) => request.headers.get('Idempotency-Key'));
    expect(second).toBe(first);
    expect(retried).toBe(first);
    expect(next).not.toBe(first);
  });

  it('S20: 이미 다른 내용으로 기록된 키라고 거절되면(409) 이유를 보여 주고 원장을 다시 불러온다. 다시 눌러도 같은 키라 줄이 늘지 않는다', async () => {
    // 답을 못 받은 사이 당사자가 계정을 삭제해 메모가 지워지면, 이미 기록된 줄인데도 서버가 내용이 다르다고 본다
    let recorded = false;
    const fake = installFakeApi({
      ...settlementApi(undefined, ownerStudy, {
        [RECORD]: () => {
          recorded = true;
          return problem(409, '이 요청은 이미 다른 내용으로 기록돼 있어요.', 'IDEMPOTENCY_KEY_REUSED');
        },
      }),
      [LEDGER]: () => json(ledger({ balances, entries: recorded ? [{ ...payment, id: 77, memo: '새로 보이는 줄' }] : [] })),
    });
    renderRoute(PATH);
    const form = await openForm();
    fill(form, { 멤버: '8', '금액 (원)': '1500' });
    fireEvent.click(form.getByRole('button', { name: '기록하기' }));

    expect((await form.findByRole('alert')).textContent).toContain('이미 다른 내용으로 기록돼 있어요');
    expect(await screen.findByText('새로 보이는 줄')).toBeTruthy();
    fireEvent.click(form.getByRole('button', { name: '기록하기' }));
    await waitFor(() => {
      expect(posts(fake.requests)).toHaveLength(2);
    });

    const [first, second] = posts(fake.requests).map((request) => request.headers.get('Idempotency-Key'));
    expect(second).toBe(first);
  });

  it('S20: 계정을 삭제한 당사자는 잔액·선택 목록·원장 줄·완료 문구에서 번호를 붙여 구별하고, 메모를 적는 곳마다 개인정보를 적지 말라고 알린다. 나가기만 한 멤버는 그대로다 (사람이 정함 2026-12-22)', async () => {
    const gone = '탈퇴한 사용자';
    const warning = '계정을 삭제한 사람이에요. 이름 같은 개인정보는 적지 마세요.';
    const paid = { ...payment, userId: 42, login: gone };
    const body = ledger({
      balances: [
        ledgerBalance(42, gone, { active: false, deleted: true }),
        ledgerBalance(43, gone, { active: false, deleted: true }),
        ledgerBalance(8, 'octo-friend', { active: false }),
      ],
      formerMembers: [
        { userId: 44, login: gone, deleted: true },
        { userId: 9, login: 'octo-left', deleted: false },
      ],
      entries: [
        { ...paid, id: 21 },
        { ...paid, id: 22, userId: 43 },
        { ...payment, id: 23 },
      ],
    });
    installFakeApi(settlementApi(body, ownerStudy, { [RECORD]: () => json({ ...paid, id: 24, amount: 700 }, 201) }));
    renderRoute(PATH);
    const form = await openForm();

    const names = within(screen.getByRole('region', { name: '잔액' }))
      .getAllByRole('listitem')
      .map((item) => item.querySelector('.member-login')?.textContent);
    expect(names).toEqual(['탈퇴한 사용자 #42', '탈퇴한 사용자 #43', 'octo-friend']);
    const optionsOf = (label: string) =>
      [...screen.getByLabelText<HTMLSelectElement>(label).options].slice(1).map((option) => option.textContent);
    const inLedger = ['탈퇴한 사용자 #42 (나간 멤버)', '탈퇴한 사용자 #43 (나간 멤버)', 'octo-friend (나간 멤버)'];
    expect(optionsOf('멤버')).toEqual([...inLedger, '탈퇴한 사용자 #44 (나간 멤버)', 'octo-left (나간 멤버)']);
    expect(optionsOf('누구의 기록')).toEqual(inLedger);
    const rows = within(screen.getByRole('list', { name: '원장 기록' })).getAllByRole('listitem');
    expect(rows.map((row) => row.querySelector('.commit-title')?.textContent)).toEqual([
      '탈퇴한 사용자 #42 · 납부',
      '탈퇴한 사용자 #43 · 납부',
      'octo-friend · 납부',
    ]);

    expect(screen.queryByText(warning)).toBeNull();
    for (const [userId, shown] of [['9', false], ['44', true], ['8', false], ['42', true]] as const) {
      fill(form, { 멤버: userId });
      expect(form.queryByText(warning) !== null).toBe(shown);
    }
    fill(form, { '금액 (원)': '700' });
    fireEvent.click(form.getByRole('button', { name: '기록하기' }));
    expect((await form.findByRole('status')).textContent).toContain('탈퇴한 사용자 #42 · 납부 700원을 기록했어요');

    for (const [index, shown] of [[1, true], [2, false]] as const) {
      const item = rows.at(index);
      if (item === undefined) {
        throw new Error(`원장 줄이 없어요: ${String(index)}`);
      }
      fireEvent.click(within(item).getByRole('button', { name: '바로잡기' }));
      expect(within(item).queryByText(warning) !== null).toBe(shown);
    }
  });

  it('S20: 원장을 연 뒤 계정을 삭제한 사람으로 거르면, 거른 답에만 있는 삭제 여부로도 번호와 주의 문구를 보여 준다 (CodeRabbit 2차)', async () => {
    const gone = '탈퇴한 사용자';
    installFakeApi({
      ...settlementApi(),
      [LEDGER]: (request: Request) =>
        new URL(request.url).searchParams.get('userId') === '8'
          ? json(
              ledger({
                balances: [ledgerBalance(8, gone, { active: false, deleted: true })],
                entries: [{ ...payment, login: gone, memo: null }],
              }),
            )
          : json(ledger({ balances, entries })),
    });
    renderRoute(PATH);
    await screen.findByRole('list', { name: '원장 기록' });

    fireEvent.change(screen.getByLabelText('누구의 기록'), { target: { value: '8' } });

    const title = await screen.findByText('탈퇴한 사용자 #8 · 납부');
    const row = title.closest('li');
    if (row === null) {
      throw new Error('원장 줄이 없어요');
    }
    fireEvent.click(within(row).getByRole('button', { name: '바로잡기' }));
    expect(within(row).getByText('계정을 삭제한 사람이에요. 이름 같은 개인정보는 적지 마세요.')).toBeTruthy();
  });

  it('S20: 원장 줄이 없는 나간 멤버도 방장이 골라 기록할 수 있다. 잔액에는 보이지 않는다', async () => {
    const fake = installFakeApi(
      settlementApi(ledger({ balances, entries, formerMembers: [{ userId: 9, login: 'octo-left', deleted: false }] }), ownerStudy, {
        [RECORD]: () => json({ ...payment, userId: 9, login: 'octo-left' }, 201),
      }),
    );
    renderRoute(PATH);
    const form = await openForm();
    expect(form.getByRole('option', { name: 'octo-left (나간 멤버)' })).toBeTruthy();
    expect(screen.getByRole('region', { name: '잔액' }).textContent).not.toContain('octo-left');

    fill(form, { 멤버: '9', '금액 (원)': '1500' });
    fireEvent.click(form.getByRole('button', { name: '기록하기' }));
    await form.findByRole('status');
    expect(await posts(fake.requests)[0]?.json()).toMatchObject({ userId: 9, amount: 1500 });
  });

  it('S20: 한 사람의 기록만 볼 때 그 목록을 새로 불러오지 못하면 알리고 다시 불러올 수 있다', async () => {
    let filtered = 0;
    installFakeApi({
      ...settlementApi(undefined, ownerStudy, { [RECORD]: () => json(payment, 201) }),
      [LEDGER]: (request: Request) => {
        if (new URL(request.url).searchParams.get('userId') !== '8') {
          return json(ledger({ balances, entries }));
        }
        filtered += 1;
        return filtered === 2 ? problem(400, '잠깐 실패') : json(ledger({ balances, entries: [payment] }));
      },
    });
    renderRoute(PATH);
    const form = await openForm();
    fireEvent.change(screen.getByLabelText('누구의 기록'), { target: { value: '8' } });
    await waitFor(() => {
      expect(filtered).toBe(1);
    });
    const list = within(screen.getByRole('region', { name: '원장 기록' }));
    await list.findByRole('list');
    expect(list.queryByText(/새로 불러오지 못했어요/)).toBeNull();

    fill(form, { 멤버: '8', '금액 (원)': '1500' });
    fireEvent.click(form.getByRole('button', { name: '기록하기' }));

    expect(await list.findByText(/이 목록을 새로 불러오지 못했어요/)).toBeTruthy();
    fireEvent.click(list.getByRole('button', { name: /다시/ }));
    await waitFor(() => {
      expect(list.queryByText(/이 목록을 새로 불러오지 못했어요/)).toBeNull();
    });
  });

  it('S20: 기록이 더 있으면 더 보기로 다음 페이지를 잇는다. 그사이 줄이 밀려 겹친 것은 한 번만 보인다', async () => {
    const older = ledgerEntry(4, 8, 'octo-friend', { memo: '둘째 쪽' });
    installFakeApi({
      ...settlementApi(),
      [LEDGER]: (request: Request) =>
        new URL(request.url).searchParams.get('page') === '1'
          ? json(ledger({ balances, entries: [ledgerEntry(1, 7, 'octo-member'), older], page: 1, totalPages: 2 }))
          : json(ledger({ balances, entries, totalPages: 2 })),
    });
    renderRoute(PATH);

    fireEvent.click(await screen.findByRole('button', { name: '더 보기' }));

    expect(await screen.findByText('둘째 쪽')).toBeTruthy();
    expect(within(screen.getByRole('list', { name: '원장 기록' })).getAllByRole('listitem')).toHaveLength(4);
    expect(screen.queryByRole('button', { name: '더 보기' })).toBeNull();
  });

  it('S20: 멤버가 아니면 스터디를 찾지 못했다고, 원장을 불러오지 못하면 그렇다고 알린다', async () => {
    installFakeApi({ 'GET /api/me': me, 'GET /api/studies/1': () => problem(404, '스터디를 찾을 수 없어요.') });
    const { unmount } = renderRoute(PATH);
    expect(await screen.findByText(/스터디를 찾지 못했어요/)).toBeTruthy();
    unmount();

    installFakeApi({ ...settlementApi(), [LEDGER]: () => new Response(null, { status: 500 }) });
    renderRoute(PATH);
    expect(await screen.findByText(/원장을 불러오지 못했어요/)).toBeTruthy();
  });

  it('S20: 로그인하지 않으면 로그인을 안내한다', async () => {
    installFakeApi({ 'GET /api/me': loggedOut });

    renderRoute(PATH);

    expect(await screen.findByRole('heading', { name: '정산' })).toBeTruthy();
  });

  it.each(['/studies/1', '/studies/1/today'])('S20: %s 화면에 정산 링크가 있다 (사람이 정함 2026-12-21)', async (path) => {
    installFakeApi({
      ...settlementApi(undefined, memberStudy),
      'GET /api/studies/1/today': studyDayStatus(),
    });

    renderRoute(path);

    expect((await screen.findByRole('link', { name: '정산' })).getAttribute('href')).toBe('/studies/1/settlement');
  });
});
