import { afterEach, describe, expect, it, vi } from 'vitest';
import { base64UrlToBytes, detectSupport, pushDevice, type SupportEnvironment } from './pushDevice';

const IPHONE_SAFARI =
  'Mozilla/5.0 (iPhone; CPU iPhone OS 18_2 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.2 Mobile/15E148 Safari/604.1';
const IPAD_DESKTOP_MODE =
  'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.2 Safari/605.1.15';
const ANDROID_CHROME =
  'Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Mobile Safari/537.36';

function env(overrides: Partial<SupportEnvironment>): SupportEnvironment {
  return {
    userAgent: ANDROID_CHROME,
    maxTouchPoints: 0,
    standalone: false,
    hasServiceWorker: true,
    hasPushManager: true,
    hasNotification: true,
    ...overrides,
  };
}

afterEach(() => {
  Reflect.deleteProperty(navigator, 'serviceWorker');
});

describe('이 기기가 알림을 받을 수 있는지 (S16 만들 것 4)', () => {
  it('S16: 서비스 워커·PushManager·Notification이 모두 있어야 웹 푸시를 받을 수 있다', () => {
    expect(detectSupport(env({})).push).toBe(true);
    expect(detectSupport(env({ hasPushManager: false })).push).toBe(false);
    expect(detectSupport(env({ hasServiceWorker: false })).push).toBe(false);
    expect(detectSupport(env({ hasNotification: false })).push).toBe(false);
  });

  it('S16: iPhone 사파리 탭은 웹 푸시가 없고, iPhone인지와 홈 화면 앱인지를 알려 준다 (iOS 16.4+ 홈 화면 앱만, [S30])', () => {
    expect(
      detectSupport(env({ userAgent: IPHONE_SAFARI, maxTouchPoints: 5, hasPushManager: false, hasNotification: false })),
    ).toEqual({ push: false, ios: true, standalone: false });
    expect(detectSupport(env({ userAgent: IPHONE_SAFARI, maxTouchPoints: 5, standalone: true }))).toEqual({
      push: true,
      ios: true,
      standalone: true,
    });
  });

  it('S16: 데스크톱 모드 iPad(맥 사파리 User-Agent + 터치)도 iOS로 본다. 터치가 없는 맥은 iOS가 아니다', () => {
    expect(detectSupport(env({ userAgent: IPAD_DESKTOP_MODE, maxTouchPoints: 5 })).ios).toBe(true);
    expect(detectSupport(env({ userAgent: IPAD_DESKTOP_MODE, maxTouchPoints: 0 })).ios).toBe(false);
    expect(detectSupport(env({})).ios).toBe(false);
  });

  it('S16: VAPID 공개키(base64url)를 applicationServerKey 바이트로 바꾼다 (api.md 4.4 웹 푸시 구독)', () => {
    expect(Array.from(base64UrlToBytes('BP8A-_8'))).toEqual([0x04, 0xff, 0x00, 0xfb, 0xff]);
    expect(base64UrlToBytes(`B${'A'.repeat(86)}`)).toHaveLength(65);
  });
});

describe('서비스 워커 등록 (S16 만들 것 3)', () => {
  it('S16: /sw.js를 범위 /로, HTTP 캐시를 거치지 않게(updateViaCache none) 등록한다', async () => {
    const register = vi.fn(() => Promise.resolve({}));
    Object.defineProperty(navigator, 'serviceWorker', { value: { register }, configurable: true });

    await pushDevice.register();

    expect(register).toHaveBeenCalledWith('/sw.js', { scope: '/', updateViaCache: 'none' });
  });

  it('S16: 서비스 워커가 없는 브라우저에서는 등록하지 않고, 등록이 실패해도 화면을 멈추지 않는다', async () => {
    await expect(pushDevice.register()).resolves.toBeUndefined();

    Object.defineProperty(navigator, 'serviceWorker', {
      value: { register: vi.fn(() => Promise.reject(new Error('SecurityError'))) },
      configurable: true,
    });
    await expect(pushDevice.register()).resolves.toBeUndefined();
  });

  it('S16: 테스트 알림은 이 기기 안에서 띄우고, 다시 눌러도 앞 알림을 조용히 바꿔 끼우지 않는다 (tag 없음)', async () => {
    const showNotification = vi.fn(() => Promise.resolve());
    const registration = { showNotification };
    Object.defineProperty(navigator, 'serviceWorker', {
      value: { getRegistration: vi.fn(() => Promise.resolve(registration)), ready: Promise.resolve(registration), register: vi.fn() },
      configurable: true,
    });

    await pushDevice.showTestNotification();

    expect(showNotification).toHaveBeenCalledWith('studybot 테스트 알림', {
      body: '이 기기에서 알림이 이렇게 보여요.',
      icon: '/icons/icon-192.png',
      data: { url: '/notifications' },
    });
  });

  it('S16: 서비스 워커가 없는 브라우저에서 구독 해제·확인은 아무것도 하지 않는다 (로그아웃이 막히지 않게)', async () => {
    await expect(pushDevice.unsubscribe()).resolves.toBeUndefined();
    await expect(pushDevice.hasSubscription()).resolves.toBe(false);
  });
});
