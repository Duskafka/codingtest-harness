import { describe, expect, it, vi } from 'vitest';
import swSource from '../../public/sw.js?raw';

const ORIGIN = 'https://studybot.example';

type Listener = (event: unknown) => void;

interface FakeWindow {
  url: string;
  focus: ReturnType<typeof vi.fn>;
}

/** public/sw.js를 가짜 서비스 워커 전역(self)에서 돌린다. 브라우저 없이 리스너를 불러 본다. */
function loadServiceWorker(windows: FakeWindow[] = []) {
  const listeners = new Map<string, Listener[]>();
  const self = {
    location: { origin: ORIGIN },
    addEventListener: (type: string, listener: Listener) => {
      listeners.set(type, [...(listeners.get(type) ?? []), listener]);
    },
    skipWaiting: vi.fn(() => Promise.resolve()),
    registration: { showNotification: vi.fn<(title: string, options?: NotificationOptions) => Promise<void>>(() => Promise.resolve()) },
    clients: {
      claim: vi.fn(() => Promise.resolve()),
      matchAll: vi.fn(() => Promise.resolve(windows)),
      openWindow: vi.fn(() => Promise.resolve(null)),
    },
  };
  // 서비스 워커 파일은 번들하지 않는 고정 주소 파일이라 모듈로 가져올 수 없다. 원문을 가짜 전역에서 실행한다 (테스트 전용)
  // eslint-disable-next-line @typescript-eslint/no-implied-eval
  const run = new Function('self', 'URL', swSource) as (self: unknown, url: typeof URL) => void;
  run(self, URL);

  /** 이벤트를 보내고 waitUntil에 넘긴 일이 끝날 때까지 기다린다. */
  async function dispatch(type: string, event: Record<string, unknown> = {}) {
    const pending: Promise<unknown>[] = [];
    const full = { ...event, waitUntil: (promise: Promise<unknown>) => pending.push(promise) };
    for (const listener of listeners.get(type) ?? []) {
      listener(full);
    }
    await Promise.all(pending);
  }
  return { self, listeners, dispatch };
}

function pushData(payload: unknown) {
  const text = typeof payload === 'string' ? payload : JSON.stringify(payload);
  return {
    text: () => text,
    json: () => JSON.parse(text) as unknown,
  };
}

function clickEvent(data: unknown) {
  return { notification: { data, close: vi.fn() } };
}

describe('서비스 워커 (S16 만들 것 3)', () => {
  it('S16: push를 받으면 payload의 제목·본문으로 알림을 띄우고, 누를 때 열 url을 알림에 담는다 (5.8)', async () => {
    const sw = loadServiceWorker();

    await sw.dispatch('push', {
      data: pushData({ type: 'REMINDER', title: '알고리즘 아침반', body: '오늘 1문제 남았어요, 24:00 마감', url: '/studies/3/today' }),
    });

    expect(sw.self.registration.showNotification).toHaveBeenCalledWith('알고리즘 아침반', {
      body: '오늘 1문제 남았어요, 24:00 마감',
      icon: '/icons/icon-192.png',
      data: { url: '/studies/3/today' },
    });
  });

  it('S16: 날마다 같은 화면을 여는 알림이 다시 와도 앞 알림을 조용히 바꿔 끼우지 않는다 (tag 없음, 5.8 "빠지는 건 안 돼요")', async () => {
    const sw = loadServiceWorker();
    const reminder = { type: 'REMINDER', title: '알고리즘 아침반', body: '오늘 1문제 남았어요, 24:00 마감', url: '/studies/3/today' };

    await sw.dispatch('push', { data: pushData(reminder) });
    await sw.dispatch('push', { data: pushData({ ...reminder, body: '오늘 2문제 남았어요, 24:00 마감' }) });

    const calls = vi.mocked(sw.self.registration.showNotification).mock.calls;
    expect(calls).toHaveLength(2);
    for (const [, options] of calls) {
      expect(options).not.toHaveProperty('tag');
    }
  });

  it('S16: payload가 없거나 깨졌으면 기본 알림을 띄운다 (userVisibleOnly 구독은 받을 때마다 알림을 보여야 한다)', async () => {
    const sw = loadServiceWorker();

    await sw.dispatch('push', { data: null });
    await sw.dispatch('push', { data: pushData('{not json') });
    await sw.dispatch('push', { data: pushData({ title: 3, body: null }) });

    expect(sw.self.registration.showNotification).toHaveBeenCalledTimes(3);
    for (const call of sw.self.registration.showNotification.mock.calls as unknown[][]) {
      expect(call[0]).toBe('studybot');
      expect(call[1]).toMatchObject({ body: '새 알림이 있어요.', data: { url: '/' } });
    }
  });

  it('S16: 알림을 누르면 알림을 닫고, 그 화면이 열린 창이 없으면 payload의 url을 새 창으로 연다', async () => {
    const sw = loadServiceWorker([{ url: `${ORIGIN}/`, focus: vi.fn() }]);
    const event = clickEvent({ url: '/studies/3/days/2026-12-13' });

    await sw.dispatch('notificationclick', event);

    expect(event.notification.close).toHaveBeenCalled();
    expect(sw.self.clients.matchAll).toHaveBeenCalledWith({ type: 'window', includeUncontrolled: true });
    expect(sw.self.clients.openWindow).toHaveBeenCalledWith('/studies/3/days/2026-12-13');
  });

  it('S16: 그 화면이 이미 열린 창이 있으면 새로 열지 않고 그 창을 앞으로 가져온다', async () => {
    const opened = { url: `${ORIGIN}/studies/3/today`, focus: vi.fn(() => Promise.resolve()) };
    const sw = loadServiceWorker([{ url: `${ORIGIN}/`, focus: vi.fn() }, opened]);

    await sw.dispatch('notificationclick', clickEvent({ url: '/studies/3/today' }));

    expect(opened.focus).toHaveBeenCalled();
    expect(sw.self.clients.openWindow).not.toHaveBeenCalled();
  });

  it.each([
    ['다른 출처 주소', 'https://evil.example/phish'],
    ['프로토콜 상대 주소', '//evil.example/phish'],
    ['정리하면 //로 시작하는 경로', '/.//evil.example/phish'],
    ['같은 출처인데 경로가 //로 시작하는 주소', `${ORIGIN}//evil.example/phish`],
    ['javascript: 주소', 'javascript:alert(1)'],
    ['url 없음', undefined],
  ])('S16: 누를 때 열 url이 같은 출처 경로가 아니면(%s) 홈(/)을 연다', async (_name, url) => {
    const sw = loadServiceWorker();

    await sw.dispatch('notificationclick', clickEvent(url === undefined ? null : { url }));

    expect(sw.self.clients.openWindow).toHaveBeenCalledWith('/');
  });

  it('S16: 새 서비스 워커는 기다리지 않고 바로 넘겨받는다 (캐시가 없어 옛 화면이 남지 않는다)', async () => {
    const sw = loadServiceWorker();

    await sw.dispatch('install');
    await sw.dispatch('activate');

    expect(sw.self.skipWaiting).toHaveBeenCalled();
    expect(sw.self.clients.claim).toHaveBeenCalled();
  });

  it('S16: 서비스 워커는 요청을 가로채지 않는다 (오프라인 캐시 없음, frontend.md 7장)', () => {
    const sw = loadServiceWorker();

    expect(sw.listeners.has('fetch')).toBe(false);
    expect(swSource).not.toMatch(/caches\./);
  });
});
