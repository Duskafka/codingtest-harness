import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { api, ApiError, unwrap, type Schemas } from '../api/client';
import { studyDetailQueryKey, studyQueryKey } from '../studies/queries';

export type SeasonSummary = Schemas['SeasonSummaryResponse'];
export type ContinuationAnswer = Schemas['ConfirmNextSeasonRequest']['answer'];

/** 기수 요약 화면의 주소. 지난 기수는 번호를 붙인다 (사람이 정함 2026-12-24 S27 세션). 이어가기 질문과 요약 알림도 같은 주소다. */
export function seasonPath(studyId: number, seq?: number): string {
  const path = `/studies/${String(studyId)}/season`;
  return seq === undefined ? path : `${path}?seq=${String(seq)}`;
}

/**
 * 정산이 확정된 기수의 요약 (GET /api/studies/{id}/seasons/summary). 그런 기수가 없으면(404 SEASON_SUMMARY_NOT_FOUND) null이다. 멤버가 아닌
 * 404는 code가 달라 오류로 둔다.
 *
 * @param seq 기수 번호. null이면 가장 최근에 확정된 기수
 */
export function useSeasonSummary(studyId: number, seq: number | null, enabled = true) {
  return useQuery({
    queryKey: [...studyQueryKey(studyId), 'season-summary', seq] as const,
    queryFn: async () => {
      try {
        return unwrap(
          await api.GET('/api/studies/{studyId}/seasons/summary', {
            params: { path: { studyId }, query: seq === null ? {} : { seq } },
          }),
        );
      } catch (error) {
        if (error instanceof ApiError && error.code === 'SEASON_SUMMARY_NOT_FOUND') {
          return null;
        }
        throw error;
      }
    },
    enabled,
  });
}

/**
 * 다음 기수 이어가기에 답한다 (POST /api/studies/{id}/seasons/next/confirm). 마지막 날이 끝날 때까지 몇 번이든 바꿀 수 있다 (R13).
 * 실패하면(마지막 날이 끝남 등) 스터디 상세를 다시 받아 지금 답할 수 있는지를 새로 보여 준다.
 */
export function useConfirmNextSeason(studyId: number) {
  const queryClient = useQueryClient();
  const detailKey = studyDetailQueryKey(studyId);
  return useMutation({
    mutationFn: async (body: Schemas['ConfirmNextSeasonRequest']) => {
      // 받는 중이던 상세가 늦게 와 새 답을 옛 답으로 덮지 않게 한다
      await queryClient.cancelQueries({ queryKey: detailKey });
      return unwrap(await api.POST('/api/studies/{studyId}/seasons/next/confirm', { params: { path: { studyId } }, body }));
    },
    onSuccess: (updated) => {
      queryClient.setQueryData(detailKey, updated);
    },
    onError: () => {
      void queryClient.invalidateQueries({ queryKey: detailKey });
    },
  });
}
