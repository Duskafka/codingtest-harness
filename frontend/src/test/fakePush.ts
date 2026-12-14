import { vi } from 'vitest';
import { pushDevice, type PermissionState, type PushSupport } from '../push/pushDevice';

/** 가짜 브라우저 구독 (PushSubscription.toJSON() 모양). 주소는 알려진 푸시 서비스(9.7, T28)처럼 보이게 한다. */
export const fakeSubscription = {
  endpoint: 'https://fcm.googleapis.com/fcm/send/fake-device',
  expirationTime: null,
  keys: { p256dh: 'BFakeP256dhKey', auth: 'fake-auth' },
} satisfies PushSubscriptionJSON;

/** 서버 VAPID 공개키 응답에 쓸 값 (65바이트 0x04로 시작하는 키의 base64url 모양이면 된다). */
export const VAPID_PUBLIC_KEY = `B${'A'.repeat(86)}`;

export interface FakePushOptions {
  support?: Partial<PushSupport>;
  permission?: PermissionState;
  /** 브라우저에 이미 구독이 있는지 */
  subscribed?: boolean;
  /** 권한을 물으면 사용자가 고를 답 */
  answer?: PermissionState;
  /** 푸시 서비스 등록이 실패하게 한다 */
  subscribeFails?: boolean;
  /** 테스트 알림 띄우기가 실패하게 한다 */
  notificationFails?: boolean;
}

/**
 * jsdom에는 서비스 워커·푸시가 없다. 화면이 브라우저에 기대는 일(pushDevice)을 가짜로 바꿔 끼운다.
 * vitest 설정의 restoreMocks가 테스트마다 되돌린다.
 */
export function installFakePush(options: FakePushOptions = {}) {
  const state = {
    permission: options.permission ?? 'default',
    subscribed: options.subscribed ?? false,
  };
  const mocks = {
    support: vi
      .spyOn(pushDevice, 'support')
      .mockReturnValue({ push: true, ios: false, standalone: false, ...options.support }),
    permission: vi.spyOn(pushDevice, 'permission').mockImplementation(() => state.permission),
    requestPermission: vi.spyOn(pushDevice, 'requestPermission').mockImplementation(() => {
      state.permission = options.answer ?? 'granted';
      return Promise.resolve(state.permission);
    }),
    hasSubscription: vi.spyOn(pushDevice, 'hasSubscription').mockImplementation(() => Promise.resolve(state.subscribed)),
    subscribe: vi.spyOn(pushDevice, 'subscribe').mockImplementation(() => {
      if (options.subscribeFails === true) {
        return Promise.reject(new DOMException('Registration failed - push service error', 'AbortError'));
      }
      state.subscribed = true;
      return Promise.resolve(fakeSubscription);
    }),
    unsubscribe: vi.spyOn(pushDevice, 'unsubscribe').mockImplementation(() => {
      state.subscribed = false;
      return Promise.resolve();
    }),
    showTestNotification: vi
      .spyOn(pushDevice, 'showTestNotification')
      .mockImplementation(() =>
        options.notificationFails === true ? Promise.reject(new TypeError('no permission')) : Promise.resolve(),
      ),
    register: vi.spyOn(pushDevice, 'register').mockResolvedValue(undefined),
  };
  return { state, mocks };
}
