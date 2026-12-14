import { act, fireEvent, screen, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { THIS_DEVICE_KEY, thisDevice } from '../push/thisDevice';
import { me, studyPage } from '../test/fixtures';
import { installFakeApi, json, loggedOut, problem } from '../test/fakeApi';
import { installFakePush, VAPID_PUBLIC_KEY } from '../test/fakePush';
import { renderRoute } from '../test/render';

afterEach(() => {
  thisDevice.clear();
  localStorage.clear();
});

const subscriptionItem = { id: 41, createdAt: '2026-12-13T03:00:00Z', lastSuccessAt: null, userAgent: null };

function subscriptionPage(content: (typeof subscriptionItem)[]) {
  return { content, page: { size: 50, number: 0, totalElements: content.length, totalPages: 1 } };
}

/** 이 기기가 41로 알림을 받는 중인 알림 설정 화면의 가짜 API. DELETE 41이면 목록에서 빠진다. */
function settingsRoutes(extra: Parameters<typeof installFakeApi>[0] = {}) {
  let deleted = false;
  return {
    'GET /api/me': me,
    'GET /api/studies': studyPage([]),
    'GET /api/push/vapid-public-key': { publicKey: VAPID_PUBLIC_KEY },
    'GET /api/me/push-subscriptions': () => json(subscriptionPage(deleted ? [] : [subscriptionItem])),
    'DELETE /api/me/push-subscriptions/41': () => {
      deleted = true;
      return new Response(null, { status: 204 });
    },
    ...extra,
  };
}

function routes(onLogout: () => void, extra: Parameters<typeof installFakeApi>[0] = {}) {
  let loggedIn = true;
  return {
    'GET /api/me': () => (loggedIn ? json(me) : loggedOut()),
    'GET /api/studies': studyPage([]),
    'POST /logout': () => {
      loggedIn = false;
      onLogout();
      return new Response(null, { status: 204 });
    },
    ...extra,
  };
}

describe('머리글과 로그아웃', () => {
  it('S16: 로그인하면 머리글에 알림 설정(/notifications) 링크가 있다', async () => {
    installFakeApi({ 'GET /api/me': me, 'GET /api/studies': studyPage([]) });

    renderRoute('/');

    expect((await screen.findByRole('link', { name: '알림 설정' })).getAttribute('href')).toBe('/notifications');
  });

  it('S16: 로그아웃하기 전에 이 기기의 알림 구독을 서버에서 지우고 브라우저 구독도 해제한다 (사람이 정함 2026-12-14 "로그아웃 전에 이 기기 구독 지움")', async () => {
    localStorage.setItem(THIS_DEVICE_KEY, JSON.stringify({ userId: me.id, subscriptionId: 41 }));
    const order: string[] = [];
    const fake = installFakeApi(
      routes(
        () => order.push('logout'),
        {
          'DELETE /api/me/push-subscriptions/41': () => {
            order.push('delete');
            return new Response(null, { status: 204 });
          },
        },
      ),
    );
    const push = installFakePush({ permission: 'granted', subscribed: true });
    push.mocks.unsubscribe.mockImplementation(() => {
      order.push('unsubscribe');
      return Promise.resolve();
    });

    renderRoute('/');
    fireEvent.click(await screen.findByRole('button', { name: '로그아웃' }));

    expect(await screen.findByRole('link', { name: 'GitHub로 로그인' })).toBeTruthy();
    expect(order).toEqual(['delete', 'unsubscribe', 'logout']);
    const deleted = fake.requests.find((request) => request.method === 'DELETE');
    expect(new URL(deleted?.url ?? 'http://x').pathname).toBe('/api/me/push-subscriptions/41');
    expect(localStorage.getItem(THIS_DEVICE_KEY)).toBeNull();
  });

  it('S16: 이 기기 구독을 지우지 못해도 로그아웃은 한다 (브라우저 구독 해제는 그대로 한다)', async () => {
    localStorage.setItem(THIS_DEVICE_KEY, JSON.stringify({ userId: me.id, subscriptionId: 41 }));
    let loggedOutCalled = false;
    installFakeApi(
      routes(
        () => {
          loggedOutCalled = true;
        },
        { 'DELETE /api/me/push-subscriptions/41': () => problem(503, '잠시 뒤 다시 시도해 주세요.') },
      ),
    );
    const push = installFakePush({ permission: 'granted', subscribed: true });

    renderRoute('/');
    fireEvent.click(await screen.findByRole('button', { name: '로그아웃' }));

    expect(await screen.findByRole('link', { name: 'GitHub로 로그인' })).toBeTruthy();
    expect(loggedOutCalled).toBe(true);
    expect(push.mocks.unsubscribe).toHaveBeenCalled();
    expect(localStorage.getItem(THIS_DEVICE_KEY)).toBeNull();
  });

  it('S16: 브라우저 구독 해제가 실패해도 로그아웃은 한다', async () => {
    let loggedOutCalled = false;
    installFakeApi(
      routes(() => {
        loggedOutCalled = true;
      }),
    );
    const push = installFakePush({ permission: 'granted', subscribed: true });
    push.mocks.unsubscribe.mockRejectedValue(new Error('unsubscribe failed'));

    renderRoute('/');
    fireEvent.click(await screen.findByRole('button', { name: '로그아웃' }));

    await waitFor(() => {
      expect(loggedOutCalled).toBe(true);
    });
  });

  it('S16: 이 기기로 기억한 구독이 다른 사용자의 것이면 서버에 지우라고 보내지 않는다 (그 사람의 구독 id라 404)', async () => {
    localStorage.setItem(THIS_DEVICE_KEY, JSON.stringify({ userId: 999, subscriptionId: 5 }));
    const fake = installFakeApi(routes(() => undefined));
    installFakePush({ permission: 'granted', subscribed: true });

    renderRoute('/');
    fireEvent.click(await screen.findByRole('button', { name: '로그아웃' }));

    expect(await screen.findByRole('link', { name: 'GitHub로 로그인' })).toBeTruthy();
    expect(fake.requests.some((request) => request.method === 'DELETE')).toBe(false);
    expect(localStorage.getItem(THIS_DEVICE_KEY)).toBeNull();
  });

  it('S16: 로그아웃이 실패해도 이 기기 구독을 지운 결과는 알림 설정 화면에 다시 보여 준다 (CodeRabbit #94)', async () => {
    localStorage.setItem(THIS_DEVICE_KEY, JSON.stringify({ userId: me.id, subscriptionId: 41 }));
    installFakeApi(settingsRoutes({ 'POST /logout': () => problem(503, '잠시 뒤 다시 시도해 주세요.') }));
    installFakePush({ permission: 'granted', subscribed: true });

    renderRoute('/notifications');
    expect(await screen.findByText('이 기기는 알림을 받고 있어요.')).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: '로그아웃' }));

    expect(await screen.findByText('로그아웃하지 못했어요. 다시 눌러 주세요.')).toBeTruthy();
    expect(await screen.findByRole('button', { name: '알림 받기' })).toBeTruthy();
    expect(screen.queryByText('이 기기는 알림을 받고 있어요.')).toBeNull();
    expect(await screen.findByText('알림을 받는 기기가 없어요.')).toBeTruthy();
  });

  it('S16: 로그아웃이 실패하면 기기 목록을 다시 받는 것을 기다리지 않고 바로 알린다', async () => {
    localStorage.setItem(THIS_DEVICE_KEY, JSON.stringify({ userId: me.id, subscriptionId: 41 }));
    let logoutFailed = false;
    installFakeApi(
      settingsRoutes({
        // 로그아웃이 실패한 뒤 다시 받는 목록은 오지 않는다(느린 서버)
        'GET /api/me/push-subscriptions': () =>
          logoutFailed ? new Promise<Response>(() => undefined) : json(subscriptionPage([subscriptionItem])),
        'POST /logout': () => {
          logoutFailed = true;
          return problem(503, '잠시 뒤 다시 시도해 주세요.');
        },
      }),
    );
    installFakePush({ permission: 'granted', subscribed: true });

    renderRoute('/notifications');
    expect(await screen.findByText('이 기기는 알림을 받고 있어요.')).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: '로그아웃' }));

    expect(await screen.findByText('로그아웃하지 못했어요. 다시 눌러 주세요.')).toBeTruthy();
    expect(screen.getByRole('button', { name: '로그아웃' }).hasAttribute('disabled')).toBe(false);
  });

  it('S16: 로그아웃 전 구독 지우기가 2초 안에 끝나지 않으면 끊고 로그아웃한다 (사람이 정함 2026-12-14 "2초")', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    try {
      localStorage.setItem(THIS_DEVICE_KEY, JSON.stringify({ userId: me.id, subscriptionId: 41 }));
      let deleteRequest: Request | undefined;
      let loggedOutCalled = false;
      installFakeApi(
        routes(
          () => {
            loggedOutCalled = true;
          },
          {
            // 응답하지 않는 서버. 요청이 끊기면(abort) 실제 fetch처럼 거부한다
            'DELETE /api/me/push-subscriptions/41': (request) => {
              deleteRequest = request;
              return new Promise<Response>((_, reject) => {
                request.signal.addEventListener('abort', () => {
                  reject(new DOMException('The operation was aborted.', 'AbortError'));
                });
              });
            },
          },
        ),
      );
      const push = installFakePush({ permission: 'granted', subscribed: true });

      renderRoute('/');
      fireEvent.click(await screen.findByRole('button', { name: '로그아웃' }));
      await waitFor(() => {
        expect(deleteRequest).toBeDefined();
      });
      expect(loggedOutCalled).toBe(false);
      // 2초가 되기 전에는 끊지 않고 기다린다
      await act(() => vi.advanceTimersByTimeAsync(1500));
      expect(loggedOutCalled).toBe(false);
      expect(deleteRequest?.signal.aborted).toBe(false);
      await act(() => vi.advanceTimersByTimeAsync(500));

      expect(await screen.findByRole('link', { name: 'GitHub로 로그인' }, { timeout: 300 })).toBeTruthy();
      expect(loggedOutCalled).toBe(true);
      expect(deleteRequest?.signal.aborted).toBe(true);
      expect(push.mocks.unsubscribe).toHaveBeenCalled();
      expect(localStorage.getItem(THIS_DEVICE_KEY)).toBeNull();
    } finally {
      vi.useRealTimers();
    }
  });

  it('S16: 알림을 등록하는 동안(권한을 묻는 중)에는 로그아웃할 수 없다. 앞 사용자의 구독이 로그아웃 뒤에 남지 않게 한다 (사람이 정함 2026-12-14 "서로 막기")', async () => {
    installFakeApi(settingsRoutes({ 'GET /api/me/push-subscriptions': () => json(subscriptionPage([])) }));
    const push = installFakePush({ permission: 'default' });
    let answer: (value: 'granted' | 'denied' | 'default') => void = () => undefined;
    push.mocks.requestPermission.mockImplementation(
      () =>
        new Promise((resolve) => {
          answer = resolve;
        }),
    );

    renderRoute('/notifications');
    const allow = await screen.findByRole('button', { name: '알림 허용' });
    await waitFor(() => {
      expect(allow.hasAttribute('disabled')).toBe(false);
    });
    fireEvent.click(allow);

    await waitFor(() => {
      expect(screen.getByRole('button', { name: '로그아웃' }).hasAttribute('disabled')).toBe(true);
    });
    await act(async () => {
      answer('default');
      await Promise.resolve();
    });
    await waitFor(() => {
      expect(screen.getByRole('button', { name: '로그아웃' }).hasAttribute('disabled')).toBe(false);
    });
  });

  it('S16: 알림 등록(POST)이 끝나면 기기 목록을 다시 받는 중이어도 로그아웃할 수 있다. 서로 막기는 등록 쓰기까지다 (CodeRabbit #94)', async () => {
    let registered = false;
    installFakeApi(
      settingsRoutes({
        // 등록한 뒤 다시 받는 목록은 오지 않는다(느린 서버)
        'GET /api/me/push-subscriptions': () =>
          registered ? new Promise<Response>(() => undefined) : json(subscriptionPage([])),
        'POST /api/me/push-subscriptions': () => {
          registered = true;
          return json({ id: 41, createdAt: '2026-12-14T03:00:00Z' }, 201);
        },
      }),
    );
    installFakePush({ permission: 'granted', subscribed: false });

    renderRoute('/notifications');
    const enable = await screen.findByRole('button', { name: '알림 받기' });
    await waitFor(() => {
      expect(enable.hasAttribute('disabled')).toBe(false);
    });
    fireEvent.click(enable);

    expect(await screen.findByText('이 기기는 알림을 받고 있어요.')).toBeTruthy();
    await waitFor(() => {
      expect(screen.getByRole('button', { name: '로그아웃' }).hasAttribute('disabled')).toBe(false);
    });
  });

  it('S16: 로그아웃하는 동안에는 알림 허용을 누를 수 없다 (사람이 정함 2026-12-14 "서로 막기")', async () => {
    let finishLogout: () => void = () => undefined;
    installFakeApi(
      settingsRoutes({
        'GET /api/me/push-subscriptions': () => json(subscriptionPage([])),
        'POST /logout': () =>
          new Promise<Response>((resolve) => {
            finishLogout = () => {
              resolve(new Response(null, { status: 204 }));
            };
          }),
      }),
    );
    const push = installFakePush({ permission: 'default' });

    renderRoute('/notifications');
    const allow = await screen.findByRole('button', { name: '알림 허용' });
    await waitFor(() => {
      expect(allow.hasAttribute('disabled')).toBe(false);
    });
    fireEvent.click(screen.getByRole('button', { name: '로그아웃' }));

    await waitFor(() => {
      expect(screen.getByRole('button', { name: '알림 허용' }).hasAttribute('disabled')).toBe(true);
    });
    fireEvent.click(screen.getByRole('button', { name: '알림 허용' }));
    expect(push.mocks.requestPermission).not.toHaveBeenCalled();
    act(() => {
      finishLogout();
    });
  });
});
