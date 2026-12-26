/** 이름 길이 (서버의 StudyLimits.NAME_MAX_LENGTH). */
export const STUDY_NAME_MAX = 50;

/** 서버의 StudyLimits.NAME_PATTERN이 거절하는 문자: 제어 문자, 줄·문단 구분 문자, 글자 방향을 바꾸는 문자. */
// eslint-disable-next-line no-control-regex -- 제어 문자를 찾는 것이 목적이다
const FORBIDDEN = /[\u0000-\u001F\u007F-\u009F\u061C\u200E\u200F\u2028-\u202E\u2066-\u2069]/;

/** 이름(앞뒤 공백을 뺀 값)을 보낼 수 없는 까닭. 보낼 수 있으면 null이다. 눈에 보이지 않는 문자라 무엇을 하면 되는지 적는다. 붙여 넣은 줄바꿈은 입력 칸이 먼저 지운다. */
export function studyNameProblem(trimmed: string): string | null {
  if (trimmed === '') {
    return '스터디 이름을 적어 주세요.';
  }
  if (FORBIDDEN.test(trimmed)) {
    return '이름에 쓸 수 없는 보이지 않는 문자(탭이나 글자 방향을 바꾸는 문자 등)가 있어요. 이름을 모두 지우고 직접 적어 주세요.';
  }
  return null;
}
