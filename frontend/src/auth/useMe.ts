import { useQuery, type QueryClient } from '@tanstack/react-query';
import { api, unwrap, type Schemas } from '../api/client';

export type Me = Schemas['MeResponse'];

export const meQueryKey = ['me'] as const;

/**
 * 머리글의 로그아웃과 계정 삭제(AccountPage)의 mutation 키. 로그아웃하는 동안 알림 등록을 막는 데 쓴다 (사람이 정함 2026-12-14 "서로 막기",
 * src/push/usePushDevice.ts).
 */
export const signOutKey = ['sign-out'] as const;

/** 로그인한 사용자. 로그인하지 않았으면(401) null이다 (GET /api/me, api.md 4.4). */
export async function fetchMe(): Promise<Me | null> {
  const result = await api.GET('/api/me');
  if (result.response.status === 401) {
    return null;
  }
  return unwrap(result);
}

/** 내 정보만 남기고 캐시를 비운다. ['me', 'solves', …]처럼 'me'로 시작하는 다른 조회도 지운다. */
function clearUserData(queryClient: QueryClient): void {
  queryClient.removeQueries({
    predicate: (query) => !(query.queryKey.length === meQueryKey.length && query.queryKey[0] === meQueryKey[0]),
  });
}

/** 로그아웃한 뒤의 이 탭. 다른 사람의 데이터가 캐시에 남지 않게 지우고 로그인하지 않은 상태로 둔다. */
export async function endSession(queryClient: QueryClient): Promise<void> {
  clearUserData(queryClient);
  // 로그아웃 전에 시작한 내 정보 조회가 늦게 도착해 로그인 상태를 되살리지 않게 먼저 취소한다
  await queryClient.cancelQueries({ queryKey: meQueryKey, exact: true });
  queryClient.setQueryData(meQueryKey, null);
}

/**
 * 로그인한 사용자. 세션은 같은 브라우저의 탭들이 함께 써서, 이 탭이 뒤에 있는 동안 다른 사람으로 바뀔 수 있다. 그래서 탭으로 돌아올 때마다
 * 다시 묻고, 사용자가 바뀌었으면 앞사람의 데이터를 먼저 지운다 (S16 후속, 사람이 정함 2026-12-27).
 */
export function useMe() {
  return useQuery({
    queryKey: meQueryKey,
    queryFn: async ({ client, signal }) => {
      const me = await fetchMe();
      const before = client.getQueryData<Me | null>(meQueryKey);
      // 취소된 조회의 늦은 답(signal)은 버려지므로 그것으로 데이터를 지우지도 않는다
      if (!signal.aborted && before && before.id !== me?.id) {
        clearUserData(client);
      }
      return me;
    },
    refetchOnWindowFocus: 'always',
  });
}

/**
 * 로그인했는지 아직 모른다: 한 번도 답을 받지 못한 채 조회가 실패했다(401이 아닌 오류). 이때만 로그인 안내 대신 다시 시도를 보여 준다.
 * 로그인했든(사용자) 하지 않았든(null) 한 번 받은 답이 있으면 다시 조회가 실패해도 그 답으로 화면을 그대로 둔다 (PR #65 리뷰).
 */
export function isLoginUnknown(me: ReturnType<typeof useMe>): boolean {
  return me.isError && me.data === undefined;
}
