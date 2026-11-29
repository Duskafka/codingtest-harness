# 012. 관리자 판별 방식

| 항목 | 내용 |
|---|---|
| 상태 | 확정 |
| 관련 | S15 (만들 것 5, 수용 기준 '일반 사용자가 `/admin/**`를 호출하면 403'), `docs/spec/architecture.md` 알려진 충돌 7번, `docs/spec/api.md` 4.5, `docs/spec/processes/5.17-admin-tools.md`, `docs/spec/infra.md` 9장 'Cloudflare 설정' |
| 제안 | 에이전트, S15 PR #39 |
| 날짜 | 제안 2026-11-29 / 결정 2026-11-29 |

<!-- 여기부터 '검증 방법'까지 에이전트가 써요 -->

## 배경

4.5와 5.17은 `/admin/**`을 Cloudflare Access 뒤에 두고 앱에서도 관리자 역할을 확인하라고 해요. 그런데 관리자를 어떻게 정하는지는 없어요 (알려진 충돌 7번).

지금 코드는 이래요.

- 모든 로그인 사용자의 권한이 `ROLE_USER` 하나예요 (`auth.LoginUser`).
- 인증 주체는 세션 테이블에 30일 롤링으로 저장돼요 (결정 002).
- `/admin/**`은 보안 설정의 마지막 `anyRequest().permitAll()`에 걸려 있어요.

제약은 이래요.

- 운영자는 한두 명이에요. 관리자 화면은 없고(P1), 관리자 API를 브라우저 세션과 CSRF 토큰으로 불러요.
- Cloudflare Access(무료, 50명)는 S17 배포 뒤 사람이 앞단에 적용해요 (H-07). 그 전에는 앱의 확인만 있어요.
- 비밀값·실제 접속 정보·개인정보를 레포에 넣지 않아요 (CLAUDE.md).
- 관리자를 빼면(회수) 바로 효력이 있어야 해요. 세션은 30일이라, 로그인할 때 권한을 세션에 넣으면 그동안 남아요.

## 선택지

| 선택지 | 장점 | 단점 | 되돌리는 비용 |
|---|---|---|---|
| A. GitHub 숫자 ID 허용 목록: 설정 `studybot.admin.github-ids`(환경 변수 `STUDYBOT_ADMIN_GITHUB_IDS`, 기본은 빈 목록 = 관리자 없음). `/admin/**` 요청마다 로그인 주체의 GitHub ID가 목록에 있는지 봐요(세션에 역할을 굳히지 않음) | 마이그레이션 없음. 목록에서 빼고 재시작하면 바로 회수됨. GitHub 숫자 ID는 로그인 이름과 달리 바뀌지 않음. 기본값이 '관리자 없음'이라 설정을 빠뜨려도 열리지 않음 | 바꾸려면 재시작해야 함. 운영 ID를 배포 환경에 넣는 사람 일이 생김 | 낮음 |
| B. `users`에 역할 컬럼: 새 마이그레이션으로 `role`(또는 `is_admin`)을 더하고 SQL로 부여해요. 요청마다 DB에서 확인해요 | 재시작 없이 부여·회수 | 운영 DB를 손으로 고쳐야 함. 컬럼은 되돌리기 어려움(마이그레이션 원칙). 탈퇴 익명화 때 역할도 다뤄야 함 | 중간 |
| C. Cloudflare Access JWT 검증: 앱이 `Cf-Access-Jwt-Assertion` 헤더의 서명·`aud`를 검증하고, 앱 로그인과 상관없이 Access를 통과한 사람을 관리자로 봐요 | 앞단과 한 가지로 묶임. 관리자 목록을 Cloudflare에서만 관리 | 팀 도메인·AUD·키 회전 설정이 필요해 H-07 전에는 실제로 확인할 수 없음. 로컬·테스트에서 흉내 내기 어려움. 앞단 설정이 틀리면 앱도 같이 뚫림 | 중간 |
| D. 별도 관리자 자격 증명(정적 토큰이나 HTTP Basic) | 사용자 로그인과 분리 | 비밀값이 하나 더 생기고 공유·유출 위험. 누가 했는지 남지 않음 | 낮음 |

## 추천과 이유

**A.** 기본이 닫혀 있고(빈 목록), 회수가 재시작 한 번이며, 스키마를 건드리지 않아요. 앞단의 Cloudflare Access(S17 이후)와 겹쳐 두 겹이 돼요. 바뀌지 않는 GitHub 숫자 ID라 이름을 바꿔도 그대로예요. 관리자 작업 로그에는 우리 사용자 ID만 남기고 GitHub ID는 남기지 않아요.

- B를 고르면 부여·회수가 재시작 없이 되지만, 운영 DB 수동 수정과 컬럼 추가가 따라와요.
- C는 H-07 전에는 검증할 수 없어요. 나중에 앞단 검증을 앱에도 더하고 싶으면 A 위에 얹을 수 있어요.

세부는 이렇게 해요.

- `/admin/**`을 보안 설정의 맨 앞 매처로 두고 `AuthorizationManager`로 확인해요.
- 로그인하지 않았으면 401, 로그인했지만 목록에 없으면 403이에요 (problem+json, 기존 처리기).
- CSRF는 다른 상태 변경 요청과 같아요.
- 탈퇴하면 세션을 모두 지우니, 탈퇴한 관리자의 세션은 남지 않아요 (결정 011).

## 근거

- `docs/spec/api.md` 4.5 '만들 것', `docs/spec/processes/5.17-admin-tools.md`, `docs/spec/infra.md` 9장 '`/admin/*`은 Cloudflare Access로 보호'
- 결정 002: 세션 30일 롤링, 인증 주체를 세션에 저장
- [Spring Security Authorize HttpServletRequests](https://docs.spring.io/spring-security/reference/servlet/authorization/authorize-http-requests.html) (문서는 7.2, 이 프로젝트는 7.1.3): `access`는 사용자 정의 `AuthorizationManager`로 판단하고, 예시는 `AuthorizationManager<RequestAuthorizationContext>`의 `authorize`를 구현한다. 7.1.3 jar의 `AuthorizationManager`가 `authorize(Supplier, T)`인 것은 javap로 확인
- [Spring Boot Externalized Configuration](https://docs.spring.io/spring-boot/reference/features/external-config.html) '완화된 바인딩' 표: 목록은 쉼표로 구분한 값도 받는다. 빈 문자열이 빈 목록이 되는 것은 `AdminPropertiesTest`로 확인
- [Cloudflare Access: Validate JWTs](https://developers.cloudflare.com/cloudflare-one/access-controls/applications/http-apps/authorization-cookie/validating-json/): `Cf-Access-Jwt-Assertion` 헤더, 팀 도메인(`iss`), 애플리케이션 AUD 태그(`aud`)를 확인해야 함. 선택지 C에 필요한 설정 (확인만 했고 쓰지 않음)

## 검증 방법

- `/admin/**` 엔드포인트마다 로그인하지 않으면 401, 일반 사용자는 403, 목록의 사용자는 성공 (통합 테스트)
- 목록이 비어 있으면 아무도 관리자가 아님 (기본값)
- 운영: 관리자 작업 INFO 로그(사용자 ID, 작업, 대상. 조회도 남김)

<!-- 여기부터 사람이 정해요. 사람이 요청하면 에이전트가 받아 적고, '결정' 절 맨 위에 그렇게 표시해요 (docs/workflow.md 3장). 요청이 없으면 에이전트는 비워 둬요 -->

## 결정

> 사람이 정했고 요청에 따라 에이전트가 받아 적었어요 (2026-11-29). S15 계획 단계 세션 선택지 "GitHub ID 허용 목록 (Recommended)"(지시 "S15 시작해" 뒤)로 고르셨고, 지시 "병합했어 다음 진행해" 뒤 세션 선택지 "받아 적고 확정 (Recommended)"으로 받아 적기를 요청하셨어요. 표현을 고칠 부분은 직접 고쳐 주세요.

**A. GitHub 숫자 ID 허용 목록** (추천안 그대로). `studybot.admin.github-ids`(환경 변수 `STUDYBOT_ADMIN_GITHUB_IDS`, 기본 빈 목록)를 요청마다 확인해요. 운영 ID를 배포 환경에 넣는 일은 사람 할 일 H-07에 더해요 (사람이 정함 2026-11-29 "H-07에 더함").

포기한 것: B(`users` 역할 컬럼), C(Cloudflare Access JWT 검증), D(별도 관리자 자격 증명).

## 검토 메모
