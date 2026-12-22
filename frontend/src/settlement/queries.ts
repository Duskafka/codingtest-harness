import { useInfiniteQuery } from '@tanstack/react-query';
import { api, unwrap, type Schemas } from '../api/client';
import { studyQueryKey } from '../studies/queries';

export type Settlement = Schemas['SettlementResponse'];
export type SettlementPeriod = Schemas['SettlementListResponse']['period'];

/** 정산 한 페이지의 크기 (서버 기본 20, 최대 50). */
const SETTLEMENT_PAGE_SIZE = 20;

/**
 * 스터디의 주간·기수 정산, 최근 것부터 (GET /api/studies/{id}/settlements). 더 받는 사이 새 정산이 생기면 페이지가 밀려 같은 정산이 두 번 올 수
 * 있어 시작일로 한 번만 남긴다 (한 스터디에 같은 종류·같은 시작일의 정산은 하나다).
 */
export function useSettlements(studyId: number, period: SettlementPeriod) {
  return useInfiniteQuery({
    queryKey: [...studyQueryKey(studyId), 'settlements', period],
    queryFn: async ({ pageParam }) =>
      unwrap(
        await api.GET('/api/studies/{studyId}/settlements', {
          params: { path: { studyId }, query: { period, page: pageParam, size: SETTLEMENT_PAGE_SIZE } },
        }),
      ),
    initialPageParam: 0,
    getNextPageParam: ({ settlements: { page } }) => (page.number + 1 < page.totalPages ? page.number + 1 : undefined),
    select: ({ pages }) => [
      ...new Map(pages.flatMap((page) => page.settlements.content).map((settlement) => [settlement.periodStart, settlement])).values(),
    ],
  });
}
