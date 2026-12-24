import { Link } from 'react-router';
import type { Schemas } from '../api/client';
import { formatStudyDay } from '../studies/ruleText';
import { seasonPath } from './queries';

/**
 * 오늘 현황의 이어가기 안내 (화면 6, R13 '이어가기 확인'). 푸시를 허용하지 않은 멤버는 이 안내로 질문을 안다. 이어가기로 답했으면 보이지 않는다. 답은 기수
 * 요약(화면 14)에서 한다.
 */
export function ContinuationNotice({ study }: { study: Schemas['StudyDetailResponse'] }) {
  const { continuation } = study;
  if (continuation == null || continuation.answer === 'CONTINUE') {
    return null;
  }
  const lastDay = formatStudyDay(continuation.lastDay);
  const stopping = continuation.answer === 'STOP';
  return (
    <p className="notice notice-warn">
      {stopping
        ? `${lastDay}까지 하고 이 스터디를 그만하기로 했어요. 그날이 끝나기 전까지 바꿀 수 있어요. `
        : `${String(continuation.seasonSeq)}기는 ${lastDay}에 끝나요. 다음 기수도 이어갈지 알려 주세요. 답하지 않으면 이어가요. `}
      <Link to={seasonPath(study.id)}>{stopping ? '바꾸기' : '답하기'}</Link>
    </p>
  );
}
