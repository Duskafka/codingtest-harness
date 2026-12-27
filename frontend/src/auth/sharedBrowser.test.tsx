import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { mySubscriptionsKey } from '../push/usePushDevice';
import { THIS_DEVICE_KEY, thisDevice } from '../push/thisDevice';
import { me, study, studyPage } from '../test/fixtures';
import { installFakeApi, json, loggedOut } from '../test/fakeApi';
import { fakeSubscription, installFakePush, VAPID_PUBLIC_KEY } from '../test/fakePush';
import { renderRoute } from '../test/render';
import { endSession } from './useMe';

/** 같은 브라우저를 앞서 쓴 사람. */
const previous = { ...me, id: 999, githubLogin: 'octo-previous' };

afterEach(() => {
  vi.unstubAllGlobals();
  thisDevice.clear();
  localStorage.clear();
});

function rememberDeviceOf(userId: number) {
  localStorage.setItem(THIS_DEVICE_KEY, JSON.stringify({ userId, subscriptionId: 5 }));
}

/** 서버의 내 구독 목록. */
function subscriptionPage(ids: number[]) {
  const content = ids.map((id) => ({ id, createdAt: '2026-12-13T03:00:00Z', lastSuccessAt: null, userAgent: null }));
  return { content, page: { size: 50, number: 0, totalElements: ids.length, totalPages: 1 } };
}

/** 사용자가 이 탭으로 돌아온다. */
function comeBackToTab() {
  act(() => {
    window.dispatchEvent(new Event('visibilitychange'));
  });
}

/** 기다리는 것이 없는 답(늦게 온 답, 하지 않아야 할 요청)이 처리될 틈을 준다. */
async function settle() {
  await act(async () => {
    await new Promise((resolve) => setTimeout(resolve, 20));
  });
}

describe('여럿이 쓰는 브라우저의 알림 (S16 후속)', () => {
  it('S16 후속: 로그아웃하지 않은 앞사람의 구독이 남은 브라우저에 다른 사람이 로그인하면 구독을 해제한다. 앞사람의 알림이 오지 않게 한다', async () => {
    rememberDeviceOf(previous.id);
    const fake = installFakeApi({ 'GET /api/me': me, 'GET /api/studies': studyPage([]) });
    const push = installFakePush({ permission: 'granted', subscribed: true });

    renderRoute('/');

    await waitFor(() => {
      expect(localStorage.getItem(THIS_DEVICE_KEY)).toBeNull();
    });
    expect(push.mocks.unsubscribe).toHaveBeenCalledTimes(1);
    // 남의 구독이라 서버에 지우라고 보내면 404다. 브라우저 구독을 해제하면 서버는 다음 발송 때 지운다 (5.8)
    expect(fake.requests.some((request) => request.method === 'DELETE')).toBe(false);
  });

  it('S16 후속: 같은 사람이 다시 로그인하면 이 기기의 구독을 그대로 둔다', async () => {
    rememberDeviceOf(me.id);
    installFakeApi({
      'GET /api/me': me,
      'GET /api/push/vapid-public-key': { publicKey: VAPID_PUBLIC_KEY },
      'GET /api/me/push-subscriptions': () => json(subscriptionPage([5])),
    });
    const push = installFakePush({ permission: 'granted', subscribed: true });

    renderRoute('/notifications');

    expect(await screen.findByText('이 기기는 알림을 받고 있어요.')).toBeTruthy();
    expect(push.mocks.unsubscribe).not.toHaveBeenCalled();
    expect(thisDevice.read()).toEqual({ userId: me.id, subscriptionId: 5 });
  });

  it('S16 후속: 앞사람의 구독을 해제하지 못하면 기억을 남겨 다음에 열 때 다시 해제한다', async () => {
    rememberDeviceOf(previous.id);
    installFakeApi({ 'GET /api/me': me, 'GET /api/studies': studyPage([]) });
    const push = installFakePush({ permission: 'granted', subscribed: true });
    push.mocks.unsubscribe.mockRejectedValueOnce(new Error('unsubscribe failed'));

    const first = renderRoute('/');
    await waitFor(() => {
      expect(push.mocks.unsubscribe).toHaveBeenCalledTimes(1);
    });
    expect(thisDevice.read()?.userId).toBe(previous.id);
    first.unmount();
    renderRoute('/');

    await waitFor(() => {
      expect(thisDevice.read()).toBeNull();
    });
    expect(push.mocks.unsubscribe).toHaveBeenCalledTimes(2);
  });

  it('S16 후속: 앞사람의 구독을 해제하는 중에 알림 받기를 누르면 해제가 끝난 뒤에 구독한다. 새 구독까지 해제하지 않는다', async () => {
    rememberDeviceOf(previous.id);
    let registered = false;
    installFakeApi({
      'GET /api/me': me,
      'GET /api/push/vapid-public-key': { publicKey: VAPID_PUBLIC_KEY },
      'GET /api/me/push-subscriptions': () => json(subscriptionPage(registered ? [41] : [])),
      'POST /api/me/push-subscriptions': () => {
        registered = true;
        return json({ id: 41, createdAt: '2026-12-14T03:00:00Z' }, 201);
      },
    });
    const push = installFakePush({ permission: 'granted', subscribed: true });
    const order: string[] = [];
    let finishUnsubscribe: () => void = () => undefined;
    push.mocks.unsubscribe.mockImplementation(
      () =>
        new Promise((resolve) => {
          finishUnsubscribe = () => {
            order.push('unsubscribed');
            resolve();
          };
        }),
    );
    push.mocks.subscribe.mockImplementation(() => {
      order.push('subscribe');
      return Promise.resolve(fakeSubscription);
    });

    renderRoute('/notifications');
    const enable = await screen.findByRole('button', { name: '알림 받기' });
    await waitFor(() => {
      expect(enable.hasAttribute('disabled')).toBe(false);
    });
    fireEvent.click(enable);
    await act(async () => {
      await new Promise((resolve) => setTimeout(resolve, 20));
    });
    expect(order).toEqual([]);
    act(() => {
      finishUnsubscribe();
    });

    expect(await screen.findByText('이 기기는 알림을 받고 있어요.')).toBeTruthy();
    expect(order).toEqual(['unsubscribed', 'subscribe']);
    expect(push.mocks.unsubscribe).toHaveBeenCalledTimes(1);
    expect(thisDevice.read()).toEqual({ userId: me.id, subscriptionId: 41 });
  });
});

describe('사용자가 바뀌는 사이의 알림 등록 (S16 후속)', () => {
  it('S16 후속: 앞사람의 구독을 해제하는 사이 다른 탭이 새 사람의 구독을 기억했으면, 그 기억은 지우지 않는다', async () => {
    rememberDeviceOf(previous.id);
    installFakeApi({ 'GET /api/me': me, 'GET /api/studies': studyPage([]) });
    const push = installFakePush({ permission: 'granted', subscribed: true });
    push.mocks.unsubscribe.mockImplementation(() => {
      rememberDeviceOf(me.id);
      return Promise.resolve();
    });

    renderRoute('/');

    await waitFor(() => {
      expect(push.mocks.unsubscribe).toHaveBeenCalledTimes(1);
    });
    await settle();
    expect(thisDevice.read()).toEqual({ userId: me.id, subscriptionId: 5 });
  });

  it('S16 후속: 알림 권한을 묻는 사이 사용자가 바뀌면, 앞사람이 누른 등록은 하지 않는다', async () => {
    let current = previous;
    const fake = installFakeApi({
      'GET /api/me': () => json(current),
      'GET /api/push/vapid-public-key': { publicKey: VAPID_PUBLIC_KEY },
      'GET /api/me/push-subscriptions': () => json(subscriptionPage([])),
    });
    const push = installFakePush({ permission: 'default' });
    let answer: (permission: 'granted') => void = () => undefined;
    push.mocks.requestPermission.mockImplementation(() => new Promise((resolve) => (answer = resolve)));
    renderRoute('/notifications');
    const enable = await screen.findByRole('button', { name: '알림 허용' });
    await waitFor(() => {
      expect(enable.hasAttribute('disabled')).toBe(false);
    });
    fireEvent.click(enable);

    current = me;
    comeBackToTab();
    expect(await screen.findByText(me.githubLogin)).toBeTruthy();
    act(() => {
      answer('granted');
    });
    await settle();

    expect(push.mocks.subscribe).not.toHaveBeenCalled();
    expect(fake.requests.some((request) => request.method === 'POST')).toBe(false);
    expect(thisDevice.read()).toBeNull();
  });
});

describe('여러 탭의 로그인 상태 (S16 후속)', () => {
  it('S16 후속: 다른 탭이 아직 내 정보를 받는 중일 때 로그아웃해도, 늦게 온 답으로 앞사람의 화면이 되살아나지 않는다', async () => {
    let meRequests = 0;
    let answerSecond: () => void = () => undefined;
    installFakeApi({
      'GET /api/me': () => {
        meRequests += 1;
        return meRequests === 1
          ? json(previous)
          : new Promise((resolve) => (answerSecond = () => { resolve(json(previous)); }));
      },
      'GET /api/studies': studyPage([]),
      'POST /logout': () => new Response(null, { status: 204 }),
    });
    installFakePush();
    const first = renderRoute('/');
    const signOut = await within(first.container).findByRole('button', { name: '로그아웃' });
    const second = renderRoute('/');
    await waitFor(() => {
      expect(meRequests).toBe(2);
    });

    fireEvent.click(signOut);
    expect(await within(first.container).findByRole('link', { name: 'GitHub로 로그인' })).toBeTruthy();
    await settle();
    act(() => {
      answerSecond();
    });
    await settle();

    expect(within(second.container).queryByText('octo-previous')).toBeNull();
    expect(within(second.container).getByRole('link', { name: 'GitHub로 로그인' })).toBeTruthy();
  });

  it('S16 후속: 세션이 끝난 탭으로 돌아오면 로그인하지 않은 화면이 되고, 앞사람의 데이터를 지운다', async () => {
    let loggedIn = true;
    installFakeApi({
      'GET /api/me': () => (loggedIn ? json(previous) : loggedOut()),
      'GET /api/studies': studyPage([study(21, '앞사람의 스터디')]),
    });
    installFakePush();
    const { queryClient } = renderRoute('/');
    expect(await screen.findByText('앞사람의 스터디')).toBeTruthy();
    queryClient.setQueryData(['studies', 21, 'left-over'], { memo: '앞사람의 것' });

    loggedIn = false;
    comeBackToTab();

    expect(await screen.findByRole('link', { name: 'GitHub로 로그인' })).toBeTruthy();
    expect(screen.queryByText('앞사람의 스터디')).toBeNull();
    expect(queryClient.getQueryCache().getAll().map((query) => query.queryKey)).toEqual([['me']]);
  });

  it('S16 후속: 취소한 내 정보 조회의 답이 늦게 와도, 그사이 로그인한 사람의 데이터를 지우지 않는다', async () => {
    const answers: (() => void)[] = [];
    installFakeApi({
      'GET /api/me': () => {
        const person = answers.length === 0 ? previous : me;
        return new Promise((resolve) => answers.push(() => { resolve(json(person)); }));
      },
      'GET /api/studies': studyPage([]),
    });
    installFakePush();
    const { queryClient } = renderRoute('/');
    await waitFor(() => {
      expect(answers).toHaveLength(1);
    });
    await act(() => endSession(queryClient));
    comeBackToTab();
    await waitFor(() => {
      expect(answers).toHaveLength(2);
    });
    act(() => {
      answers[1]?.();
    });
    expect(await screen.findByText(me.githubLogin)).toBeTruthy();
    queryClient.setQueryData(['studies', 22, 'kept'], { memo: '새 사람의 것' });

    act(() => {
      answers[0]?.();
    });
    await settle();

    expect(queryClient.getQueryData(['studies', 22, 'kept'])).toEqual({ memo: '새 사람의 것' });
  });

  it('S16 후속: BroadcastChannel이 없는 브라우저에서도 로그아웃된다', async () => {
    vi.stubGlobal('BroadcastChannel', undefined);
    installFakeApi({
      'GET /api/me': previous,
      'GET /api/studies': studyPage([]),
      'POST /logout': () => new Response(null, { status: 204 }),
    });
    installFakePush();
    renderRoute('/');

    fireEvent.click(await screen.findByRole('button', { name: '로그아웃' }));

    expect(await screen.findByRole('link', { name: 'GitHub로 로그인' })).toBeTruthy();
  });

  it('S16 후속: 한 탭에서 로그아웃하면 다른 탭도 바로 로그인하지 않은 화면이 되고, 받아 둔 데이터를 지운다', async () => {
    let loggedIn = true;
    installFakeApi({
      'GET /api/me': () => (loggedIn ? json(previous) : loggedOut()),
      'GET /api/studies': studyPage([study(21, '앞사람의 스터디')]),
      'POST /logout': () => {
        loggedIn = false;
        return new Response(null, { status: 204 });
      },
    });
    installFakePush();
    const first = renderRoute('/');
    const second = renderRoute('/');
    const other = within(second.container);
    expect(await other.findByText('앞사람의 스터디')).toBeTruthy();
    second.queryClient.setQueryData(mySubscriptionsKey, { content: [], page: {} });

    fireEvent.click(await within(first.container).findByRole('button', { name: '로그아웃' }));

    expect(await other.findByRole('link', { name: 'GitHub로 로그인' })).toBeTruthy();
    expect(other.queryByText('앞사람의 스터디')).toBeNull();
    expect(other.queryByText('octo-previous')).toBeNull();
    expect(second.queryClient.getQueryCache().getAll().map((query) => query.queryKey)).toEqual([['me']]);
  });

  it('S16 후속: 다른 탭에서 다른 사람이 로그인했으면, 이 탭으로 돌아올 때 앞사람의 화면과 데이터를 지우고 새 사람의 것을 받는다', async () => {
    let current = previous;
    installFakeApi({
      'GET /api/me': () => json(current),
      'GET /api/studies': () =>
        json(studyPage([current === previous ? study(21, '앞사람의 스터디') : study(22, '새 사람의 스터디')])),
    });
    installFakePush();
    const { queryClient } = renderRoute('/');
    expect(await screen.findByText('앞사람의 스터디')).toBeTruthy();
    queryClient.setQueryData(['studies', 21, 'left-over'], { memo: '앞사람의 것' });

    current = me;
    comeBackToTab();

    expect(await screen.findByText('새 사람의 스터디')).toBeTruthy();
    expect(screen.queryByText('앞사람의 스터디')).toBeNull();
    expect(screen.getByText(me.githubLogin)).toBeTruthy();
    expect(queryClient.getQueryData(['studies', 21, 'left-over'])).toBeUndefined();
  });

  it('S16 후속: 사용자가 바뀌면 앞사람이 화면에 적던 것도 지운다', async () => {
    let current = previous;
    installFakeApi({ 'GET /api/me': () => json(current) });
    installFakePush();
    renderRoute('/studies/new');
    const name = await screen.findByLabelText<HTMLInputElement>(/스터디 이름/);
    fireEvent.change(name, { target: { value: '앞사람이 적던 이름' } });

    current = me;
    comeBackToTab();

    expect(await screen.findByText(me.githubLogin)).toBeTruthy();
    expect(screen.getByLabelText<HTMLInputElement>(/스터디 이름/).value).toBe('');
  });

  it('S16 후속: 같은 사람이면 이 탭으로 돌아와도 적던 것과 받아 둔 데이터를 그대로 둔다', async () => {
    const fake = installFakeApi({ 'GET /api/me': () => json(me) });
    installFakePush();
    const { queryClient } = renderRoute('/studies/new');
    const name = await screen.findByLabelText<HTMLInputElement>(/스터디 이름/);
    fireEvent.change(name, { target: { value: '적던 이름' } });
    queryClient.setQueryData(['studies', 21, 'kept'], { memo: '내 것' });

    comeBackToTab();

    await waitFor(() => {
      expect(fake.requests.filter((request) => new URL(request.url).pathname === '/api/me')).toHaveLength(2);
    });
    await act(async () => {
      await new Promise((resolve) => setTimeout(resolve, 20));
    });
    expect(screen.getByLabelText<HTMLInputElement>(/스터디 이름/).value).toBe('적던 이름');
    expect(queryClient.getQueryData(['studies', 21, 'kept'])).toEqual({ memo: '내 것' });
  });
});
