import js from '@eslint/js';
import reactHooks from 'eslint-plugin-react-hooks';
import { defineConfig, globalIgnores } from 'eslint/config';
import globals from 'globals';
import tseslint from 'typescript-eslint';

export default defineConfig([
  globalIgnores(['dist', 'src/api/schema.d.ts']),
  {
    files: ['**/*.{ts,tsx}'],
    extends: [
      js.configs.recommended,
      tseslint.configs.strictTypeChecked,
      tseslint.configs.stylisticTypeChecked,
      reactHooks.configs.flat['recommended-latest'],
    ],
    languageOptions: {
      globals: globals.browser,
      parserOptions: { projectService: true, tsconfigRootDir: import.meta.dirname },
    },
    rules: {
      // 프론트에서 HTML 문자열을 그대로 넣지 않는다 (security.md 9.7 '입력과 출력', S16 수용 기준)
      'no-restricted-syntax': [
        'error',
        {
          selector: "JSXAttribute[name.name='dangerouslySetInnerHTML']",
          message: 'dangerouslySetInnerHTML은 쓰지 않아요 (security.md 9.7). 글자는 JSX로 넣어 React가 이스케이프하게 해요.',
        },
        {
          // createElement(..., { dangerouslySetInnerHTML }) 같은 객체 속성으로 넘기는 경우
          selector: "Property[key.name='dangerouslySetInnerHTML'], Property[key.value='dangerouslySetInnerHTML']",
          message: 'dangerouslySetInnerHTML은 쓰지 않아요 (security.md 9.7). 글자는 JSX로 넣어 React가 이스케이프하게 해요.',
        },
      ],
    },
  },
  {
    files: ['**/*.{js,mjs}'],
    ignores: ['public/sw.js'],
    extends: [js.configs.recommended],
    languageOptions: { globals: globals.node },
  },
  {
    // 서비스 워커 (S16 만들 것 3). 번들하지 않는 고정 주소 파일이라 classic script이고, 타입은 tsconfig.sw.json이 본다
    files: ['public/sw.js'],
    extends: [js.configs.recommended],
    languageOptions: { globals: globals.serviceworker, sourceType: 'script' },
  },
]);
