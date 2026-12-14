import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { THIS_DEVICE_KEY, thisDevice } from '../push/thisDevice';
import { pushDeviceKey } from '../push/usePushDevice';
import { me } from '../test/fixtures';
import { installFakeApi, json, loggedOut, problem } from '../test/fakeApi';
import { fakeSubscription, installFakePush, VAPID_PUBLIC_KEY } from '../test/fakePush';
import { renderRoute } from '../test/render';

interface Device { id: number; createdAt: string; lastSuccessAt: string | null; userAgent: string | null }

const CHROME_ANDROID =
  'Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Mobile Safari/537.36';
const SAFARI_IPHONE =
  'Mozilla/5.0 (iPhone; CPU iPhone OS 18_2 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.2 Mobile/15E148 Safari/604.1';

function devicePage(content: Device[], totalElements = content.length) {
  return { content, page: { size: 50, number: 0, totalElements, totalPages: Math.max(1, Math.ceil(totalElements / 50)) } };
}

function device(id: number, overrides: Partial<Device> = {}): Device {
  return { id, createdAt: '2026-12-13T03:00:00Z', lastSuccessAt: null, userAgent: CHROME_ANDROID, ...overrides };
}

function storeThisDevice(subscriptionId: number, userId = me.id) {
  localStorage.setItem(THIS_DEVICE_KEY, JSON.stringify({ userId, subscriptionId }));
}

function find(requests: Request[], method: string, path: string): Request | undefined {
  return requests.find((request) => request.method === method && new URL(request.url).pathname === path);
}

afterEach(() => {
  thisDevice.clear();
  localStorage.clear();
});

describe('알림 설정 (화면 10)', () => {
  it('S16: 로그인하지 않았으면 로그인하라고 안내한다', async () => {
    installFakeApi({ 'GET /api/me': loggedOut });
    installFakePush();

    renderRoute('/notifications');

    expect(await screen.findByRole('heading', { name: '알림 설정' })).toBeTruthy();
    expect(await screen.findByRole('link', { name: 'GitHub로 로그인' })).toBeTruthy();
  });

  it('S16: 알림 허용을 누르면 권한을 묻고, VAPID 공개키로 구독해 그 구독을 서버에 등록하고 이 기기로 기억한다 (api.md 4.4)', async () => {
    document.cookie = 'XSRF-TOKEN=tok-push; path=/';
    let registered = false;
    const fake = installFakeApi({
      'GET /api/me': me,
      'GET /api/push/vapid-public-key': { publicKey: VAPID_PUBLIC_KEY },
      'GET /api/me/push-subscriptions': () => json(devicePage(registered ? [device(41)] : [])),
      'POST /api/me/push-subscriptions': () => {
        registered = true;
        return json({ id: 41, createdAt: '2026-12-14T03:00:00Z' }, 201);
      },
    });
    const push = installFakePush({ permission: 'default', answer: 'granted' });

    renderRoute('/notifications');

    const allow = await screen.findByRole('button', { name: '알림 허용' });
    await waitFor(() => {
      expect(allow.hasAttribute('disabled')).toBe(false);
    });
    fireEvent.click(allow);
    // 사파리는 버튼을 누른 바로 그 처리 안에서 권한을 물어야 한다 (5.8 iPhone)
    expect(push.mocks.requestPermission).toHaveBeenCalledTimes(1);

    expect(await screen.findByText('이 기기는 알림을 받고 있어요.')).toBeTruthy();
    expect(push.mocks.subscribe).toHaveBeenCalledWith(VAPID_PUBLIC_KEY);
    const post = find(fake.requests, 'POST', '/api/me/push-subscriptions');
    expect(JSON.parse(await (post?.clone().text() ?? Promise.resolve('null'))) as unknown).toEqual(fakeSubscription);
    expect(post?.headers.get('X-XSRF-TOKEN')).toBe('tok-push');
    expect(JSON.parse(localStorage.getItem(THIS_DEVICE_KEY) ?? 'null') as unknown).toEqual({
      userId: me.id,
      subscriptionId: 41,
    });
    const list = await screen.findByRole('list', { name: '알림을 받는 기기' });
    expect(await within(list).findByText('이 기기')).toBeTruthy();
  });

  it('S16: 화면을 열기만 해서는 권한을 묻지 않는다 (첫 방문이 아니라 버튼을 눌렀을 때, 5.8)', async () => {
    installFakeApi({
      'GET /api/me': me,
      'GET /api/push/vapid-public-key': { publicKey: VAPID_PUBLIC_KEY },
      'GET /api/me/push-subscriptions': devicePage([]),
    });
    const push = installFakePush({ permission: 'default' });

    renderRoute('/notifications');

    expect(await screen.findByRole('button', { name: '알림 허용' })).toBeTruthy();
    expect(push.mocks.requestPermission).not.toHaveBeenCalled();
    expect(push.mocks.subscribe).not.toHaveBeenCalled();
  });

  it('S16: 권한을 물었는데 거부하면 구독하지 않고 브라우저 설정에서 허용하라고 안내한다', async () => {
    const fake = installFakeApi({
      'GET /api/me': me,
      'GET /api/push/vapid-public-key': { publicKey: VAPID_PUBLIC_KEY },
      'GET /api/me/push-subscriptions': devicePage([]),
    });
    const push = installFakePush({ permission: 'default', answer: 'denied' });

    renderRoute('/notifications');
    const allow = await screen.findByRole('button', { name: '알림 허용' });
    await waitFor(() => {
      expect(allow.hasAttribute('disabled')).toBe(false);
    });
    fireEvent.click(allow);

    expect(await screen.findByText(/알림이 막혀 있어요/)).toBeTruthy();
    expect(push.mocks.subscribe).not.toHaveBeenCalled();
    expect(find(fake.requests, 'POST', '/api/me/push-subscriptions')).toBeUndefined();
    expect(screen.queryByRole('button', { name: '알림 허용' })).toBeNull();
  });

  it('S16: 권한 묻기를 닫아 고르지 않았으면 다시 누르라고 안내한다', async () => {
    installFakeApi({
      'GET /api/me': me,
      'GET /api/push/vapid-public-key': { publicKey: VAPID_PUBLIC_KEY },
      'GET /api/me/push-subscriptions': devicePage([]),
    });
    installFakePush({ permission: 'default', answer: 'default' });

    renderRoute('/notifications');
    const allow = await screen.findByRole('button', { name: '알림 허용' });
    await waitFor(() => {
      expect(allow.hasAttribute('disabled')).toBe(false);
    });
    fireEvent.click(allow);

    expect(await screen.findByText(/알림 허용을 고르지 않았어요/)).toBeTruthy();
    expect(screen.getByRole('button', { name: '알림 허용' })).toBeTruthy();
  });

  it('S16: 이미 막힌 브라우저는 허용 버튼 대신 브라우저 설정에서 허용하라고 안내한다', async () => {
    installFakeApi({ 'GET /api/me': me, 'GET /api/me/push-subscriptions': devicePage([]) });
    installFakePush({ permission: 'denied' });

    renderRoute('/notifications');

    expect(await screen.findByText(/알림이 막혀 있어요/)).toBeTruthy();
    expect(screen.queryByRole('button', { name: '알림 허용' })).toBeNull();
  });

  it('S16: iPhone 사파리(홈 화면 앱 아님)에서는 홈 화면에 추가하는 방법을 펼쳐 보여 주고 허용 버튼은 없다 (iOS 16.4+, 2.6 화면 10)', async () => {
    installFakeApi({ 'GET /api/me': me, 'GET /api/me/push-subscriptions': devicePage([]) });
    installFakePush({ support: { push: false, ios: true, standalone: false } });

    renderRoute('/notifications');

    expect(await screen.findByText(/홈 화면에 추가한 studybot에서만 알림을 받을 수 있어요/)).toBeTruthy();
    expect(screen.getByText(/'홈 화면에 추가'를 눌러요/)).toBeTruthy();
    expect(screen.queryByRole('button', { name: '알림 허용' })).toBeNull();
  });

  it('S16: 홈 화면 앱인데도 웹 푸시가 없는 iPhone은 iOS 16.4 이상으로 올리라고 안내한다', async () => {
    installFakeApi({ 'GET /api/me': me, 'GET /api/me/push-subscriptions': devicePage([]) });
    installFakePush({ support: { push: false, ios: true, standalone: true } });

    renderRoute('/notifications');

    expect(await screen.findByText(/iOS 16.4 이상으로 업데이트/)).toBeTruthy();
    expect(screen.queryByRole('button', { name: '알림 허용' })).toBeNull();
  });

  it('S16: 웹 푸시가 없는 브라우저는 받을 수 없다고 알린다. 다른 기기의 iPhone 안내는 접어 둔다', async () => {
    installFakeApi({ 'GET /api/me': me, 'GET /api/me/push-subscriptions': devicePage([]) });
    installFakePush({ support: { push: false, ios: false, standalone: false } });

    renderRoute('/notifications');

    expect(await screen.findByText(/이 브라우저는 알림을 받을 수 없어요/)).toBeTruthy();
    const summary = screen.getByText('iPhone·iPad에서 받으려면');
    expect(summary.closest('details')?.open).toBe(false);
  });

  it('S16: 권한이 있고 구독도 있지만 이 기기로 기억한 구독이 없으면 알림 받기로 다시 등록한다 (같은 주소는 같은 id, api.md 4.4)', async () => {
    let registered = false;
    const fake = installFakeApi({
      'GET /api/me': me,
      'GET /api/push/vapid-public-key': { publicKey: VAPID_PUBLIC_KEY },
      'GET /api/me/push-subscriptions': () => json(devicePage(registered ? [device(77)] : [])),
      'POST /api/me/push-subscriptions': () => {
        registered = true;
        return json({ id: 77, createdAt: '2026-12-14T03:00:00Z' }, 201);
      },
    });
    const push = installFakePush({ permission: 'granted', subscribed: true });

    renderRoute('/notifications');

    const enable = await screen.findByRole('button', { name: '알림 받기' });
    await waitFor(() => {
      expect(enable.hasAttribute('disabled')).toBe(false);
    });
    expect(find(fake.requests, 'POST', '/api/me/push-subscriptions')).toBeUndefined();
    fireEvent.click(enable);

    expect(await screen.findByText('이 기기는 알림을 받고 있어요.')).toBeTruthy();
    expect(push.mocks.requestPermission).not.toHaveBeenCalled();
    expect(JSON.parse(localStorage.getItem(THIS_DEVICE_KEY) ?? 'null') as unknown).toEqual({
      userId: me.id,
      subscriptionId: 77,
    });
  });

  it('S16: 다른 사용자가 이 기기로 기억해 둔 구독은 내 것으로 보지 않는다 (공용 기기)', async () => {
    storeThisDevice(5, 999);
    installFakeApi({
      'GET /api/me': me,
      'GET /api/push/vapid-public-key': { publicKey: VAPID_PUBLIC_KEY },
      'GET /api/me/push-subscriptions': devicePage([]),
    });
    installFakePush({ permission: 'granted', subscribed: true });

    renderRoute('/notifications');

    expect(await screen.findByRole('button', { name: '알림 받기' })).toBeTruthy();
    expect(screen.queryByText('이 기기는 알림을 받고 있어요.')).toBeNull();
  });

  it('S16: 이 기기로 기억한 구독이 서버 목록에 없으면(다른 기기에서 해제함) 받는 중이라고 하지 않고 알림 받기를 보여 준다', async () => {
    storeThisDevice(41);
    installFakeApi({
      'GET /api/me': me,
      'GET /api/push/vapid-public-key': { publicKey: VAPID_PUBLIC_KEY },
      'GET /api/me/push-subscriptions': devicePage([device(52)]),
    });
    installFakePush({ permission: 'granted', subscribed: true });

    renderRoute('/notifications');

    expect(await screen.findByRole('button', { name: '알림 받기' })).toBeTruthy();
    expect(screen.queryByText('이 기기는 알림을 받고 있어요.')).toBeNull();
  });

  it('S16: 테스트 알림은 서버에 보내지 않고 이 기기 안에서 띄운다 (사람이 정함 2026-12-12 "기기 안에서만 띄우기")', async () => {
    storeThisDevice(41);
    const fake = installFakeApi({
      'GET /api/me': me,
      'GET /api/me/push-subscriptions': devicePage([device(41)]),
    });
    const push = installFakePush({ permission: 'granted', subscribed: true });

    renderRoute('/notifications');
    fireEvent.click(await screen.findByRole('button', { name: '테스트 알림 보내기' }));

    expect(await screen.findByText(/이 기기에 테스트 알림을 띄웠어요/)).toBeTruthy();
    expect(push.mocks.showTestNotification).toHaveBeenCalledTimes(1);
    expect(fake.requests.filter((request) => request.method !== 'GET')).toHaveLength(0);
  });

  it('S16: 테스트 알림을 띄우지 못하면 알린다', async () => {
    storeThisDevice(41);
    installFakeApi({ 'GET /api/me': me, 'GET /api/me/push-subscriptions': devicePage([device(41)]) });
    installFakePush({ permission: 'granted', subscribed: true, notificationFails: true });

    renderRoute('/notifications');
    fireEvent.click(await screen.findByRole('button', { name: '테스트 알림 보내기' }));

    expect(await screen.findByText(/테스트 알림을 띄우지 못했어요/)).toBeTruthy();
  });

  it('S16: 이 기기 알림 끄기는 서버 구독을 지우고, 브라우저 구독도 해제하고, 기억한 구독을 지운다', async () => {
    storeThisDevice(41);
    let deleted = false;
    const fake = installFakeApi({
      'GET /api/me': me,
      'GET /api/push/vapid-public-key': { publicKey: VAPID_PUBLIC_KEY },
      'GET /api/me/push-subscriptions': () => json(devicePage(deleted ? [] : [device(41)])),
      'DELETE /api/me/push-subscriptions/41': () => {
        deleted = true;
        return new Response(null, { status: 204 });
      },
    });
    const push = installFakePush({ permission: 'granted', subscribed: true });

    renderRoute('/notifications');
    fireEvent.click(await screen.findByRole('button', { name: '이 기기 알림 끄기' }));

    expect(await screen.findByRole('button', { name: '알림 받기' })).toBeTruthy();
    expect(find(fake.requests, 'DELETE', '/api/me/push-subscriptions/41')).toBeDefined();
    expect(push.mocks.unsubscribe).toHaveBeenCalled();
    expect(localStorage.getItem(THIS_DEVICE_KEY)).toBeNull();
    expect(await screen.findByText('알림을 받는 기기가 없어요.')).toBeTruthy();
  });

  it('S16: 알림을 받는 기기 목록을 보여 주고, 다른 기기를 해제하면 서버에서만 지우고 목록을 다시 받는다 (api.md 4.4 내 구독 목록)', async () => {
    storeThisDevice(41);
    let deleted = false;
    const fake = installFakeApi({
      'GET /api/me': me,
      'GET /api/me/push-subscriptions': () =>
        json(
          devicePage(
            deleted
              ? [device(41)]
              : [device(41), device(52, { userAgent: SAFARI_IPHONE, lastSuccessAt: '2026-12-13T13:00:00Z' })],
          ),
        ),
      'DELETE /api/me/push-subscriptions/52': () => {
        deleted = true;
        return new Response(null, { status: 204 });
      },
    });
    const push = installFakePush({ permission: 'granted', subscribed: true });

    renderRoute('/notifications');

    const list = await screen.findByRole('list', { name: '알림을 받는 기기' });
    const items = await within(list).findAllByRole('listitem');
    expect(items).toHaveLength(2);
    const [android, iphone] = items as [HTMLElement, HTMLElement];
    expect(within(android).getByText('Chrome · Android')).toBeTruthy();
    expect(within(android).getByText('이 기기')).toBeTruthy();
    expect(within(android).getByText(/아직 받은 알림이 없어요/)).toBeTruthy();
    expect(within(iphone).getByText('Safari · iPhone')).toBeTruthy();
    expect(within(iphone).queryByText('이 기기')).toBeNull();
    expect(within(iphone).getByText(/마지막으로 받음 12월 13일 오후 10:00/)).toBeTruthy();

    fireEvent.click(within(iphone).getByRole('button', { name: '해제' }));

    await waitFor(() => {
      expect(within(list).getAllByRole('listitem')).toHaveLength(1);
    });
    expect(find(fake.requests, 'DELETE', '/api/me/push-subscriptions/52')).toBeDefined();
    expect(push.mocks.unsubscribe).not.toHaveBeenCalled();
    expect(localStorage.getItem(THIS_DEVICE_KEY)).not.toBeNull();
  });

  it('S16: 목록에서 이 기기를 해제하면 브라우저 구독도 해제하고 기억한 구독을 지운다', async () => {
    storeThisDevice(41);
    let deleted = false;
    installFakeApi({
      'GET /api/me': me,
      'GET /api/push/vapid-public-key': { publicKey: VAPID_PUBLIC_KEY },
      'GET /api/me/push-subscriptions': () => json(devicePage(deleted ? [] : [device(41)])),
      'DELETE /api/me/push-subscriptions/41': () => {
        deleted = true;
        return new Response(null, { status: 204 });
      },
    });
    const push = installFakePush({ permission: 'granted', subscribed: true });

    renderRoute('/notifications');
    const list = await screen.findByRole('list', { name: '알림을 받는 기기' });
    fireEvent.click(await within(list).findByRole('button', { name: '해제' }));

    expect(await screen.findByText('알림을 받는 기기가 없어요.')).toBeTruthy();
    expect(push.mocks.unsubscribe).toHaveBeenCalled();
    expect(localStorage.getItem(THIS_DEVICE_KEY)).toBeNull();
  });

  it('S16: 해제할 기기가 이미 없으면(404) 지워진 것으로 보고 목록을 다시 받는다 (api.md 4.4 해제 404)', async () => {
    storeThisDevice(41);
    let gone = false;
    installFakeApi({
      'GET /api/me': me,
      'GET /api/push/vapid-public-key': { publicKey: VAPID_PUBLIC_KEY },
      'GET /api/me/push-subscriptions': () => json(devicePage(gone ? [] : [device(41)])),
      'DELETE /api/me/push-subscriptions/41': () => {
        gone = true;
        return problem(404, '구독을 찾을 수 없어요.');
      },
    });
    const push = installFakePush({ permission: 'granted', subscribed: true });

    renderRoute('/notifications');
    const list = await screen.findByRole('list', { name: '알림을 받는 기기' });
    fireEvent.click(await within(list).findByRole('button', { name: '해제' }));

    expect(await screen.findByText('알림을 받는 기기가 없어요.')).toBeTruthy();
    expect(screen.queryByText(/해제하지 못했어요/)).toBeNull();
    expect(push.mocks.unsubscribe).toHaveBeenCalled();
    expect(localStorage.getItem(THIS_DEVICE_KEY)).toBeNull();
  });

  it('S16: 기기 해제가 실패하면 알리고 목록을 그대로 둔다', async () => {
    installFakeApi({
      'GET /api/me': me,
      'GET /api/me/push-subscriptions': devicePage([device(52)]),
      'DELETE /api/me/push-subscriptions/52': () => problem(503, '잠시 뒤 다시 시도해 주세요.'),
    });
    installFakePush({ permission: 'granted', subscribed: false });

    renderRoute('/notifications');
    const list = await screen.findByRole('list', { name: '알림을 받는 기기' });
    fireEvent.click(await within(list).findByRole('button', { name: '해제' }));

    expect(await screen.findByText(/해제하지 못했어요/)).toBeTruthy();
    expect(within(list).getAllByRole('listitem')).toHaveLength(1);
  });

  it('S16: 기기가 50대를 넘으면 앞의 50대만 보인다고 알린다', async () => {
    installFakeApi({
      'GET /api/me': me,
      'GET /api/me/push-subscriptions': devicePage(
        Array.from({ length: 50 }, (_, index) => device(index + 1)),
        51,
      ),
    });
    installFakePush({ permission: 'denied' });

    renderRoute('/notifications');

    expect(await screen.findByText(/앞의 50대만 보여요 \(모두 51대\)/)).toBeTruthy();
  });

  it('S16: 서버가 구독 주소를 받지 않으면(400, 알려진 푸시 서비스가 아님 T28) 이 브라우저로는 받을 수 없다고 알린다', async () => {
    installFakeApi({
      'GET /api/me': me,
      'GET /api/push/vapid-public-key': { publicKey: VAPID_PUBLIC_KEY },
      'GET /api/me/push-subscriptions': devicePage([]),
      'POST /api/me/push-subscriptions': () => problem(400, '알려진 푸시 서비스가 아니에요.'),
    });
    installFakePush({ permission: 'granted' });

    renderRoute('/notifications');
    const enable = await screen.findByRole('button', { name: '알림 받기' });
    await waitFor(() => {
      expect(enable.hasAttribute('disabled')).toBe(false);
    });
    fireEvent.click(enable);

    expect(await screen.findByText(/이 브라우저의 푸시 서비스는 등록할 수 없어요/)).toBeTruthy();
    expect(localStorage.getItem(THIS_DEVICE_KEY)).toBeNull();
  });

  it('S16: 푸시 서비스 등록이 실패하면 서버에 보내지 않고 다시 눌러 보라고 안내한다', async () => {
    const fake = installFakeApi({
      'GET /api/me': me,
      'GET /api/push/vapid-public-key': { publicKey: VAPID_PUBLIC_KEY },
      'GET /api/me/push-subscriptions': devicePage([]),
    });
    installFakePush({ permission: 'granted', subscribeFails: true });

    renderRoute('/notifications');
    const enable = await screen.findByRole('button', { name: '알림 받기' });
    await waitFor(() => {
      expect(enable.hasAttribute('disabled')).toBe(false);
    });
    fireEvent.click(enable);

    expect(await screen.findByText(/푸시 서비스에 등록하지 못했어요/)).toBeTruthy();
    expect(find(fake.requests, 'POST', '/api/me/push-subscriptions')).toBeUndefined();
    expect(screen.getByRole('button', { name: '알림 받기' })).toBeTruthy();
  });

  it('S16: 서버 공개키를 받지 못하면 허용 버튼을 누를 수 없고, 다시 시도할 수 있다', async () => {
    let fails = true;
    installFakeApi({
      'GET /api/me': me,
      'GET /api/push/vapid-public-key': () => (fails ? problem(503, '잠시 뒤 다시 시도해 주세요.') : json({ publicKey: VAPID_PUBLIC_KEY })),
      'GET /api/me/push-subscriptions': devicePage([]),
    });
    installFakePush({ permission: 'default' });

    renderRoute('/notifications');

    expect(await screen.findByText(/알림 설정을 불러오지 못했어요/)).toBeTruthy();
    expect(screen.getByRole('button', { name: '알림 허용' }).hasAttribute('disabled')).toBe(true);
    fails = false;
    fireEvent.click(screen.getByRole('button', { name: '다시 시도' }));

    await waitFor(() => {
      expect(screen.getByRole('button', { name: '알림 허용' }).hasAttribute('disabled')).toBe(false);
    });
  });

  it('S16: 이 기기의 알림 상태를 읽지 못하면 계속 확인 중이라고 하지 않고 알리고, 다시 시도할 수 있다 (CodeRabbit #94)', async () => {
    installFakeApi({
      'GET /api/me': me,
      'GET /api/push/vapid-public-key': { publicKey: VAPID_PUBLIC_KEY },
      'GET /api/me/push-subscriptions': devicePage([]),
    });
    const push = installFakePush({ permission: 'granted', subscribed: false });
    push.mocks.hasSubscription.mockRejectedValueOnce(new DOMException('Failed to get the registration.', 'InvalidStateError'));

    renderRoute('/notifications');

    expect(await screen.findByText(/이 기기의 알림 상태를 읽지 못했어요/)).toBeTruthy();
    expect(screen.queryByText('이 기기를 확인하는 중…')).toBeNull();
    fireEvent.click(screen.getByRole('button', { name: '다시 시도' }));

    expect(await screen.findByRole('button', { name: '알림 받기' })).toBeTruthy();
    expect(screen.queryByText(/이 기기의 알림 상태를 읽지 못했어요/)).toBeNull();
  });

  it('S16: 이 기기를 저장해 두지 못해도(브라우저 저장소 막힘) 방금 등록한 기기를 이 기기로 보여 준다 (CodeRabbit #94)', async () => {
    vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => {
      throw new DOMException('The quota has been exceeded.', 'QuotaExceededError');
    });
    let registered = false;
    installFakeApi({
      'GET /api/me': me,
      'GET /api/push/vapid-public-key': { publicKey: VAPID_PUBLIC_KEY },
      'GET /api/me/push-subscriptions': () => json(devicePage(registered ? [device(41)] : [])),
      'POST /api/me/push-subscriptions': () => {
        registered = true;
        return json({ id: 41, createdAt: '2026-12-14T03:00:00Z' }, 201);
      },
    });
    installFakePush({ permission: 'granted', subscribed: false });

    renderRoute('/notifications');
    const enable = await screen.findByRole('button', { name: '알림 받기' });
    await waitFor(() => {
      expect(enable.hasAttribute('disabled')).toBe(false);
    });
    fireEvent.click(enable);

    expect(await screen.findByText('이 기기는 알림을 받고 있어요.')).toBeTruthy();
    const list = await screen.findByRole('list', { name: '알림을 받는 기기' });
    expect(await within(list).findByText('이 기기')).toBeTruthy();
  });

  it('S16: 등록한 직후 기기 목록을 다시 받는 중이어도(옛 목록) 방금 등록한 이 기기를 받는 중으로 보여 준다 (CodeRabbit #94)', async () => {
    let registered = false;
    let sendList: () => void = () => undefined;
    installFakeApi({
      'GET /api/me': me,
      'GET /api/push/vapid-public-key': { publicKey: VAPID_PUBLIC_KEY },
      'GET /api/me/push-subscriptions': () =>
        registered
          ? new Promise<Response>((resolve) => {
              sendList = () => {
                resolve(json(devicePage([device(41)])));
              };
            })
          : json(devicePage([])),
      'POST /api/me/push-subscriptions': () => {
        registered = true;
        return json({ id: 41, createdAt: '2026-12-14T03:00:00Z' }, 201);
      },
    });
    installFakePush({ permission: 'granted', subscribed: false });

    renderRoute('/notifications');
    const enable = await screen.findByRole('button', { name: '알림 받기' });
    await waitFor(() => {
      expect(enable.hasAttribute('disabled')).toBe(false);
    });
    fireEvent.click(enable);

    // 새 목록이 아직 오지 않았다
    expect(await screen.findByText('이 기기는 알림을 받고 있어요.')).toBeTruthy();
    act(() => {
      sendList();
    });
    const list = await screen.findByRole('list', { name: '알림을 받는 기기' });
    expect(await within(list).findByText('이 기기')).toBeTruthy();
    expect(screen.getByText('이 기기는 알림을 받고 있어요.')).toBeTruthy();
  });

  it('S16: 이 기기의 알림 상태를 다시 읽는 동안에는 오류 안내와 다시 시도 대신 확인 중이라고 보여 준다', async () => {
    installFakeApi({
      'GET /api/me': me,
      'GET /api/push/vapid-public-key': { publicKey: VAPID_PUBLIC_KEY },
      'GET /api/me/push-subscriptions': devicePage([]),
    });
    const push = installFakePush({ permission: 'granted', subscribed: false });
    let answer: (subscribed: boolean) => void = () => undefined;
    push.mocks.hasSubscription
      .mockRejectedValueOnce(new DOMException('Failed to get the registration.', 'InvalidStateError'))
      .mockImplementationOnce(
        () =>
          new Promise<boolean>((resolve) => {
            answer = resolve;
          }),
      );

    renderRoute('/notifications');
    await screen.findByText(/이 기기의 알림 상태를 읽지 못했어요/);
    fireEvent.click(screen.getByRole('button', { name: '다시 시도' }));

    expect(await screen.findByText('이 기기를 확인하는 중…')).toBeTruthy();
    expect(screen.queryByText(/이 기기의 알림 상태를 읽지 못했어요/)).toBeNull();
    expect(screen.queryByRole('button', { name: '다시 시도' })).toBeNull();
    act(() => {
      answer(false);
    });
    expect(await screen.findByRole('button', { name: '알림 받기' })).toBeTruthy();
  });

  it('S16: 저장소에 이 사용자의 옛 구독이 남아 있는데 새 구독을 저장하지 못하면, 옛 구독이 아니라 방금 등록한 기기를 이 기기로 본다', async () => {
    storeThisDevice(41);
    vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => {
      throw new DOMException('The quota has been exceeded.', 'QuotaExceededError');
    });
    let registered = false;
    installFakeApi({
      'GET /api/me': me,
      'GET /api/push/vapid-public-key': { publicKey: VAPID_PUBLIC_KEY },
      // 41은 이 브라우저의 예전 구독이다(브라우저 구독은 사라졌고 서버에는 아직 있음)
      'GET /api/me/push-subscriptions': () => json(devicePage(registered ? [device(41), device(42)] : [device(41)])),
      'POST /api/me/push-subscriptions': () => {
        registered = true;
        return json({ id: 42, createdAt: '2026-12-14T03:00:00Z' }, 201);
      },
    });
    installFakePush({ permission: 'granted', subscribed: false });

    renderRoute('/notifications');
    const enable = await screen.findByRole('button', { name: '알림 받기' });
    await waitFor(() => {
      expect(enable.hasAttribute('disabled')).toBe(false);
    });
    fireEvent.click(enable);

    expect(await screen.findByText('이 기기는 알림을 받고 있어요.')).toBeTruthy();
    const list = await screen.findByRole('list', { name: '알림을 받는 기기' });
    await waitFor(() => {
      expect(within(list).getAllByRole('listitem')).toHaveLength(2);
    });
    const [old, latest] = within(list).getAllByRole('listitem') as [HTMLElement, HTMLElement];
    expect(within(latest).getByText('이 기기')).toBeTruthy();
    expect(within(old).queryByText('이 기기')).toBeNull();
  });

  it('S16: 새 구독을 저장하지 못하면 저장소에 남은 옛 구독을 지운다 (새로고침한 뒤 옛 구독을 이 기기로 보지 않음)', async () => {
    storeThisDevice(41);
    vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => {
      throw new DOMException('The quota has been exceeded.', 'QuotaExceededError');
    });
    let registered = false;
    installFakeApi({
      'GET /api/me': me,
      'GET /api/push/vapid-public-key': { publicKey: VAPID_PUBLIC_KEY },
      'GET /api/me/push-subscriptions': () => json(devicePage(registered ? [device(41), device(42)] : [device(41)])),
      'POST /api/me/push-subscriptions': () => {
        registered = true;
        return json({ id: 42, createdAt: '2026-12-14T03:00:00Z' }, 201);
      },
    });
    installFakePush({ permission: 'granted', subscribed: false });

    renderRoute('/notifications');
    const enable = await screen.findByRole('button', { name: '알림 받기' });
    await waitFor(() => {
      expect(enable.hasAttribute('disabled')).toBe(false);
    });
    fireEvent.click(enable);

    expect(await screen.findByText('이 기기는 알림을 받고 있어요.')).toBeTruthy();
    expect(localStorage.getItem(THIS_DEVICE_KEY)).toBeNull();
  });

  it('S16: 저장하지 못한 이 기기 값은 다른 탭이 저장소의 이 기기 기억을 바꾸면 버리고 저장소를 따른다 (CodeRabbit #94)', async () => {
    const setItem = vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => {
      throw new DOMException('The quota has been exceeded.', 'QuotaExceededError');
    });
    let registered = false;
    installFakeApi({
      'GET /api/me': me,
      'GET /api/push/vapid-public-key': { publicKey: VAPID_PUBLIC_KEY },
      'GET /api/me/push-subscriptions': () => json(devicePage(registered ? [device(42)] : [])),
      'POST /api/me/push-subscriptions': () => {
        registered = true;
        return json({ id: 42, createdAt: '2026-12-14T03:00:00Z' }, 201);
      },
    });
    installFakePush({ permission: 'granted', subscribed: false });

    const { queryClient } = renderRoute('/notifications');
    const enable = await screen.findByRole('button', { name: '알림 받기' });
    await waitFor(() => {
      expect(enable.hasAttribute('disabled')).toBe(false);
    });
    fireEvent.click(enable);
    expect(await screen.findByText('이 기기는 알림을 받고 있어요.')).toBeTruthy();

    // 다른 탭이 저장소에 이 기기 기억을 새로 저장했다가(그 탭은 쓸 수 있음) 이 기기를 꺼 지웠다. 이 탭이 저장에 실패할 때
    // 저장소의 키를 지웠으므로, 다른 탭이 지우기만 해서는 이벤트가 오지 않는다(없는 키). 브라우저는 다른 탭에만 이벤트를 보낸다
    setItem.mockRestore();
    const saved = JSON.stringify({ userId: me.id, subscriptionId: 42 });
    act(() => {
      localStorage.setItem(THIS_DEVICE_KEY, saved);
      window.dispatchEvent(new StorageEvent('storage', { key: THIS_DEVICE_KEY, oldValue: null, newValue: saved }));
      localStorage.removeItem(THIS_DEVICE_KEY);
      window.dispatchEvent(new StorageEvent('storage', { key: THIS_DEVICE_KEY, oldValue: saved, newValue: null }));
    });
    // 이 탭으로 돌아와 기기 상태를 다시 읽는다
    await act(() => queryClient.invalidateQueries({ queryKey: pushDeviceKey }));

    expect(await screen.findByRole('button', { name: '알림 받기' })).toBeTruthy();
    const list = await screen.findByRole('list', { name: '알림을 받는 기기' });
    expect(within(list).queryByText('이 기기')).toBeNull();
  });

  it('S16: 등록한 뒤 이 기기 상태를 다시 읽는 중이어도 받는 중으로 보여 주고 알림 받기를 다시 보여 주지 않는다 (두 번 등록하지 않게)', async () => {
    let registered = false;
    installFakeApi({
      'GET /api/me': me,
      'GET /api/push/vapid-public-key': { publicKey: VAPID_PUBLIC_KEY },
      'GET /api/me/push-subscriptions': () => json(devicePage(registered ? [device(42)] : [])),
      'POST /api/me/push-subscriptions': () => {
        registered = true;
        return json({ id: 42, createdAt: '2026-12-14T03:00:00Z' }, 201);
      },
    });
    const push = installFakePush({ permission: 'granted', subscribed: false });
    // 등록한 뒤의 기기 상태 읽기는 끝나지 않는다(서비스 워커가 늦음)
    push.mocks.hasSubscription.mockImplementation(() =>
      registered ? new Promise<boolean>(() => undefined) : Promise.resolve(false),
    );

    renderRoute('/notifications');
    const enable = await screen.findByRole('button', { name: '알림 받기' });
    await waitFor(() => {
      expect(enable.hasAttribute('disabled')).toBe(false);
    });
    fireEvent.click(enable);

    expect(await screen.findByText('이 기기는 알림을 받고 있어요.')).toBeTruthy();
    expect(screen.queryByRole('button', { name: '알림 받기' })).toBeNull();
  });
});
