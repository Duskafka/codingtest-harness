import { describe, expect, it } from 'vitest';
import openapi from '../../openapi.json';
import { studyNameProblem } from './studyName';

describe('스터디 이름 (S05 후속)', () => {
  it.each(['알고리즘 1팀 (월·수)', '👨\u200D👩\u200D👧 코테', 'دراسة', 'a\u00A0b'])('보통 이름은 보낸다: %s', (name) => {
    expect(studyNameProblem(name)).toBeNull();
  });

  it('비어 있으면 적어 달라고 한다', () => {
    expect(studyNameProblem('')).toBe('스터디 이름을 적어 주세요.');
  });

  it('거절하는 문자가 서버와 같다 (U+0000~U+FFFF를 하나씩 비교)', () => {
    const server = new RegExp(`^(?:${openapi.components.schemas.CreateStudyRequest.properties.name.pattern})$`);
    const different = [];
    for (let code = 0; code <= 0xffff; code++) {
      const name = `a${String.fromCharCode(code)}b`;
      if (server.test(name) !== (studyNameProblem(name) === null)) {
        different.push(code.toString(16));
      }
    }
    expect(different).toEqual([]);
  });
});
