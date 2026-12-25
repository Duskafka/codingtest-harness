import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { me } from '../test/fixtures';
import { installFakeApi, json, problem } from '../test/fakeApi';
import { installFakePush, VAPID_PUBLIC_KEY } from '../test/fakePush';
import { renderRoute } from '../test/render';

const STATUS = '/api/me/discord-link';
const CODE = '/api/me/discord-link/code';

const NOT_LINKED = { available: true, linkedAt: null };
const LINKED = { available: true, linkedAt: '2026-12-25T06:05:00Z' };
const ISSUED = { code: 'ABCD-2345', expiresAt: '2026-12-25T06:10:00Z' };

type Route = Parameters<typeof installFakeApi>[0][string];

const NO_DEVICES = { content: [], page: { size: 50, number: 0, totalElements: 0, totalPages: 1 } };

/** 화면 10이 여는 요청 가운데 디스코드가 아닌 것. */
const pageApi = {
  'GET /api/me': me,
  'GET /api/push/vapid-public-key': { publicKey: VAPID_PUBLIC_KEY },
  'GET /api/me/push-subscriptions': NO_DEVICES,
  'GET /api/me/notification-settings': { secondReminderMinutes: null, quietHours: null },
} satisfies Record<string, Route>;

function open(routes: Record<string, Route>) {
  installFakePush({ permission: 'default' });
  const fake = installFakeApi({ ...pageApi, ...routes });
  return { ...fake, ...renderRoute('/notifications') };
}

/** '디스코드 명령' 칸. */
async function discordSection() {
  return within(await screen.findByRole('region', { name: '디스코드 명령' }));
}

type Section = Awaited<ReturnType<typeof discordSection>>;

function issueButton(section: Section) {
  return section.findByRole<HTMLButtonElement>('button', { name: '연결 코드 받기' });
}

/** 코드를 받는다. 받은 코드를 보여 주는 입력칸을 돌려준다. */
async function receiveCode(section: Section) {
  fireEvent.click(await issueButton(section));
  return section.findByLabelText<HTMLInputElement>('연결 코드');
}

function calls(requests: Request[], method: string, path: string): Request[] {
  return requests.filter((request) => request.method === method && new URL(request.url).pathname === path);
}

function stubClipboard(writeText: ((text: string) => Promise<void>) | undefined) {
  const value = writeText === undefined ? undefined : { writeText };
  Object.defineProperty(navigator, 'clipboard', { value, configurable: true });
}

afterEach(() => {
  stubClipboard(undefined);
});

describe('디스코드 명령: 계정 연결 (화면 10, S30)', () => {
  it('S30: 연결 코드 받기를 누르면 코드와 디스코드에 입력할 명령, 언제까지 쓸 수 있는지를 보여 준다 (5.15)', async () => {
    document.cookie = 'XSRF-TOKEN=tok-discord; path=/';
    const { requests } = open({ [`GET ${STATUS}`]: NOT_LINKED, [`POST ${CODE}`]: () => json(ISSUED, 201) });

    const section = await discordSection();
    expect(section.getByText('디스코드에서 /현황, /면제를 쓰려면 계정을 연결해요.')).toBeTruthy();
    const code = await receiveCode(section);

    expect(code.value).toBe('ABCD-2345');
    expect(section.getByText('/연결 코드:ABCD-2345')).toBeTruthy();
    expect(section.getByText(/10분 안에/)).toBeTruthy();
    expect(section.getByText(/12월 25일 오후 3:10까지 한 번만/)).toBeTruthy();
    expect(section.queryByRole('button', { name: '연결 코드 받기' })).toBeNull();
    expect(calls(requests, 'POST', CODE)[0]?.headers.get('X-XSRF-TOKEN')).toBe('tok-discord');
  });

  it('S30: 화면을 열기만 해서는 코드를 받지 않는다 (새로 받으면 앞의 코드를 못 쓰게 됨)', async () => {
    const { requests } = open({ [`GET ${STATUS}`]: NOT_LINKED });

    await issueButton(await discordSection());

    expect(calls(requests, 'POST', CODE)).toHaveLength(0);
  });

  it('S30: 코드 복사를 누르면 코드만 복사한다', async () => {
    const writeText = vi.fn(() => Promise.resolve());
    stubClipboard(writeText);
    open({ [`GET ${STATUS}`]: NOT_LINKED, [`POST ${CODE}`]: () => json(ISSUED, 201) });
    const section = await discordSection();
    await receiveCode(section);

    fireEvent.click(section.getByRole('button', { name: '코드 복사' }));

    expect(await section.findByRole('button', { name: '복사했어요' })).toBeTruthy();
    expect(writeText).toHaveBeenCalledExactlyOnceWith('ABCD-2345');
  });

  it('S30: 복사하지 못하면 코드를 선택해 두고 직접 복사하라고 알린다', async () => {
    stubClipboard(() => Promise.reject(new DOMException('Write permission denied.', 'NotAllowedError')));
    open({ [`GET ${STATUS}`]: NOT_LINKED, [`POST ${CODE}`]: () => json(ISSUED, 201) });
    const section = await discordSection();
    const code = await receiveCode(section);

    fireEvent.click(section.getByRole('button', { name: '코드 복사' }));

    expect((await section.findByRole('alert')).textContent).toMatch(/복사하지 못했어요/);
    expect(document.activeElement).toBe(code);
  });

  it('S30: 코드를 보여 주는 동안 3초마다 연결됐는지 확인하고, 연결되면 코드 대신 연결됐다고 보여 주고 확인을 멈춘다', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    try {
      let linked = false;
      const { requests } = open({
        [`GET ${STATUS}`]: () => json(linked ? LINKED : NOT_LINKED),
        [`POST ${CODE}`]: () => json(ISSUED, 201),
      });
      const section = await discordSection();
      await receiveCode(section);
      await act(() => vi.advanceTimersByTimeAsync(3000));
      expect(section.getByLabelText('연결 코드')).toBeTruthy();

      // 디스코드에서 /연결을 입력했다
      linked = true;
      await act(() => vi.advanceTimersByTimeAsync(3000));

      expect((await section.findByRole('status')).textContent).toMatch(/디스코드 계정을 연결했어요/);
      expect(section.queryByLabelText('연결 코드')).toBeNull();
      const polled = calls(requests, 'GET', STATUS).length;
      await act(() => vi.advanceTimersByTimeAsync(9000));
      expect(calls(requests, 'GET', STATUS)).toHaveLength(polled);
    } finally {
      vi.useRealTimers();
    }
  });

  it('S30: 코드를 받기 전에는 연결됐는지 되풀이해 확인하지 않는다', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    try {
      const { requests } = open({ [`GET ${STATUS}`]: NOT_LINKED });
      await issueButton(await discordSection());

      await act(() => vi.advanceTimersByTimeAsync(30_000));

      expect(calls(requests, 'GET', STATUS)).toHaveLength(1);
    } finally {
      vi.useRealTimers();
    }
  });

  it('S30: 10분이 지나면 코드를 치우고 새로 받으라고 안내하고, 연결됐는지 더 확인하지 않는다', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    try {
      const { requests } = open({ [`GET ${STATUS}`]: NOT_LINKED, [`POST ${CODE}`]: () => json(ISSUED, 201) });
      const section = await discordSection();
      await receiveCode(section);

      await act(() => vi.advanceTimersByTimeAsync(9 * 60_000));
      expect(section.getByLabelText('연결 코드')).toBeTruthy();
      await act(() => vi.advanceTimersByTimeAsync(60_000));

      expect(await section.findByText('코드가 만료됐어요. 새로 받아 주세요.')).toBeTruthy();
      expect(section.queryByLabelText('연결 코드')).toBeNull();
      const polled = calls(requests, 'GET', STATUS).length;
      await act(() => vi.advanceTimersByTimeAsync(30_000));
      expect(calls(requests, 'GET', STATUS)).toHaveLength(polled);

      expect((await receiveCode(section)).value).toBe('ABCD-2345');
      expect(section.queryByText('코드가 만료됐어요. 새로 받아 주세요.')).toBeNull();
    } finally {
      vi.useRealTimers();
    }
  });

  it('S30: 만료되기 직전에 연결했으면 만료됐다고 하지 않고 연결됐다고 보여 준다', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    try {
      let linked = false;
      open({ [`GET ${STATUS}`]: () => json(linked ? LINKED : NOT_LINKED), [`POST ${CODE}`]: () => json(ISSUED, 201) });
      const section = await discordSection();
      await receiveCode(section);
      await act(() => vi.advanceTimersByTimeAsync(10 * 60_000 - 1000));

      linked = true;
      await act(() => vi.advanceTimersByTimeAsync(1000));

      expect((await section.findByRole('status')).textContent).toMatch(/디스코드 계정을 연결했어요/);
      expect(section.queryByText('코드가 만료됐어요. 새로 받아 주세요.')).toBeNull();
    } finally {
      vi.useRealTimers();
    }
  });

  it('S30: 연결했으면 언제 연결했는지 보여 주고, 해제하면 서버에서 지우고 다시 연결할 수 있다 (9.8)', async () => {
    let linked = true;
    const { requests } = open({
      [`GET ${STATUS}`]: () => json(linked ? LINKED : NOT_LINKED),
      [`DELETE ${STATUS}`]: () => {
        linked = false;
        return new Response(null, { status: 204 });
      },
    });
    const section = await discordSection();
    expect((await section.findByRole('status')).textContent).toMatch(/디스코드 계정을 연결했어요/);
    expect(section.getByText(/12월 25일 오후 3:05/)).toBeTruthy();
    expect(section.queryByRole('button', { name: '연결 코드 받기' })).toBeNull();

    fireEvent.click(section.getByRole('button', { name: '연결 해제' }));

    expect(await issueButton(section)).toBeTruthy();
    expect(section.queryByRole('status')).toBeNull();
    expect(calls(requests, 'DELETE', STATUS)).toHaveLength(1);
  });

  it('S30: 받은 코드로 연결했다가 해제해도 이미 쓴 코드를 다시 보여 주지 않는다', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    try {
      let linked = false;
      open({
        [`GET ${STATUS}`]: () => json(linked ? LINKED : NOT_LINKED),
        [`POST ${CODE}`]: () => json(ISSUED, 201),
        [`DELETE ${STATUS}`]: () => {
          linked = false;
          return new Response(null, { status: 204 });
        },
      });
      const section = await discordSection();
      await receiveCode(section);
      linked = true;
      await act(() => vi.advanceTimersByTimeAsync(3000));

      fireEvent.click(await section.findByRole('button', { name: '연결 해제' }));

      expect(await issueButton(section)).toBeTruthy();
      expect(section.queryByLabelText('연결 코드')).toBeNull();
    } finally {
      vi.useRealTimers();
    }
  });

  it('S30: 해제하지 못하면 알리고 연결된 상태를 그대로 보여 준다', async () => {
    open({ [`GET ${STATUS}`]: LINKED, [`DELETE ${STATUS}`]: () => problem(503, '잠시 뒤 다시 시도해 주세요.') });
    const section = await discordSection();

    fireEvent.click(await section.findByRole('button', { name: '연결 해제' }));

    expect((await section.findByRole('alert')).textContent).toBe('잠시 뒤 다시 시도해 주세요.');
    expect(section.getByRole('status').textContent).toMatch(/디스코드 계정을 연결했어요/);
  });

  it('S30: 해제하기 전에 보낸 조회가 늦게 와도 연결된 상태로 되돌리지 않는다', async () => {
    const late: { answer?: (response: Response) => void } = {};
    let slow = false;
    const { queryClient } = open({
      [`GET ${STATUS}`]: () =>
        slow
          ? new Promise<Response>((resolve) => {
              late.answer = resolve;
            })
          : json(LINKED),
      [`DELETE ${STATUS}`]: () => new Response(null, { status: 204 }),
    });
    const section = await discordSection();
    await section.findByRole('button', { name: '연결 해제' });
    slow = true;
    void queryClient.invalidateQueries({ queryKey: ['me', 'discord-link'] });
    await waitFor(() => {
      expect(late.answer).toBeDefined();
    });

    fireEvent.click(section.getByRole('button', { name: '연결 해제' }));
    expect(await issueButton(section)).toBeTruthy();
    await act(async () => {
      late.answer?.(json(LINKED));
      await new Promise((resolve) => setTimeout(resolve, 20));
    });

    expect(section.queryByRole('button', { name: '연결 해제' })).toBeNull();
  });

  it('S30: 코드를 받지 못하면 서버가 준 문장으로 알리고 다시 누를 수 있다 (요청 수 제한 429, 9.7)', async () => {
    let fails = true;
    open({
      [`GET ${STATUS}`]: NOT_LINKED,
      [`POST ${CODE}`]: () => (fails ? problem(429, '요청이 너무 많아요. 잠시 뒤 다시 시도해 주세요.') : json(ISSUED, 201)),
    });
    const section = await discordSection();
    fireEvent.click(await issueButton(section));
    expect((await section.findByRole('alert')).textContent).toBe('요청이 너무 많아요. 잠시 뒤 다시 시도해 주세요.');

    fails = false;
    expect((await receiveCode(section)).value).toBe('ABCD-2345');
    expect(section.queryByRole('alert')).toBeNull();
  });

  it('S30: 다른 탭에서 이미 연결해 코드를 받을 수 없으면(409) 연결된 상태로 바꿔 보여 준다', async () => {
    let linked = false;
    open({
      [`GET ${STATUS}`]: () => json(linked ? LINKED : NOT_LINKED),
      [`POST ${CODE}`]: () =>
        problem(409, '이미 디스코드 계정을 연결했어요. 바꾸려면 먼저 해제해 주세요.', 'DISCORD_ALREADY_LINKED'),
    });
    const section = await discordSection();
    const button = await issueButton(section);
    linked = true;
    fireEvent.click(button);

    expect(await section.findByRole('button', { name: '연결 해제' })).toBeTruthy();
    expect(section.queryByRole('alert')).toBeNull();
  });

  it('S30: 디스코드 명령을 쓰지 않는 서버에서는 칸을 보여 주지 않는다', async () => {
    const { requests } = open({ [`GET ${STATUS}`]: { available: false, linkedAt: null } });

    expect(await screen.findByRole('region', { name: '알림 시간' })).toBeTruthy();
    await waitFor(() => {
      expect(calls(requests, 'GET', STATUS)).toHaveLength(1);
    });
    await act(async () => {
      await new Promise((resolve) => setTimeout(resolve, 20));
    });

    expect(screen.queryByRole('region', { name: '디스코드 명령' })).toBeNull();
  });

  it('S30: 디스코드 명령을 끈 서버라도 이미 연결했으면 해제할 수 있다 (9.8 연결 해제 시 삭제)', async () => {
    open({
      [`GET ${STATUS}`]: { ...LINKED, available: false },
      [`DELETE ${STATUS}`]: () => new Response(null, { status: 204 }),
    });
    const section = await discordSection();
    expect(section.getByText(/지금은 디스코드 명령을 쓸 수 없어요/)).toBeTruthy();

    fireEvent.click(section.getByRole('button', { name: '연결 해제' }));

    await waitFor(() => {
      expect(screen.queryByRole('region', { name: '디스코드 명령' })).toBeNull();
    });
  });

  it('S30: 연결 상태를 불러오지 못하면 알리고 다시 불러올 수 있다', async () => {
    let fails = true;
    open({ [`GET ${STATUS}`]: () => (fails ? problem(503, '잠시 뒤 다시 시도해 주세요.') : json(NOT_LINKED)) });
    const section = await discordSection();
    expect((await section.findByRole('alert')).textContent).toBe('잠시 뒤 다시 시도해 주세요.');

    fails = false;
    fireEvent.click(section.getByRole('button', { name: '다시 불러오기' }));

    expect(await issueButton(section)).toBeTruthy();
  });

  it('S30: 코드를 보여 주는 중에 다른 탭에서 계정이 바뀌면 앞 사람의 코드를 보여 주지 않는다 (T19 코드는 받은 사람에게만 이어짐)', async () => {
    let user = me;
    const { queryClient } = open({
      'GET /api/me': () => json(user),
      [`GET ${STATUS}`]: NOT_LINKED,
      [`POST ${CODE}`]: () => json(ISSUED, 201),
    });
    await receiveCode(await discordSection());

    user = { ...me, id: me.id + 1, githubLogin: 'octo-other' };
    await act(async () => {
      await queryClient.invalidateQueries({ queryKey: ['me'] });
    });

    expect(await screen.findByText('octo-other')).toBeTruthy();
    const section = await discordSection();
    expect(await issueButton(section)).toBeTruthy();
    expect(section.queryByLabelText('연결 코드')).toBeNull();
  });
});
