import { useIsMutating, useMutation, useQuery, useQueryClient, type QueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { api, ApiError, unwrap, type Schemas } from '../api/client';
import { meQueryKey, signOutKey, type Me } from '../auth/useMe';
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
/** 알림 등록 mutation 키. 등록하는 동안 로그아웃을 막는 데 쓴다 (사람이 정함 2026-12-14 "서로 막기", RootLayout). */
export const pushEnableKey = ['push', 'enable'] as const;

/** 내 구독 목록 한 페이지의 크기 (api.md 4.4: 최대 50). 기기가 이보다 많은 사람은 드물어 첫 페이지만 본다. */
export const MY_SUBSCRIPTIONS_PAGE_SIZE = 50;

type SubscriptionList = Schemas['PagedModelSubscriptionItemResponse'];

/**
 * 내 구독 목록 조회. 알림 설정 화면이 받고, 다른 화면(가입 직후 칸)은 요청하지 않고 캐시에 있는 것만 본다(usePushDevice).
 * 그래서 알림 설정에서 '이 기기 구독이 서버에 없음'을 확인했으면 다른 화면도 같은 판단을 쓴다 (CodeRabbit #94).
 * 알림 설정을 떠난 뒤 기본 정리 시간(5분)이 지나도 그 판단을 잊지 않게 캐시에서 지우지 않는다. 로그아웃하면 지운다(RootLayout).
 */
export const mySubscriptionsQuery = {
  queryKey: mySubscriptionsKey,
  gcTime: Infinity,
  queryFn: async (): Promise<SubscriptionList> =>
    unwrap(
      await api.GET('/api/me/push-subscriptions', { params: { query: { page: 0, size: MY_SUBSCRIPTIONS_PAGE_SIZE } } }),
    ),
};

/** 로그아웃 전 이 기기 구독 지우기를 기다리는 최대 시간 (사람이 정함 2026-12-14 "2초", 초대 화면 MY_STUDY_IDS_WAIT_MS와 같음). */
export const FORGET_DEVICE_WAIT_MS = 2000;

/** 알림 받기가 실패한 까닭. 화면이 안내 문장을 고른다. */
export type EnableFailure =
  | 'denied'
  | 'dismissed'
  | 'push-service'
  | 'rejected'
  | 'too-many-devices'
  | 'too-often'
  | 'server';

/** 서버가 등록을 거절한 까닭. 400은 알려진 푸시 서비스가 아니거나 키 형식이 틀린 것이다 (9.7, T28). */
function registerFailure(error: ApiError): EnableFailure {
  if (error.code === 'PUSH_SUBSCRIPTION_LIMIT_REACHED') {
    return 'too-many-devices';
  }
  if (error.status === 429) {
    return 'too-often';
  }
  return error.status === 400 ? 'rejected' : 'server';
}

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

/** 이 기기 상태와 내 구독 목록을 다시 읽게 한다. 로그아웃이 실패했을 때도 부른다(그 전에 이 기기 구독을 지웠다, RootLayout). */
export async function invalidatePush(queryClient: QueryClient): Promise<void> {
  await Promise.all([
    queryClient.invalidateQueries({ queryKey: pushDeviceKey }),
    queryClient.invalidateQueries({ queryKey: mySubscriptionsKey }),
  ]);
}

/**
 * 등록한 구독을 캐시에 있는 내 구독 목록에 바로 더한다. 목록을 다시 받는 동안 옛 목록 때문에 방금 등록한 이 기기를
 * '서버에 없음'으로 보지 않게 한다. 캐시에 목록이 없으면 그대로 둔다.
 */
function withSubscription(list: SubscriptionList | undefined, saved: Schemas['SubscriptionResponse']): SubscriptionList | undefined {
  if (list === undefined || list.content.some((item) => item.id === saved.id)) {
    return list;
  }
  const item = { id: saved.id, createdAt: saved.createdAt, lastSuccessAt: null, userAgent: navigator.userAgent };
  return { content: [...list.content, item], page: { ...list.page, totalElements: list.page.totalElements + 1 } };
}

/**
 * 이 기기를 알림 받는 기기로 등록하고 상태를 읽는다. 캐시에 내 구독 목록이 있으면(알림 설정 화면이 받음) '이 기기'가 서버에 있는지도 본다.
 * 권한은 사용자가 버튼을 눌렀을 때만 묻는다(5.8 '권한 요청은 첫 방문이 아니라'). 그래서 이 훅은 화면을 열 때 권한을 묻거나
 * 서버에 등록하지 않는다. 버튼을 누를 수 있게 VAPID 공개키만 미리 받아 둔다(사파리는 누른 바로 그 처리 안에서 권한을 물어야 하고,
 * 누른 뒤 키를 받느라 늦어지면 묻지 못할 수 있다).
 */
export function usePushDevice(userId: number) {
  const queryClient = useQueryClient();
  const [support] = useState(() => pushDevice.support());
  // 로그아웃하는 동안에는 등록하지 않는다. 로그아웃 뒤에 앞 사용자의 구독이 남지 않게 한다 (사람이 정함 2026-12-14 "서로 막기")
  const signingOut = useIsMutating({ mutationKey: signOutKey }) > 0;
  // 목록은 여기서 요청하지 않는다(가입 직후 칸이 렌더할 때 서버를 부르지 않음). 알림 설정 화면이 받은 캐시만 본다
  const serverList = useQuery({ ...mySubscriptionsQuery, enabled: false }).data;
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
    mutationKey: pushEnableKey,
    mutationFn: async ({ permission, key }: { permission: Promise<PermissionState>; key: string }) => {
      const answer = await permission;
      if (answer !== 'granted') {
        throw new EnableError(answer === 'denied' ? 'denied' : 'dismissed');
      }
      // 권한을 묻는 사이 사용자가 바뀌었으면 그만둔다. 누른 사람의 화면은 이미 사라졌고, 누르지 않은 사람의 구독이 되지 않게 한다
      const now = queryClient.getQueryData<Me | null>(meQueryKey);
      if (now !== undefined && now?.id !== userId) {
        throw new EnableError('dismissed');
      }
      // 앞사람의 구독을 해제하는 중이면 끝난 뒤에 구독한다. 새 구독까지 해제하지 않게 한다
      await forgetPreviousUser(userId);
      let subscription: PushSubscriptionJSON;
      try {
        subscription = await pushDevice.subscribe(key);
      } catch {
        throw new EnableError('push-service');
      }
      const result = await api.POST('/api/me/push-subscriptions', { body: subscriptionRequest(subscription) });
      if (!result.response.ok) {
        throw new EnableError(registerFailure(ApiError.from(result.response, result.error)));
      }
      const saved = unwrap(result);
      thisDevice.save({ userId, subscriptionId: saved.id });
      queryClient.setQueryData<SubscriptionList>(mySubscriptionsKey, (list) => withSubscription(list, saved));
      // 다시 읽기 전에도 바로 받는 중으로 보이게 이 기기 상태를 캐시에 넣는다. 앞서 시작한 읽기가 늦게 와 덮어쓰지 않게 먼저 취소한다
      const readingKey = [...pushDeviceKey, userId];
      await queryClient.cancelQueries({ queryKey: readingKey });
      queryClient.setQueryData<DeviceReading>(readingKey, {
        permission: 'granted',
        hasSubscription: true,
        stored: { userId, subscriptionId: saved.id },
      });
      return saved;
    },
    // 다시 읽기는 기다리지 않는다. 등록 쓰기가 끝나면 이 mutation도 끝나 로그아웃을 다시 누를 수 있다
    // (서로 막기는 등록 쓰기까지, CodeRabbit #94)
    onSettled: () => {
      void invalidatePush(queryClient);
    },
  });

  /**
   * 알림 받기. 버튼의 onClick에서 바로 부른다. 권한은 여기서(누른 그 처리 안에서) 묻고, 나머지는 그 답을 기다려 이어 한다.
   * 공개키를 아직 받지 못했으면 아무것도 하지 않는다(버튼이 꺼져 있다).
   */
  function start(): void {
    const key = vapidKey.data;
    if (key === undefined || enable.isPending || queryClient.isMutating({ mutationKey: signOutKey }) > 0) {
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
    /** 공개키를 받아 알림 받기를 누를 수 있다(로그아웃하는 중이 아님) */
    canStart: vapidKey.data !== undefined && !enable.isPending && !signingOut,
    keyFailed: vapidKey.isError,
    retryKey: () => void vapidKey.refetch(),
    /** 이 기기의 권한·구독을 읽지 못했다(아직 읽은 값이 없음). 계속 '확인 중'으로 두지 않고 알린다 (CodeRabbit #94) */
    readFailed: reading.isError && reading.data === undefined,
    retryRead: () => void reading.refetch(),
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

let forgettingPreviousUser: Promise<boolean> | null = null;

/**
 * 이 기기로 기억한 구독이 다른 사람의 것이면 브라우저 구독을 해제한다 (S16 후속, 사람이 정함 2026-12-27). 로그아웃하지 않고 세션이 끝난 앞사람의
 * 알림이 지금 사용자에게 뜨지 않게 한다. 남의 구독이라 서버에는 보내지 않는다(404). 해제하면 푸시 서비스가 404·410을 줘 서버도 다음 발송 때
 * 지운다 (5.8). 해제하지 못하면 기억을 남겨 다음에 다시 한다. 누구의 것인지 기억이 없는 구독은 가를 수 없어 그대로 둔다.
 * 해제했으면 true. 던지지 않고, 하는 중에 다시 부르면 같은 것을 기다린다.
 */
export function forgetPreviousUser(userId: number): Promise<boolean> {
  forgettingPreviousUser ??= unsubscribePreviousUser(userId).finally(() => {
    forgettingPreviousUser = null;
  });
  return forgettingPreviousUser;
}

async function unsubscribePreviousUser(userId: number): Promise<boolean> {
  const stored = thisDevice.read();
  if (stored === null || stored.userId === userId) {
    return false;
  }
  try {
    await pushDevice.unsubscribe();
  } catch {
    return false;
  }
  // 해제하는 사이 다른 탭이 새 사람의 구독을 기억했으면 그것은 지우지 않는다
  if (thisDevice.read()?.userId === stored.userId) {
    thisDevice.clear();
  }
  return true;
}

/**
 * 로그아웃 전에 이 기기의 알림을 끊는다 (사람이 정함 2026-12-14 "로그아웃 전에 이 기기 구독 지움"). 같은 기기를 다른 사람이 써도
 * 앞 사람의 알림이 뜨지 않게 한다. 하나하나 최선으로 하고 실패해도 던지지 않는다(로그아웃은 막지 않음).
 * 서버에 지우라는 요청은 FORGET_DEVICE_WAIT_MS까지만 기다리고 끊는다(InvitePage의 myStudyIdsBeforeJoin과 같은 방식).
 * 서버에서 지우지 못해도 브라우저 구독을 해제하면 푸시 서비스가 404·410을 줘 서버도 다음 발송 때 지운다 (5.8).
 * 기억한 구독이 다른 사람의 것이면 서버에는 보내지 않는다(그 사람의 id라 404).
 */
export async function forgetThisDevice(userId: number): Promise<void> {
  const stored = myDevice(userId);
  if (stored !== null) {
    const controller = new AbortController();
    const timer = setTimeout(() => {
      controller.abort();
    }, FORGET_DEVICE_WAIT_MS);
    try {
      await api.DELETE('/api/me/push-subscriptions/{id}', {
        params: { path: { id: stored.subscriptionId } },
        signal: controller.signal,
      });
    } catch {
      // 네트워크 오류이거나 기다리다 끊었다. 아래 브라우저 구독 해제로 끊긴다
    } finally {
      clearTimeout(timer);
    }
  }
  await forgetBrowserSubscription();
}

/** 계정을 삭제한 뒤 이 기기의 알림을 끊는다 (5.16). 서버의 구독은 계정과 함께 지워져서 브라우저 구독만 해제한다. 던지지 않는다. */
export async function forgetDeletedAccount(): Promise<void> {
  await forgetBrowserSubscription();
}

async function forgetBrowserSubscription(): Promise<void> {
  try {
    await pushDevice.unsubscribe();
  } catch {
    // 이미 해제됐거나 서비스 워커가 없다
  }
  thisDevice.clear();
}
