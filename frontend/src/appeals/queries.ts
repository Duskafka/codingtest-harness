import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { api, unwrap, type Schemas } from '../api/client';
import { browser } from '../browser';
import { studyDayQueryKey, studyQueryKey } from '../studies/queries';
import { filingDeadline, isPast } from './appealText';

export type FileAppealRequest = Schemas['FileAppealRequest'];
export type Decision = Schemas['DecideAppealRequest']['decision'];

/** 이의 목록 한 페이지의 크기 (서버 기본 20, 최대 50). */
const APPEAL_PAGE_SIZE = 20;

const appealsQueryKey = (studyId: number) => [...studyQueryKey(studyId), 'appeals'] as const;

/**
 * 이의함 (GET /api/studies/{id}/appeals). 결정을 기다리는 것이 먼저다. 더 받는 사이 순서가 밀려 같은 이의가 두 번 올 수 있어
 * ID로 한 번만 남기고, 나중에 받은 내용을 쓴다.
 */
export function useAppeals(studyId: number) {
  return useInfiniteQuery({
    queryKey: [...appealsQueryKey(studyId), 'list'],
    queryFn: async ({ pageParam }) =>
      unwrap(
        await api.GET('/api/studies/{studyId}/appeals', {
          params: { path: { studyId }, query: { page: pageParam, size: APPEAL_PAGE_SIZE } },
        }),
      ),
    initialPageParam: 0,
    getNextPageParam: ({ page }) => (page.number + 1 < page.totalPages ? page.number + 1 : undefined),
    select: ({ pages }) => [...new Map(pages.flatMap((page) => page.content).map((appeal) => [appeal.id, appeal])).values()],
  });
}

/** 이의 상세 (GET …/appeals/{aid}): 수동 인증의 메모와 받은 풀이. 펼쳤을 때만 부른다. */
export function useAppealDetail(studyId: number, appealId: number) {
  return useQuery({
    queryKey: [...appealsQueryKey(studyId), 'detail', appealId],
    queryFn: async () =>
      unwrap(await api.GET('/api/studies/{studyId}/appeals/{appealId}', { params: { path: { studyId, appealId } } })),
  });
}

/** 이의를 낼 날의 현황 (GET …/days/{date}): 내 판정, 신청 기한, 반대할 수동 인증. 그날 상세 화면과 같은 캐시다. */
export function useAppealDay(studyId: number, date: string | null) {
  return useQuery({
    queryKey: studyDayQueryKey(studyId, date ?? ''),
    queryFn: async () =>
      unwrap(await api.GET('/api/studies/{studyId}/days/{date}', { params: { path: { studyId, date: date ?? '' } } })),
    enabled: date !== null,
  });
}

/**
 * 내 판정 정정의 신청 기한 (GET …/appeals/filing-period). 실패로 판정된 날에만 부른다. 반대가 인정돼 실패로 바뀐 날은 바뀐 때부터 72시간이라
 * 현황의 판정 시각만으로는 알 수 없다 (사람이 정함 2026-12-22). 실제 기한은 처음 판정한 때부터 센 것보다 이르지 않아서, 받기 전이나 받지 못했을 때
 * 그 기한이 남았으면 그것을 쓴다. 지났으면 끝났는지 알 수 없어 `unknown`이다.
 */
export function useCorrectionDeadline(studyId: number, day: Schemas['StudyDayStatusResponse'] | undefined, meId: number | undefined) {
  const mine = day?.members.find((member) => member.userId === meId);
  const failed = mine?.result === 'FAIL';
  const studyDay = day?.studyDay ?? '';
  const period = useQuery({
    queryKey: [...appealsQueryKey(studyId), 'filing-period', studyDay],
    queryFn: async () =>
      unwrap(
        await api.GET('/api/studies/{studyId}/appeals/filing-period', { params: { path: { studyId }, query: { studyDay } } }),
      ),
    enabled: failed,
  });
  if (!failed) {
    return { deadline: null, loading: false, unknown: false };
  }
  if (period.data !== undefined) {
    return { deadline: period.data.fileBy ?? null, loading: false, unknown: false };
  }
  const earliest = filingDeadline(mine.judgedAt);
  const left = earliest !== null && !isPast(earliest, browser.now());
  return { deadline: left ? earliest : null, loading: period.isPending, unknown: period.isError && !left };
}

/**
 * 이의 신청 (POST …/appeals).
 *
 * @param onFiled 신청하면 부른다. `mutate`에 넘긴 콜백은 다시 받는 사이 폼이 사라지면 불리지 않아 여기로 받는다
 */
export function useFileAppeal(studyId: number, onFiled: () => void) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (body: FileAppealRequest) =>
      unwrap(await api.POST('/api/studies/{studyId}/appeals', { params: { path: { studyId } }, body })),
    onSuccess: onFiled,
    // 거절돼도(그새 판정이 고쳐짐, 이미 열린 이의가 있음) 지금 상태를 다시 받는다
    onSettled: () =>
      Promise.all([
        queryClient.invalidateQueries({ queryKey: appealsQueryKey(studyId) }),
        queryClient.invalidateQueries({ queryKey: [...studyQueryKey(studyId), 'day'] }),
      ]),
  });
}

/**
 * 이의 결정 (POST …/appeals/{aid}/decision, 방장). 판정·원장·카드가 바뀔 수 있어 스터디의 조회를 모두 다시 불러온다.
 *
 * @param onDecided 결정하면 부른다. 목록을 다시 받으면 결정 칸이 사라져 `mutate`에 넘긴 콜백은 불리지 않는다
 */
export function useDecideAppeal(studyId: number, appealId: number, onDecided: (decision: Decision) => void) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (decision: Decision) =>
      unwrap(
        await api.POST('/api/studies/{studyId}/appeals/{appealId}/decision', {
          params: { path: { studyId, appealId } },
          body: { decision },
        }),
      ),
    onSuccess: (_, decision) => {
      onDecided(decision);
    },
    onSettled: () => queryClient.invalidateQueries({ queryKey: ['studies'] }),
  });
}
