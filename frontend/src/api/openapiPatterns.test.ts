import { describe, expect, it } from 'vitest';
import spec from '../../openapi.json';

/** 명세 안의 모든 JSON Schema `pattern` (경로와 값). */
function patternsOf(node: unknown, path: string, found: [string, string][]): [string, string][] {
  if (Array.isArray(node)) {
    node.forEach((item, index) => patternsOf(item, `${path}/${String(index)}`, found));
  } else if (typeof node === 'object' && node !== null) {
    for (const [key, value] of Object.entries(node)) {
      if (key === 'pattern' && typeof value === 'string') {
        found.push([path, value]);
      } else {
        patternsOf(value, `${path}/${key}`, found);
      }
    }
  }
  return found;
}

describe('API 명세 (frontend/openapi.json)', () => {
  it('S16: 명세의 모든 pattern은 JavaScript 정규식으로 컴파일된다 (JSON Schema는 ECMAScript 정규식, CodeRabbit PR #44)', () => {
    const patterns = patternsOf(spec, '', []);
    const broken = patterns.filter(([, pattern]) => {
      try {
        new RegExp(pattern, 'u');
        return false;
      } catch {
        return true;
      }
    });

    expect(patterns.length).toBeGreaterThan(0);
    expect(broken).toEqual([]);
  });
});
