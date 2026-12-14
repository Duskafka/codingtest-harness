import { useMutation, useQuery, useQueryClient, type QueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { api, ApiError, unwrap, type Schemas } from '../api/client';
import { pushDevice, type PermissionState, type PushSupport } from './pushDevice';
import { myDevice, thisDevice, type StoredDevice } from './thisDevice';

/**
 * 이 기기가 알림을 받는 상태 (화면 10과 가입 직후 칸이 함께 씀).
 * - `ios-browser`: iPhone·iPad 사파리 탭. 홈 화면에 추가한 앱에서만 받는다 (iOS 16.4+, [S30])
 * - `ios-update`: 홈 화면 앱인데도 웹 푸시가 없다 (iOS 16.4 전)
 * - `unsupported`: 웹 푸시가 없는 브라우저
 * - `checking`: 권한·구독을 읽는 중
 * - `denied`: 알림이 막혀 있다 (다시 물을 수 없어 브라우저 설정 안내)
 * - `default`: 아직 묻지 않았다
 * - `ready`: 권한은 있는데 이 사용자의 구독으로 등록하지 않았다
 * - `subscribed`: 이 기기로 이 사용자의 알림을 받는다
 */
export type DeviceState =
  | 'ios-browser'
  | 'ios-update'
  | 'unsupported'
  | 'checking'
  | 'denied'
  | 'default'
  | 'ready'
  | 'subscribed';

export interface DeviceReading {
  permission: PermissionState;
  hasSubscription: boolean;
  /** 이 기기로 기억한 이 사용자의 구독 (다른 사람이 등록한 것이면 null) */
  stored: StoredDevice | null;
}

export function deviceState(support: PushSupport, reading: DeviceReading | undefined): DeviceState {
  if (!support.push) {
    if (support.ios) {
      return support.standalone ? 'ios-update' : 'ios-browser';
    }
    return 'unsupported';
  }
  if (reading === undefined) {
    return 'checking';
  }
  if (reading.permission === 'denied') {
    return 'denied';
  }
  if (reading.permission === 'default') {
    return 'default';
  }
  return reading.hasSubscription && reading.stored !== null ? 'subscribed' : 'ready';
}

export const pushDeviceKey = ['push', 'device'] as const;
export const vapidKeyQueryKey = ['push', 'vapid-public-key'] as const;
/** 내 구독(기기) 목록. 로그아웃하면 'me'로 시작하는 다른 조회처럼 지워진다 (RootLayout). */
export const mySubscriptionsKey = ['me', 'push-subscriptions'] as const;

/** 알림 받기가 실패한 까닭. 화면이 안내 문장을 고른다. */
export type EnableFailure = 'denied' | 'dismissed' | 'push-service' | 'rejected' | 'server';

export class EnableError extends Error {
  readonly failure: EnableFailure;

  constructor(failure: EnableFailure) {
    super(failure);
    this.name = 'EnableError';
    this.failure = failure;
  }
}

/** 서버에 보낼 구독 (api.md 4.4: 브라우저 PushSubscription.toJSON() 그대로). 주소나 키가 없으면 푸시 서비스 등록이 덜 된 것이다. */
function subscriptionRequest(json: PushSubscriptionJSON): Schemas['SubscriptionRequest'] {
  const p256dh = json.keys?.p256dh;
  const auth = json.keys?.auth;
  if (json.endpoint === undefined || p256dh === undefined || auth === undefined) {
    throw new EnableError('push-service');
  }
  return json as Schemas['SubscriptionRequest'];
}

async function invalidatePush(queryClient: QueryClient): Promise<void> {
  await Promise.all([
    queryClient.invalidateQueries({ queryKey: pushDeviceKey }),
    queryClient.invalidateQueries({ queryKey: mySubscriptionsKey }),
  ]);
}

/**
 * 이 기기를 알림 받는 기기로 등록하고 상태를 읽는다. 알림 설정 화면은 내 구독 목록을 넘겨 '이 기기'가 서버에 있는지도 본다.
 * 권한은 사용자가 버튼을 눌렀을 때만 묻는다(5.8 '권한 요청은 첫 방문이 아니라'). 그래서 이 훅은 화면을 열 때 권한을 묻거나
 * 서버에 등록하지 않는다. 버튼을 누를 수 있게 VAPID 공개키만 미리 받아 둔다(사파리는 누른 바로 그 처리 안에서 권한을 물어야 하고,
 * 누른 뒤 키를 받느라 늦어지면 묻지 못할 수 있다).
 */
export function usePushDevice(userId: number, serverList?: Schemas['PagedModelSubscriptionItemResponse']) {
  const queryClient = useQueryClient();
  const [support] = useState(() => pushDevice.support());
  const reading = useQuery({
    queryKey: [...pushDeviceKey, userId],
    queryFn: async (): Promise<DeviceReading> => ({
      permission: pushDevice.permission(),
      hasSubscription: await pushDevice.hasSubscription(),
      stored: myDevice(userId),
    }),
    enabled: support.push,
    // 사용자가 브라우저 설정에서 권한을 바꾸고 돌아올 수 있다. 화면을 다시 보면 바로 다시 읽는다
    staleTime: 0,
  });
  const stored = reading.data?.stored ?? null;
  // 기억한 구독이 서버 목록에 없으면(다른 기기에서 해제함) 받는 중으로 보지 않는다. 목록이 한 페이지에 다 왔을 때만 가른다
  const missing =
    stored !== null &&
    serverList !== undefined &&
    serverList.content.length >= serverList.page.totalElements &&
    !serverList.content.some((item) => item.id === stored.subscriptionId);
  const state = deviceState(support, reading.data && { ...reading.data, stored: missing ? null : stored });
  const vapidKey = useQuery({
    queryKey: vapidKeyQueryKey,
    queryFn: async () => unwrap(await api.GET('/api/push/vapid-public-key')).publicKey,
    enabled: state === 'default' || state === 'ready',
    // 한 번 만들면 바꾸지 않는 키다 (5.8)
    staleTime: Infinity,
  });
  const enable = useMutation({
    mutationFn: async ({ permission, key }: { permission: Promise<PermissionState>; key: string }) => {
      const answer = await permission;
      if (answer !== 'granted') {
        throw new EnableError(answer === 'denied' ? 'denied' : 'dismissed');
      }
      let subscription: PushSubscriptionJSON;
      try {
        subscription = await pushDevice.subscribe(key);
      } catch {
        throw new EnableError('push-service');
      }
      const result = await api.POST('/api/me/push-subscriptions', { body: subscriptionRequest(subscription) });
      if (!result.response.ok) {
        // 400: 알려진 푸시 서비스가 아니거나 키 형식이 틀림 (9.7, T28)
        throw new EnableError(result.response.status === 400 ? 'rejected' : 'server');
      }
      const saved = unwrap(result);
      thisDevice.save({ userId, subscriptionId: saved.id });
      return saved;
    },
    onSettled: () => invalidatePush(queryClient),
  });

  /**
   * 알림 받기. 버튼의 onClick에서 바로 부른다. 권한은 여기서(누른 그 처리 안에서) 묻고, 나머지는 그 답을 기다려 이어 한다.
   * 공개키를 아직 받지 못했으면 아무것도 하지 않는다(버튼이 꺼져 있다).
   */
  function start(): void {
    const key = vapidKey.data;
    if (key === undefined || enable.isPending) {
      return;
    }
    const permission: Promise<PermissionState> =
      pushDevice.permission() === 'granted' ? Promise.resolve('granted') : pushDevice.requestPermission();
    enable.mutate({ permission, key });
  }

  const failure = enable.error instanceof EnableError ? enable.error.failure : enable.isError ? 'server' : null;
  return {
    support,
    state,
    stored: missing ? null : stored,
    /** 공개키를 받아 알림 받기를 누를 수 있다 */
    canStart: vapidKey.data !== undefined && !enable.isPending,
    keyFailed: vapidKey.isError,
    retryKey: () => void vapidKey.refetch(),
    start,
    starting: enable.isPending,
    started: enable.isSuccess,
    failure,
  };
}

/**
 * 서버에서 내 구독 하나를 지운다(이미 없으면 그대로 둠). 이 기기의 구독이면 브라우저 구독도 해제하고 기억한 것도 지운다.
 * 서버에서 지우지 못하면 던진다(그때는 브라우저 구독을 그대로 둔다).
 */
export async function removeSubscription(userId: number, subscriptionId: number): Promise<void> {
  const result = await api.DELETE('/api/me/push-subscriptions/{id}', { params: { path: { id: subscriptionId } } });
  if (!result.response.ok && result.response.status !== 404) {
    throw ApiError.from(result.response, result.error);
  }
  if (myDevice(userId)?.subscriptionId === subscriptionId) {
    try {
      await pushDevice.unsubscribe();
    } finally {
      thisDevice.clear();
    }
  }
}

export function useRemoveSubscription(userId: number) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (subscriptionId: number) => removeSubscription(userId, subscriptionId),
    onSettled: () => invalidatePush(queryClient),
  });
}

/**
 * 로그아웃 전에 이 기기의 알림을 끊는다 (사람이 정함 2026-12-14 "로그아웃 전에 이 기기 구독 지움"). 같은 기기를 다른 사람이 써도
 * 앞 사람의 알림이 뜨지 않게 한다. 하나하나 최선으로 하고 실패해도 던지지 않는다(로그아웃은 막지 않음).
 * 서버에서 지우지 못해도 브라우저 구독을 해제하면 푸시 서비스가 404·410을 줘 서버도 다음 발송 때 지운다 (5.8).
 * 기억한 구독이 다른 사람의 것이면 서버에는 보내지 않는다(그 사람의 id라 404).
 */
export async function forgetThisDevice(userId: number): Promise<void> {
  const stored = myDevice(userId);
  if (stored !== null) {
    try {
      await api.DELETE('/api/me/push-subscriptions/{id}', { params: { path: { id: stored.subscriptionId } } });
    } catch {
      // 네트워크 오류. 아래 브라우저 구독 해제로 끊긴다
    }
  }
  try {
    await pushDevice.unsubscribe();
  } catch {
    // 이미 해제됐거나 서비스 워커가 없다
  }
  thisDevice.clear();
}
