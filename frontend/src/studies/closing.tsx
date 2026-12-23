import type { Schemas } from '../api/client';
import { formatStudyDay } from './ruleText';

type Study = Schemas['StudyDetailResponse'];

/** 스터디가 열려 있는지, 닫기를 예약했는지, 닫혔는지 (S23, R14). */
export type ClosingPhase = 'OPEN' | 'CLOSING' | 'CLOSED';

/**
 * 닫히는 날(`closingDay`)과 오늘 스터디 일로 본 상태. 닫히는 날이 끝나면 판정 전이어도 닫힌 스터디다. 스터디 상세의 `status`는 서버가 그때부터
 * CLOSED로 준다. 내 스터디 목록에는 `status`가 없어 오늘 스터디 일로 가린다. 날짜는 yyyy-MM-dd라 글자 비교가 날짜 비교와 같다.
 */
export function closingPhase(
  study: { closingDay?: string | null | undefined; status?: Study['status'] },
  studyDay?: string,
): ClosingPhase {
  const { closingDay, status } = study;
  if (status === 'CLOSED' || (closingDay != null && studyDay !== undefined && studyDay > closingDay)) {
    return 'CLOSED';
  }
  return closingDay == null ? 'OPEN' : 'CLOSING';
}

/**
 * 닫는 중이거나 닫힌 스터디라는 안내. 닫기는 웹 푸시로 알리지 않아(사람이 정함 2026-12-23) 멤버는 이 안내로 안다. 스터디 상세·설정·오늘
 * 현황이 함께 쓴다. '오늘'은 화면을 연 채 날이 바뀌면 틀리니 날짜로 말한다.
 */
export function ClosingNotice({ study, studyDay }: { study: Study; studyDay?: string }) {
  const phase = closingPhase(study, studyDay);
  const { closingDay } = study;
  if (phase === 'OPEN' || closingDay == null) {
    return null;
  }
  const day = formatStudyDay(closingDay);
  return phase === 'CLOSING' ? (
    <p className="notice notice-warn">{`${day}까지 하고 닫히는 스터디예요. 그날까지는 평소대로 풀이를 세고 판정해요.`}</p>
  ) : (
    <p className="notice">{`닫힌 스터디예요. ${day}까지의 풀이만 세요. 지난 현황과 정산은 계속 볼 수 있어요.`}</p>
  );
}
