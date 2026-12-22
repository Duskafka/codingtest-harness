import { useInfiniteQuery, useMutation, useQueryClient, type QueryClient } from '@tanstack/react-query';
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
      return {
        seasons: latest?.seasons ?? [],
        currentSeasonId: latest?.currentSeasonId,
        balances: latest?.balances ?? [],
        formerMembers: latest?.formerMembers ?? [],
        entries: [...entries.values()],
      };
    },
  });
}

/** 보낸 기록 하나. 같은 키로 다시 보내도 요청마다 새 객체라, 어느 요청이 마지막인지 객체로 가린다. */
interface SentEntry {
  readonly key: string;
}

/**
 * 아직 성공했다는 답을 받지 못한 기록을 내용마다 마지막 것으로 하나씩. 바로잡기 줄은 목록을 거르거나 화면을 옮기면 사라지므로 컴포넌트가 아니라
 * 앱(QueryClient)이 들고 있는다. 새로 고치면 사라진다.
 */
const unconfirmedEntries = new WeakMap<QueryClient, Map<string, SentEntry>>();

function unconfirmedEntriesOf(queryClient: QueryClient): Map<string, SentEntry> {
  const entries = unconfirmedEntries.get(queryClient) ?? new Map<string, SentEntry>();
  unconfirmedEntries.set(queryClient, entries);
  return entries;
}

/**
 * 서버가 이 키로 다른 내용을 이미 기록했다고 거절함 (LedgerEntryService). 답을 못 받은 사이 당사자가 계정을 삭제해 메모가 지워지면 이렇게 온다.
 */
const KEY_REUSED = 'IDEMPOTENCY_KEY_REUSED';

/**
 * 원장에 한 줄을 기록한다 (POST /api/studies/{id}/ledger/entries).
 *
 * 보낼 내용마다 Idempotency-Key를 하나 만들어, 성공했다는 답을 받을 때까지 같은 내용은 같은 키로 보낸다. 서버가 기록했는데 답만 못 받은
 * 경우에도 다시 누르면 줄이 늘지 않는다 (5.11). 성공하면 키를 버려서, 같은 금액의 다음 납부는 새 기록이 된다. 답을 못 받은 뒤 다시 누르지 않고
 * 같은 내용의 다음 납부를 적으면 옛 키로 나가 서버가 이미 있던 줄을 준다(200). 그때는 {@code replayed}로 알려 화면이 새로 기록했다고 하지 않는다.
 *
 * @param correctedEntryId 바로잡는 줄. 금액과 이유가 같아도 줄이 다르면 다른 기록이라 키를 나눈다. 새 기록이면 null
 */
export function useRecordEntry(studyId: number, correctedEntryId: number | null = null) {
  const queryClient = useQueryClient();
  const refresh = () => queryClient.invalidateQueries({ queryKey: ledgerQueryKey(studyId) });
  return useMutation({
    mutationFn: async (body: LedgerEntryRequest) => {
      const unconfirmed = unconfirmedEntriesOf(queryClient);
      const content = JSON.stringify([studyId, correctedEntryId, body]);
      const sent: SentEntry = { key: unconfirmed.get(content)?.key ?? browser.randomUuid() };
      unconfirmed.set(content, sent);
      const result = await api.POST('/api/studies/{studyId}/ledger/entries', {
        params: { path: { studyId }, header: { 'Idempotency-Key': sent.key } },
        body,
      });
      const entry = unwrap(result);
      // 화면을 옮겨 같은 내용을 또 보냈으면 앞 요청의 답으로는 지우지 않는다. 뒤 요청은 답을 못 받을 수 있고, 그때 같은 키로 다시 보내야 한다.
      if (unconfirmed.get(content) === sent) {
        unconfirmed.delete(content);
      }
      return { entry, replayed: result.response.status === 200 };
    },
    onSuccess: refresh,
    onError: (error) => {
      // 답을 못 받았으면 기록됐는지 모르고, 이미 쓴 키라면 기록된 줄이 있다. 원장을 다시 불러와 방장이 눈으로 볼 수 있게 한다.
      // 이미 쓴 키도 버리지 않는다. 버리면 다시 누를 때 같은 돈이 두 줄이 된다 (S20 spec-reviewer 2차).
      if (!isRejected(error) || (error instanceof ApiError && error.code === KEY_REUSED)) {
        void refresh();
      }
    },
  });
}

/** 서버가 기록하지 않고 거절한 것이 확실한지 (4xx). 답을 못 받았거나 5xx면 기록됐을 수도 있다. */
export function isRejected(error: unknown): boolean {
  return error instanceof ApiError && error.status < 500;
}
