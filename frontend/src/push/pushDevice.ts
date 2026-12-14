/**
 * 브라우저 웹 푸시에 기대는 일 (S16 만들 것 3·4, 5.8). 화면은 서비스 워커·Notification·PushManager를 여기서만 부른다.
 * jsdom에는 이것들이 없어 테스트가 이 객체의 메서드를 가짜로 바꿔 끼운다 (src/test/fakePush.ts, browser.ts와 같은 방식).
 */

/** 이 브라우저가 웹 푸시를 받을 수 있는지와, iPhone 안내에 쓰는 것. */
export interface PushSupport {
  /** 서비스 워커·PushManager·Notification이 모두 있다 */
  push: boolean;
  /** iPhone·iPad (데스크톱 모드 iPad 포함). 웹 푸시는 iOS 16.4+에서 홈 화면에 추가한 앱으로만 받는다 [S30] */
  ios: boolean;
  /** 홈 화면에 추가한 앱으로 열렸다 */
  standalone: boolean;
}

export type PermissionState = 'default' | 'granted' | 'denied';

export interface SupportEnvironment {
  userAgent: string;
  maxTouchPoints: number;
  standalone: boolean;
  hasServiceWorker: boolean;
  hasPushManager: boolean;
  hasNotification: boolean;
}

/** 서비스 워커 주소. 범위가 /여야 모든 화면을 다루므로 루트에 둔다 (public/sw.js, 이름에 해시 없음). */
export const SERVICE_WORKER_URL = '/sw.js';

/** 기기 안에서만 띄우는 테스트 알림 (사람이 정함 2026-12-12 "기기 안에서만 띄우기"). 누르면 알림 설정으로 돌아온다. */
export const TEST_NOTIFICATION = {
  title: 'studybot 테스트 알림',
  body: '이 기기에서 알림이 이렇게 보여요.',
  url: '/notifications',
} as const;

export function detectSupport(env: SupportEnvironment): PushSupport {
  // iPadOS 13+는 데스크톱 사파리 User-Agent(Macintosh)를 보낸다. 터치가 있는 '맥'은 iPad로 본다
  const ios = /iPhone|iPad|iPod/.test(env.userAgent) || (env.userAgent.includes('Macintosh') && env.maxTouchPoints > 1);
  return {
    push: env.hasServiceWorker && env.hasPushManager && env.hasNotification,
    ios,
    standalone: env.standalone,
  };
}

/** VAPID 공개키(base64url, api.md 4.4)를 pushManager.subscribe의 applicationServerKey 바이트로. */
export function base64UrlToBytes(value: string): Uint8Array<ArrayBuffer> {
  const base64 = value.replace(/-/g, '+').replace(/_/g, '/');
  const padded = base64 + '='.repeat((4 - (base64.length % 4)) % 4);
  const binary = atob(padded);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i += 1) {
    bytes[i] = binary.charCodeAt(i);
  }
  return bytes;
}

function hasServiceWorker(): boolean {
  return 'serviceWorker' in navigator;
}

function isStandalone(): boolean {
  const iosStandalone = (navigator as Navigator & { standalone?: boolean }).standalone === true;
  const displayStandalone =
    typeof window.matchMedia === 'function' && window.matchMedia('(display-mode: standalone)').matches;
  return iosStandalone || displayStandalone;
}

/** 등록된 서비스 워커. 없으면(등록 전·지원 안 함) undefined. 읽기만 하는 일은 기다리지 않고 이것을 본다. */
async function currentRegistration(): Promise<ServiceWorkerRegistration | undefined> {
  if (!hasServiceWorker()) {
    return undefined;
  }
  return navigator.serviceWorker.getRegistration('/');
}

/** 구독·알림처럼 켜진 서비스 워커가 있어야 하는 일. 아직 없으면 등록하고 켜질 때까지 기다린다. */
async function activeRegistration(): Promise<ServiceWorkerRegistration> {
  if ((await currentRegistration()) === undefined) {
    await navigator.serviceWorker.register(SERVICE_WORKER_URL, { scope: '/', updateViaCache: 'none' });
  }
  return navigator.serviceWorker.ready;
}

export const pushDevice = {
  support(): PushSupport {
    return detectSupport({
      userAgent: navigator.userAgent,
      maxTouchPoints: navigator.maxTouchPoints,
      standalone: isStandalone(),
      hasServiceWorker: hasServiceWorker(),
      hasPushManager: 'PushManager' in window,
      hasNotification: 'Notification' in window,
    });
  },

  permission(): PermissionState {
    return Notification.permission;
  },

  /** 알림 권한을 묻는다. 사파리는 버튼을 누른 그 처리 안에서 불러야 한다 (5.8 iPhone). */
  requestPermission(): Promise<PermissionState> {
    return Notification.requestPermission();
  },

  /** 이 브라우저에 푸시 구독이 있는지. */
  async hasSubscription(): Promise<boolean> {
    const registration = await currentRegistration();
    if (registration === undefined) {
      return false;
    }
    return (await registration.pushManager.getSubscription()) !== null;
  },

  /** 푸시 서비스에 구독한다. 이미 같은 키로 구독했으면 그 구독을 준다. 서버에 보낼 모양(toJSON)으로 돌려준다. */
  async subscribe(applicationServerKey: string): Promise<PushSubscriptionJSON> {
    const registration = await activeRegistration();
    const subscription = await registration.pushManager.subscribe({
      userVisibleOnly: true,
      applicationServerKey: base64UrlToBytes(applicationServerKey),
    });
    return subscription.toJSON();
  },

  /** 이 브라우저의 푸시 구독을 해제한다. 해제하면 푸시 서비스가 404·410을 줘 서버도 다음 발송 때 지운다 (5.8). */
  async unsubscribe(): Promise<void> {
    const registration = await currentRegistration();
    const subscription = await registration?.pushManager.getSubscription();
    await subscription?.unsubscribe();
  },

  /**
   * 서버를 거치지 않고 이 기기 안에서 알림을 띄운다 (사람이 정함 2026-12-12). 서비스 워커 알림처럼 tag를 두지 않아, 다시 눌러도
   * 앞 알림을 소리 없이 바꿔 끼우지 않고 새로 뜬다.
   */
  async showTestNotification(): Promise<void> {
    const registration = await activeRegistration();
    await registration.showNotification(TEST_NOTIFICATION.title, {
      body: TEST_NOTIFICATION.body,
      icon: '/icons/icon-192.png',
      data: { url: TEST_NOTIFICATION.url },
    });
  },

  /**
   * 서비스 워커를 등록한다. 앱을 시작할 때 부른다(권한은 묻지 않음). sw.js가 HTTP 캐시를 거치지 않게 updateViaCache 'none'으로 한다
   * (S16 수용 기준 'sw.js는 캐시하지 않고'). 지원하지 않거나 실패해도 화면은 그대로 쓴다.
   */
  async register(): Promise<void> {
    if (!hasServiceWorker()) {
      return;
    }
    try {
      await navigator.serviceWorker.register(SERVICE_WORKER_URL, { scope: '/', updateViaCache: 'none' });
    } catch {
      // 알림만 못 받는다. 알림 설정 화면이 지원 여부를 따로 보여 준다
    }
  },
};
