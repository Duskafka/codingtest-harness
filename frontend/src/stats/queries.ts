import { useQuery } from '@tanstack/react-query';
import { api, unwrap, type Schemas } from '../api/client';
import { studyQueryKey } from '../studies/queries';

export type Stats = Schemas['MemberStatsResponse'];

/** 기록 화면의 주소. 내 기록이면 멤버를 붙이지 않는다 (사람이 정함 2026-12-23 S26 세션 "/stats + 멤버 이름 링크"). */
export function statsPath(studyId: number, userId?: number): string {
  const path = `/studies/${String(studyId)}/stats`;
  return userId === undefined ? path : `${path}?user=${String(userId)}`;
}

/**
 * 한 멤버의 기록 (GET /api/studies/{id}/stats). 스터디 조회 아래에 두어 이의 결정처럼 판정이 바뀌는 동작 뒤에 함께 다시 받는다.
 * 볼 수 없는 사람이면(404) null이다. 오류로 두면 받아 둔 기록이 남아, 보던 멤버가 나간 뒤에도 다시 보일 수 있다 (CodeRabbit 리뷰).
 *
 * @param userId 볼 멤버. null이면 나
 * @param month 달력의 달(yyyy-MM). null이면 이번 달
 */
export function useStats(studyId: number, userId: number | null, month: string | null, enabled = true) {
  return useQuery({
    queryKey: [...studyQueryKey(studyId), 'stats', userId, month] as const,
    queryFn: async () => {
      const result = await api.GET('/api/studies/{studyId}/stats', {
        params: {
          path: { studyId },
          query: { ...(userId === null ? {} : { userId }), ...(month === null ? {} : { month }) },
        },
      });
      return result.response.status === 404 ? null : unwrap(result);
    },
    enabled,
  });
}
