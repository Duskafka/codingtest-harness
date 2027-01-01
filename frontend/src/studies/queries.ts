import { queryOptions, useQuery } from '@tanstack/react-query';
import { api, unwrap } from '../api/client';

/** 스터디 하나에 딸린 조회의 앞부분. 풀이·면제권·규칙이 바뀌면 이것으로 그 스터디의 조회를 다시 불러온다. */
export const studyQueryKey = (studyId: number) => ['studies', studyId] as const;

/** 스터디 상세 (GET /api/studies/{id}). 오늘 현황·상세·설정 화면이 같은 캐시를 쓴다. */
export const studyDetailQueryKey = (studyId: number) => [...studyQueryKey(studyId), 'detail'] as const;

/** 초대 링크를 만드는 요청의 mutationKey. 만드는 중인지 다른 곳에서 본다 (useIsMutating). */
export const createInvitationKey = (studyId: number) => [...studyQueryKey(studyId), 'create-invitation'] as const;

/** 하루 현황. 오늘은 날짜 대신 'today'로 둔다(오늘이 언제인지는 서버가 정한다). */
export const studyDayQueryKey = (studyId: number, day: string) => [...studyQueryKey(studyId), 'day', day] as const;

/** 디스코드 채널 상태 (GET /api/studies/{id}/channels/discord, 방장만). */
export const discordChannelQueryKey = (studyId: number) => [...studyQueryKey(studyId), 'discord'] as const;

/** 공유 카드의 종류: 오늘 현황(화면 6), 가장 최근 주간 정산(화면 11, S21). */
export type ShareCardType = 'today' | 'weekly';

/** 공유 카드 (GET /api/studies/{id}/share-card?type=, 방장의 카카오톡 공유가 미리 받음). */
export const shareCardQueryKey = (studyId: number, type: ShareCardType) => [...studyQueryKey(studyId), 'share-card', type] as const;

/** 주소의 스터디 ID. 양의 정수가 아니면 null이다(조회하지 않고 '찾지 못함'을 보인다). */
export function parseStudyId(raw: string | undefined): number | null {
  const studyId = Number(raw);
  return Number.isSafeInteger(studyId) && studyId > 0 ? studyId : null;
}

export function useStudyDetail(studyId: number, enabled = true) {
  return useQuery({
    queryKey: studyDetailQueryKey(studyId),
    queryFn: async () => unwrap(await api.GET('/api/studies/{studyId}', { params: { path: { studyId } } })),
    enabled,
  });
}

/** 오늘 현황 조회 (GET /api/studies/{id}/today). 훅과 새로 받기(queryClient.query)가 같이 쓴다. */
export function studyTodayQuery(studyId: number) {
  return queryOptions({
    queryKey: studyDayQueryKey(studyId, 'today'),
    queryFn: async () => unwrap(await api.GET('/api/studies/{studyId}/today', { params: { path: { studyId } } })),
  });
}

/** 오늘 현황 (GET /api/studies/{id}/today). */
export function useStudyToday(studyId: number, enabled = true) {
  return useQuery({ ...studyTodayQuery(studyId), enabled });
}

/** 그날의 현황 조회 (GET /api/studies/{id}/days/{date}). 그날 상세와 오늘 현황의 한 주 출석부가 같은 캐시를 쓴다. */
export function studyDateQuery(studyId: number, date: string) {
  return queryOptions({
    queryKey: studyDayQueryKey(studyId, date),
    queryFn: async () =>
      unwrap(await api.GET('/api/studies/{studyId}/days/{date}', { params: { path: { studyId, date } } })),
  });
}
