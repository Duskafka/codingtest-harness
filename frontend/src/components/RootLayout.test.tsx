import { fireEvent, screen, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it } from 'vitest';
import { THIS_DEVICE_KEY } from '../push/thisDevice';
import { me, studyPage } from '../test/fixtures';
import { installFakeApi, json, loggedOut, problem } from '../test/fakeApi';
import { installFakePush } from '../test/fakePush';
import { renderRoute } from '../test/render';

afterEach(() => {
  localStorage.clear();
});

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
});
