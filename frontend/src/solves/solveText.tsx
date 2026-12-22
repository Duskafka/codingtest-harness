import { Link } from 'react-router';
import { ApiError, type Schemas } from '../api/client';
import { ErrorNotice } from '../components/Notice';

type Solve = Schemas['MySolveResponse'];
export type Platform = Schemas['SelfReportRequest']['platform'];

/** 문제 플랫폼 (R6 문제 식별). 고르는 칸도 이 순서다. */
export const PLATFORMS: readonly { value: Platform; label: string }[] = [
  { value: 'BOJ', label: '백준' },
  { value: 'PROGRAMMERS', label: '프로그래머스' },
  { value: 'LEETCODE', label: 'LeetCode' },
];

const PLATFORM_NAMES: Record<string, string> = Object.fromEntries(PLATFORMS.map(({ value, label }) => [value, label]));

export function platformName(platform: string): string {
  return PLATFORM_NAMES[platform] ?? platform;
}

/** "백준 1000 A+B". 제목이 없으면 번호까지만. */
export function problemTitle(platform: string, problemNo: string, title: string | null | undefined): string {
  return [platformName(platform), problemNo, title].filter(Boolean).join(' ');
}

/** 내 풀이 한 줄의 이름. 문제를 알아보지 못했으면 받은 파일 경로로 보인다. */
export function solveTitle(solve: Solve): string {
  if (solve.platform && solve.problemNo) {
    return problemTitle(solve.platform, solve.problemNo, solve.title);
  }
  return solve.rawPath ?? '문제를 알아보지 못한 커밋';
}

/** 풀이 기록의 출처 (glossary: GitHub, 수동 인증, 누락 복구). */
export const SOURCE_LABELS: Record<Solve['source'], string> = {
  GITHUB: 'GitHub',
  SELF_REPORT: '수동 인증',
  RECOVERY: '누락 복구',
};

export function SolveStatus({ status }: { status: Solve['status'] }) {
  switch (status) {
    case 'CONFIRMED':
      // 문제를 알아봤다는 뜻이다. 그날 스터디에 셌는지(배정)는 오늘 현황에서 본다
      return <span className="status status-good">확인됨</span>;
    case 'PENDING_IDENTIFICATION':
      return <span className="status status-warn">확인 대기</span>;
    case 'IGNORED':
      return <span className="status status-neutral">인증에 쓰지 않음</span>;
  }
}

/** 문제 번호 형식. 서버 검증(`[1-9][0-9]*`, 10자까지)과 같다 (확인 대기 지정·수동 인증 요청). */
export const PROBLEM_NO_MAX = 10;
const PROBLEM_NO = /^[1-9][0-9]*$/;

export function isProblemNo(value: string): boolean {
  return value.length <= PROBLEM_NO_MAX && PROBLEM_NO.test(value);
}

export const PROBLEM_NO_ERROR = '문제 번호는 0으로 시작하지 않는 숫자로 적어 주세요.';

/** 판정된 날에 풀이를 더하려다 거절된 경우의 안내. 화면은 이때만 이의 안내를 보여 준다 (api.md 4.4 STUDY_DAY_JUDGED). */
export const JUDGED_DAY_NOTICE = '이미 판정이 끝난 날이라 풀이를 더할 수 없어요. 판정을 바로잡으려면 이의를 신청해야 해요.';

/**
 * 풀이를 더하는 요청(확인 대기 지정, 수동 인증 제출)의 실패 안내. STUDY_DAY_JUDGED는 서버 문장이 바뀌어도 이의 안내가 남게
 * code로 갈라 화면 문장을 보여 주고, 나머지는 서버 detail을 보여 준다 (api.md 4.4: detail은 바뀔 수 있고 구분은 code로).
 *
 * @param appeal 이의를 신청하러 갈 곳 (S22 만들 것 10). 이의가 없는 혼자 쓰기 스터디면 null이다 (R15)
 */
export function SolveErrorNotice({
  error,
  fallback,
  appeal,
}: {
  error: unknown;
  fallback: string;
  appeal: { to: string; label: string } | null;
}) {
  if (error instanceof ApiError && error.code === 'STUDY_DAY_JUDGED') {
    return (
      <>
        <p className="notice notice-error" role="alert">
          {JUDGED_DAY_NOTICE}
        </p>
        {appeal !== null ? (
          <p>
            <Link to={appeal.to}>{appeal.label}</Link>
          </p>
        ) : null}
      </>
    );
  }
  return <ErrorNotice error={error} fallback={fallback} />;
}
