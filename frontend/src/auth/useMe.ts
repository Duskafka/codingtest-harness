import { useQuery } from '@tanstack/react-query';
import { api, unwrap, type Schemas } from '../api/client';

export type Me = Schemas['MeResponse'];

export const meQueryKey = ['me'] as const;

/**
 * 머리글의 로그아웃 mutation 키. 로그아웃하는 동안 알림 등록을 막는 데 쓴다 (사람이 정함 2026-12-14 "서로 막기",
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

export function useMe() {
  return useQuery({ queryKey: meQueryKey, queryFn: fetchMe });
}

/**
 * 로그인했는지 아직 모른다: 한 번도 답을 받지 못한 채 조회가 실패했다(401이 아닌 오류). 이때만 로그인 안내 대신 다시 시도를 보여 준다.
 * 로그인했든(사용자) 하지 않았든(null) 한 번 받은 답이 있으면 다시 조회가 실패해도 그 답으로 화면을 그대로 둔다 (PR #65 리뷰).
 */
export function isLoginUnknown(me: ReturnType<typeof useMe>): boolean {
  return me.isError && me.data === undefined;
}
