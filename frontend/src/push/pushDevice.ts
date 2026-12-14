/** 뼈대 (테스트 먼저). 구현은 다음 커밋. */
export interface PushSupport {
  push: boolean;
  ios: boolean;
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

export const SERVICE_WORKER_URL = '/sw.js';

export function detectSupport(_env: SupportEnvironment): PushSupport {
  return { push: false, ios: false, standalone: false };
}

export function base64UrlToBytes(_value: string): Uint8Array {
  return new Uint8Array();
}

export const pushDevice = {
  support(): PushSupport {
    return { push: false, ios: false, standalone: false };
  },
  permission(): PermissionState {
    return 'default';
  },
  requestPermission(): Promise<PermissionState> {
    return Promise.resolve('default');
  },
  hasSubscription(): Promise<boolean> {
    return Promise.resolve(false);
  },
  subscribe(_applicationServerKey: string): Promise<PushSubscriptionJSON> {
    return Promise.reject(new Error('아직 없음'));
  },
  unsubscribe(): Promise<void> {
    return Promise.resolve();
  },
  showTestNotification(): Promise<void> {
    return Promise.resolve();
  },
  register(): Promise<void> {
    return Promise.resolve();
  },
};
