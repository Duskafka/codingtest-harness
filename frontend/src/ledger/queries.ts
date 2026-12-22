import { useInfiniteQuery, useMutation, useQueryClient } from '@tanstack/react-query';
import { useRef } from 'react';
import { ApiError, api, unwrap, type Schemas } from '../api/client';
import { browser } from '../browser';
import { studyQueryKey } from '../studies/queries';

export type LedgerEntry = Schemas['LedgerEntryResponse'];
export type LedgerEntryRequest = Schemas['LedgerEntryRequest'];

/** 원장 줄 한 페이지의 크기 (서버 기본 20, 최대 50). */
const LEDGER_PAGE_SIZE = 20;

/** 스터디의 원장 조회의 앞부분. 기록하면 이것으로 잔액과 줄을 모두 다시 불러온다. */
const ledgerQueryKey = (studyId: number) => [...studyQueryKey(studyId), 'ledger'] as const;

/**
 * 스터디의 원장 (GET /api/studies/{id}/ledger). 기수·잔액은 어느 페이지에나 같이 오니 가장 나중에 받은 페이지의 것을 쓴다.
 * 줄을 더 받는 사이 새 줄이 생기면 페이지가 밀려 같은 줄이 두 번 올 수 있어 ID로 한 번만 남긴다.
 *
 * @param userId 이 사람의 줄과 잔액만. null이면 모두
 */
export function useLedger(studyId: number, userId: number | null = null) {
  return useInfiniteQuery({
    queryKey: [...ledgerQueryKey(studyId), userId ?? 'all'],
    queryFn: async ({ pageParam }) =>
      unwrap(
        await api.GET('/api/studies/{studyId}/ledger', {
          params: {
            path: { studyId },
            query: { page: pageParam, size: LEDGER_PAGE_SIZE, ...(userId === null ? {} : { userId }) },
          },
        }),
      ),
    initialPageParam: 0,
    getNextPageParam: ({ entries: { page } }) => (page.number + 1 < page.totalPages ? page.number + 1 : undefined),
    select: ({ pages }) => {
      const latest = pages.at(-1);
      const entries = new Map(pages.flatMap((page) => page.entries.content).map((entry) => [entry.id, entry]));
      return { seasons: latest?.seasons ?? [], currentSeasonId: latest?.currentSeasonId, balances: latest?.balances ?? [], entries: [...entries.values()] };
    },
  });
}

/**
 * 원장에 한 줄을 기록한다 (POST /api/studies/{id}/ledger/entries).
 *
 * 보낼 내용마다 Idempotency-Key를 하나 만들어, 성공했다는 답을 받을 때까지 같은 내용은 같은 키로 보낸다. 서버가 기록했는데 답만 못 받은
 * 경우에도 다시 누르면 줄이 늘지 않는다 (5.11). 성공하면 키를 버려서, 같은 금액의 다음 납부는 새 기록이 된다. 답을 못 받은 뒤 다시 누르지 않고
 * 같은 내용의 다음 납부를 적으면 옛 키로 나가 서버가 이미 있던 줄을 준다(200). 그때는 {@code replayed}로 알려 화면이 새로 기록했다고 하지 않는다.
 */
export function useRecordEntry(studyId: number) {
  const queryClient = useQueryClient();
  const keys = useRef(new Map<string, string>());
  const refresh = () => queryClient.invalidateQueries({ queryKey: ledgerQueryKey(studyId) });
  return useMutation({
    mutationFn: async (body: LedgerEntryRequest) => {
      const content = JSON.stringify(body);
      const key = keys.current.get(content) ?? browser.randomUuid();
      keys.current.set(content, key);
      const result = await api.POST('/api/studies/{studyId}/ledger/entries', {
        params: { path: { studyId }, header: { 'Idempotency-Key': key } },
        body,
      });
      const entry = unwrap(result);
      keys.current.delete(content);
      return { entry, replayed: result.response.status === 200 };
    },
    onSuccess: refresh,
    onError: (error) => {
      // 답을 못 받았으면 기록됐는지 모른다. 원장을 다시 불러와 방장이 눈으로 볼 수 있게 한다
      if (!isRejected(error)) {
        void refresh();
      }
    },
  });
}

/** 서버가 기록하지 않고 거절한 것이 확실한지 (4xx). 답을 못 받았거나 5xx면 기록됐을 수도 있다. */
export function isRejected(error: unknown): boolean {
  return error instanceof ApiError && error.status < 500;
}
