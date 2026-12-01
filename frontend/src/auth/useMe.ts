import { useQuery } from '@tanstack/react-query';
import { api, unwrap, type Schemas } from '../api/client';

export type Me = Schemas['MeResponse'];

export const meQueryKey = ['me'] as const;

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
