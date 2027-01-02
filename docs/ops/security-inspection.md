# 보안 점검 목록

> **1번 묶음(1~3절), 2번 묶음(4~7절), 3번 묶음(8~9절), 4번 묶음(10~12절), 6번 묶음(14절)을 끝냈어요. 남은 것은 5번 묶음(13절)이에요. 보는 방법은 13절의 '13절 확인 안내'에 있어요. 12-4와 11-4의 GHCR 설정은 사람이 봤어요** (2026-12-27, 사람의 지시 "보안 2묶음 시작해", "여덟 가지 모두 추천대로 진행해", "7-4 받아들이기", "보안 3 묶음 시작해", "다 고치고 받아들여", "3. 받아들이기", "보안 점검 4번 묶음 시작해", "6번 묶음 시작해"). 결과 칸이 빈 항목은 아직 보지 않았어요. 볼 곳을 잊지 않으려고 모아 둔 목록이에요 (사람의 지시 2026-12-24 "검사해야하는 부분들도 리스트업해놔. 검사를 실행하짘 말고"). 스펙과 파일 이름, S29 계획을 세우며 읽은 코드로 적었어요. 여기 적혀 있다고 문제가 있다는 뜻은 아니에요.

## 언제, 어떻게 하나

이 목록은 서버에 배포하기(H-07) 전에 사람이 하는 마지막 보안 점검(H-11)을 준비하는 거예요. H-11 전에 1~4번 묶음과, 그때까지 끝난 단계의 14절을 끝내는 것을 권해요. 세션 하나에 묶음 하나씩, 새 세션에서 "보안 점검 1번 묶음 시작해"라고 하면 돼요.

9.10 점검표는 H-11에서 사람이 함께 봐요. 이 목록은 그것을 대신하지 않고, 코드와 설정을 더 잘게 봐요. 9.10과 겹치는 것은 2-1, 4-1, 4-3, 4-4, 5-1, 5-2, 9-2, 11-3, 13-1, 13-3, 13-4, 13-6, 13-7, 13-9예요.

묶음과 순서, 아래 규칙, 결과 칸의 값은 에이전트가 제안한 거예요. 사람이 정한 것은 목록을 만들어 두고 점검은 아직 하지 않는 것까지예요.

| 묶음 | 볼 곳 | 누가 | 언제 | 이 순서인 까닭 |
|---|---|---|---|---|
| 1 | 1 로그인과 세션, 2 권한, 3 초대 | 에이전트 | 배포 전 | 뚫리면 남의 스터디를 보거나 바꿀 수 있어요 |
| 2 | 4 받는 웹훅, 5 보내는 요청, 6 입력과 출력, 7 남용 | 에이전트 | 배포 전 | 바깥에서 온 값이 바로 닿는 곳이에요 |
| 3 | 8 판정과 원장, 9 비밀과 개인정보 | 에이전트 | 배포 전 | 한번 틀어지거나 새면 되돌리기 어려워요 |
| 4 | 10 화면, 11 배포 파일, 12 CI와 의존성 | 에이전트 (12-4와 11-4의 GHCR 설정은 사람) | 배포 전 | 앞의 것이 뚫렸을 때 피해를 줄이는 곳이에요 |
| 5 | 13 실제 서버와 계정 | 사람 | 계정과 서버를 준비할 때부터 운영 시작 전까지. 13-1, 13-2, 13-5는 앱을 올리기 전에 | 계정이나 서버가 있어야 볼 수 있어요 |
| 6 | 14 S29·S30에서 새로 생기는 곳 | 에이전트 | 각 단계가 끝난 뒤. 배포보다 먼저 끝나면 배포 전에 | 목록을 만들 때는 코드가 없었어요 |

**점검할 때 지킬 것**

- 시작할 때 이 브랜치에 master를 합쳐요. PR을 오래 열어 두면 브랜치의 코드가 낡아요.
- 1~4번 묶음은 로컬에 띄운 앱에서만 해요. GitHub·디스코드·카카오 같은 남의 서비스에는 공격하는 요청을 보내지 않아요.
- 이 레포는 공개예요. 찾은 문제는 고치기 전에는 이 파일, 이슈, PR(본문과 댓글), `docs/progress.md`에 적지 않고 세션 대화로 사람에게 알려요 (고치는 PR은 다음 줄). 인계 기록에는 어디까지 봤는지만 적어요. 다음 세션도 알아야 하면 사람이 GitHub 보안 권고(Security Advisory)의 비공개 초안에 옮겨 둬요.
- 고치는 것은 따로 `fix/` PR로 해요. PR 본문과 커밋 메시지에 까닭을 적되(예: "4.5 권한 표대로 확인하게 함"), 뚫는 순서나 예시 요청은 적지 않아요. 회귀 테스트는 평소처럼 써요.
- PR이 보이는 것만으로 위험하면, 보안 권고의 비공개 임시 포크에서 고칠지 사람이 정해요. 그 포크에서는 CI가 돌지 않고, 병합할 때 master 보호 규칙(H-00)도 걸리지 않아요. 필수 검사 넷을 모두 건너뛰는 길이라, 병합하기 전에 넷에 해당하는 검사를 로컬에서 돌려요.
- 급한 것은 점검을 멈추고 먼저 고쳐요.
- T번호가 있는 것은 이미 자동 테스트가 있어요 (T24는 S30에서 만들어요). 그 테스트가 빠뜨린 경우를 찾아요.

**결과 칸에 적는 것**

| 적는 것 | 뜻 |
|---|---|
| (빈칸) | 아직 보지 않았어요 |
| `보는 중` | 시작했지만 끝나지 않았어요. 찾은 것이 있는지는 공개된 곳에 적지 않으니 사람에게 물어봐요 |
| `문제 없음 (본 방법, 본 master 커밋)` | 그 뒤에 '볼 곳'의 코드가 바뀌면 다시 봐요 |
| `고침 (#PR)` | 고친 PR이 병합됐어요 |
| `받아들임 (까닭, 정한 날)` | 고치지 않고 두기로 했어요. 사람만 정하고, 뚫는 방법은 적지 않아요 |

1~4번 묶음과, 이미 끝난 단계의 14절에 빈칸과 `보는 중`이 남지 않으면 H-11로 넘어가는 것을 권해요.

'볼 곳'의 Java 경로는 `src/main/java/com/duskafka/studybot/` 아래예요. 번호(9.7, T19, H-11 등)를 찾는 법은 `docs/README.md`에 있어요.

## 1. 로그인과 세션 (4.5, 9.7, 결정 002)

| 번호 | 볼 것 | 볼 곳 | 확인하는 방법 | 결과 |
|---|---|---|---|---|
| 1-1 | 로그인 없이 열리는 주소가 열려야 할 것뿐인가 | `auth/security/SecurityConfiguration`, 컨트롤러 전체 | 모든 엔드포인트를 쿠키 없이 불러 4.5 권한 표와 비교 | 문제 없음 (엔드포인트 64개와 주소를 바꿔 적은 요청을 쿠키 없이 부름, b29edd0) |
| 1-2 | 세션 쿠키의 속성과 수명 | `auth/session` | 로그인 전후로 세션 ID가 바뀌는지, 30일 롤링, 로그아웃·계정 삭제 뒤 옛 쿠키가 거절되는지 | 고침 (#151). 같은 사람이 다시 로그인할 때 옛 세션 ID가 남을 수 있는 것은 받아들임 (본인 세션이라 권한이 같고, 막으면 로그인이 더 자주 풀림. #151 리뷰, 2026-12-26) |
| 1-3 | 쓰기 요청의 CSRF 확인 | `auth/security/SecurityConfiguration` | 토큰 없이, 틀린 토큰으로 모든 쓰기 요청을 보내기. 예외가 웹훅뿐인지 | 문제 없음 (쓰기 요청 34개를 토큰 없이, 틀린 토큰으로 보내고 DB를 앞뒤로 비교, b29edd0) |
| 1-4 | GitHub 로그인 흐름 | `auth/login` | `state`와 PKCE, 로그인 뒤 이동할 주소를 바깥으로 돌릴 수 있는지, GitHub 토큰이 어디에도 남지 않는지 | 고침 (#151) |
| 1-5 | 사람을 숫자 ID로만 가리는가 | `auth/login/LoginUserRegistrar` | 로그인명을 바꾼 사람과, 그 옛 로그인명을 새로 가져간 사람으로 로그인 | 문제 없음 (이름을 바꾼 사람과 그 이름을 가져간 사람으로 로그인, 설치 웹훅의 주인도 확인, b29edd0) |

## 2. 권한 (4.5, T19) — 가장 중요

| 번호 | 볼 것 | 볼 곳 | 확인하는 방법 | 결과 |
|---|---|---|---|---|
| 2-1 | 남의 스터디에 닿는 주소가 있는가 | 컨트롤러 전체, `study/StudyAccess` | 다른 스터디의 멤버, 나간 사람, 내보낸 사람, 비회원으로 모두 불러 보기. T19 테스트가 없는 엔드포인트 찾기. 응답으로 남의 스터디가 있는지 알 수 있는지 | 문제 없음 (스터디 API 31개와 관리자 API 7개를 11가지 사람으로 부름, 없는 스터디와 응답 비교, b29edd0) |
| 2-2 | 방장만 할 수 있는 일 | 4.5 권한 표의 '방장' 줄마다 | 일반 멤버로, 또 방장을 넘긴 뒤의 옛 방장으로 불러 보기 | 문제 없음 (방장 API 12개를 멤버와 옛 방장으로 부름, b29edd0) |
| 2-3 | 본인만 할 수 있는 일 | 4.4와 4.5에서 권한이 '본인'인 줄마다 | 같은 스터디의 다른 멤버로, 또 방장으로 남의 수동 인증·풀이·면제권·푸시 구독을 바꾸거나 지워 보기 | 문제 없음 (다른 멤버·방장·옛 방장·관리자로 남의 것을 바꾸고 지워 봄, b29edd0) |
| 2-4 | 주소의 스터디와 그 아래 ID가 서로 다른 스터디일 때 | 이의, 원장, 초대, 수동 인증, 면제 | 내 스터디 주소에 남의 이의·초대 ID를 넣어 보기 | 문제 없음 (내 스터디 주소에 남의 이의·초대·수동 인증·기수·사람 ID를 넣고 DB 비교, b29edd0) |
| 2-5 | 조회 쿼리가 스터디 ID로 묶여 있는가 | 리포지토리와 네이티브 쿼리 전체 | `id`만으로 찾는 쿼리를 모두 찾아, 앞에서 권한을 봤는지 확인 | 문제 없음 (`id`만으로 찾는 쿼리를 모두 뽑아 부르는 곳마다 읽음, b29edd0) |
| 2-6 | 볼 수 있는 사람에게만 가는 값 | 이의 사유, 메모, 증거 링크, 초대 링크, 디스코드 웹훅 주소 | 같은 응답을 멤버·방장·당사자로 받아 R7, R11, 4.4, 4.5, 5.1, 9.8과 비교 | 문제 없음 (조회 응답을 방장·멤버·당사자로 받아 칸마다 비교하고 심어 둔 값을 찾음, b29edd0) |
| 2-7 | 관리자 도구 | `auth/security/AdminAuthorizationManager`, 이름이 `Admin`으로 시작하는 컨트롤러 | Cloudflare Access가 없다고 보고 앱만으로 막히는지. 허용 목록이 비었거나 형식이 틀렸을 때 | 문제 없음 (앱만 띄워 관리자가 아닌 사람으로 부름, 허용 목록 8가지로 앱을 띄워 봄, b29edd0) |

## 3. 초대 (5.1, T20)

| 번호 | 볼 것 | 볼 곳 | 확인하는 방법 | 결과 |
|---|---|---|---|---|
| 3-1 | 토큰을 맞혀 볼 수 있는가 | `study/service/InvitationTokens` | 길이, 무작위 값을 만드는 방법, DB에 무엇으로 저장하는지 | 문제 없음 (코드 읽기, 토큰 120개와 DB에 저장된 값 비교, b29edd0) |
| 3-2 | 토큰이 새는 곳 | `/invite#토큰` 링크, 앱과 Nginx 로그 | 초대를 만들어 수락할 때까지 로그와 `Referer`에 토큰이 남는지 (Cloudflare 로그는 13-3) | 고침 (#152). 화면이 보내지 않는 모양의 요청에서 드물게 로그에 남는 것은 받아들임 (드물고 링크가 7일 뒤 만료됨, 2026-12-26) |
| 3-3 | 만료, 철회, 정원, 동시 수락 | `study/service/InvitationService` | T20이 빠뜨린 순서 찾기. 내보낸 사람이 옛 링크나 다른 링크로 다시 들어올 때 | 고침 (#156). 내보내기의 남은 한계 하나는 받아들임 (더 막으려면 개인정보를 더 남겨야 함, 2026-12-26) |

## 4. 받는 웹훅 (5.2, 5.3, 9.7, T1, T2, T21)

| 번호 | 볼 것 | 볼 곳 | 확인하는 방법 | 결과 |
|---|---|---|---|---|
| 4-1 | GitHub 서명 확인 | `github/webhook/GithubSignatureVerifier` | 원본 바이트로 계산하는지, 비교 시간이 일정한지, 시크릿이 비었을 때와 옛 시크릿을 함께 받을 때 | 문제 없음 (빈·틀린·옛·형식오류 서명을 로컬 앱에 보냄, 5072bf5) |
| 4-2 | 너무 크거나 이상한 요청 | `github/webhook` | 길이를 속인 요청, 아주 깊은 JSON, 아주 긴 헤더 | 고침 (#158, #160, #162) |
| 4-3 | 같은 요청을 다시 보내기 | `github/inbox`, `github/persistence/WebhookInbox` | 전달 ID를 바꿔 다시 보냈을 때, 14일이 지나 원본을 지운 뒤에 다시 보냈을 때 어떻게 되는지 | 문제 없음 (전달 ID 바꿔·원본 삭제 후 재전송, 5072bf5) |
| 4-4 | 남의 GitHub 설치를 내 것으로 만들기 | `github/web`, `github/installation` | `installation_id`를 바꿔 보기, 설치 이벤트가 로그인보다 먼저 온 경우 | 문제 없음 (남의 installation_id·로그인 전 이벤트, 5072bf5) |
| 4-5 | 남의 커밋으로 인정받기 | `github/push`, `verification/service` | 여럿이 쓰는 레포, 포크, 커밋 작성자를 바꾼 push가 누구의 풀이가 되는지 | 받아들임 (연결은 본인 계정의 레포만 되고, 올린 사람으로 가리면 정상 풀이가 까닭 없이 빠짐. 결정 제안서 024, #167, 2026-12-26) |

## 5. 보내는 요청 (SSRF, 9.7, T27, T28)

| 번호 | 볼 것 | 볼 곳 | 확인하는 방법 | 결과 |
|---|---|---|---|---|
| 5-1 | 디스코드 웹훅 주소 검사 | `notification/discord/DiscordWebhookPolicy`, `DiscordClient` | 인코딩한 글자, `@`, 끝에 점이 붙은 호스트, 유니코드 호스트로 빠져나가 보기 | 문제 없음 (인코딩·@·끝점·유니코드 호스트 보내고 나간 요청 확인, 5072bf5) |
| 5-2 | 푸시 구독 주소 검사 | `notification/webpush/PushEndpointPolicy`, `WebPushSender` | 위와 같음. 와일드카드(`*.`)가 맞는 범위 | 문제 없음 (`*.` 범위·IP·포트 보냄, 5072bf5) |
| 5-3 | 그 밖에 바깥으로 나가는 요청 | `github/api`, 운영 채널 알림, HTTP 클라이언트 전체 | 주소에 사용자의 값이 들어가는 곳 찾기. 리다이렉트, 시간 제한, 응답 크기 제한, 끝나지 않는 페이지 | 고침 (#159) |

## 6. 입력과 출력 (9.7)

| 번호 | 볼 것 | 볼 곳 | 확인하는 방법 | 결과 |
|---|---|---|---|---|
| 6-1 | 링크에 `http`·`https`만 | 증거 링크, 문제 링크, 프로필 사진 | 서버와 화면 양쪽에 `javascript:`·`data:`를 대소문자와 공백을 섞어 넣기 | 문제 없음 (서버: 증거 링크 두 곳에 33가지를 문제 번호마다 따로 보냄, 화면: 브라우저로 열어 나온 링크는 http·https뿐이고 프로필 사진의 javascript:·data:는 CSP가 막음, 5072bf5) |
| 6-2 | 화면에 사용자의 글이 들어가는 곳 | `frontend/src` 전체 | `dangerouslySetInnerHTML`, `innerHTML`, `href`를 모두 찾기. 스터디·멤버·문제 이름과 파일 경로 | 문제 없음 (코드에 innerHTML류 없음, 브라우저로 화면 12개를 두 사람이 열어 스터디·문제·멤버 이름과 경로·메모의 태그가 글자로만 나옴, 5072bf5) |
| 6-3 | 앱 밖으로 나가는 글 | 디스코드 게시, 카카오톡 카드, 푸시 문구 | 마크다운, `@everyone`, 줄바꿈, 글자 방향을 바꾸는 문자, 가짜 링크 | 고침 (#164) |
| 6-4 | 쿼리에 글자를 이어 붙인 곳 | `@Query`, `JdbcClient` 전체 | 이어 붙이는 곳을 모두 찾아 사용자의 값이 닿는지 | 문제 없음 (이어 붙인 SQL은 모두 코드 상수, 5072bf5) |
| 6-5 | 길이·범위·형식 제한 | 요청 본문과 쿼리 파라미터 전체 | 제한이 없는 칸 찾기. 날짜 범위, 페이지 크기, 금액, 빈 글자, NUL 문자 | 고침 (#160, #161) |
| 6-6 | 오류 응답 | `common/error/GlobalExceptionHandler`, Nginx 오류 화면 | 일부러 오류를 내서 스택·쿼리·클래스 이름·버전이 나오는지 | 문제 없음 (400~504를 앱·Nginx에서 냄, 스택·버전 없음, 5072bf5) |
| 6-7 | 커밋에서 온 글 | `verification/ProblemParser` | 아주 긴 메시지와 이상한 경로로 정규식이 오래 멈추는지 | 고침 (#160) |

## 7. 남용 (9.5, 9.7)

| 번호 | 볼 것 | 볼 곳 | 확인하는 방법 | 결과 |
|---|---|---|---|---|
| 7-1 | 요청 수 제한이 더 필요한 곳 | `common/ratelimit`, 쓰기 API와 무거운 조회 | 지금 제한이 걸린 셋(초대 수락, 수동 인증, 이의)과 나머지를 비교 | 고침 (#166) |
| 7-2 | 제한을 피해 가는 길 | `common/ratelimit/RequestRateLimiter` | 한꺼번에 보내기, 계정 여러 개. 센 수를 담는 메모리가 끝없이 느는지 | 문제 없음 (동시 요청으로 못 넘김, 버킷은 사용자×종류로 한정, 5072bf5) |
| 7-3 | 끝없이 만들거나 보낼 수 있는 것 | `study/service/StudyLimits`, 초대, 푸시 구독, 남에게 가는 알림 | 한 사람이 만들거나 보낼 수 있는 수에 한도가 있는지 | 고침 (#165, #166) |
| 7-4 | 서버를 오래 붙잡거나 응답이 큰 요청 | 목록·통계 조회, DB 연결 | 한 요청이 줄 수 있는 가장 큰 응답. DB가 느리거나 멈췄을 때 요청이 얼마나 쌓이는지 (연결을 기다리는 시간, 스레드 수) | 고침 (#158, #160, #162, #163, #165, #166). 큰 응답이 web의 임시 공간을 차지할 수 있는 것은 받아들임 (web은 꺼지지 않고, 그동안 놓친 push는 누락 복구가 다시 가져옴, 2026-12-26) |

## 8. 판정과 원장 (3장, 5.10~5.12, T9, T22, T23)

| 번호 | 볼 것 | 볼 곳 | 확인하는 방법 | 결과 |
|---|---|---|---|---|
| 8-1 | 원장을 고치거나 지울 수 있는 길 | `ledger`, `deploy/db/ledger-revoke.sql` | 앱 DB 계정으로 UPDATE·DELETE가 막히는지. 열어 둔 칸(메모)의 범위 | 문제 없음 (앱 DB 계정으로 원장의 모든 열 고치기·지우기·비우기를 해 보고 메모 열만 열려 있는 것을 확인. 백업을 복원한 뒤 런북대로 권한을 회수했을 때도 같음, 0a48e2f) |
| 8-2 | 벌금이 두 번 붙거나 빠지는 경우 | 판정 배치, 이의 정정, 다시 판정, 계정 삭제 | 테스트가 빠뜨린 순서로 겹치게 돌리기 | 문제 없음 (판정 배치·늦은 풀이·이의 결정·다시 판정·백필·탈퇴·계정 삭제를 여러 순서로 겹쳐 돌리고, 날마다 벌금 수와 금액을 SQL로 확인, 0a48e2f) |
| 8-3 | 풀이를 꾸며 판정을 바꾸는 길 | 자동 인증, 수동 인증, 문제 지정 | 같은 문제를 이름만 바꿔 내기, 지난 날로 내기, 기준 시각을 바꾼 직후에 내기 | 받아들임 (아는 사람끼리 하는 스터디이고, 초대 기한과 내보내기로 막을 수 있음, 2026-12-26) |
| 8-4 | 방장과 관리자가 한 일이 기록에 남는가 | 원장 직접 기록, 이의 결정, 규칙 변경, 관리자 도구 | 한 사람이 남의 벌금을 흔적 없이 바꿀 수 있는지 | 고침 (#171) |

## 9. 비밀과 개인정보 (9.6, 9.8, R16, T30)

| 번호 | 볼 것 | 볼 곳 | 확인하는 방법 | 결과 |
|---|---|---|---|---|
| 9-1 | 로그·지표·알림에 비밀이나 개인정보 | 앱 로그, Nginx 접속·오류 로그, 지표 태그, 운영 채널 알림, 관리자 도구의 응답 | 정상·실패 흐름을 모두 돌린 뒤 토큰, 웹훅 주소, 이메일, 로그인명, 주소에 붙은 값을 검색. 이름에 줄바꿈을 넣어 로그를 꾸밀 수 있는지 | 고침 (#168, #169). 남은 한계 하나는 받아들임 (서버 관리자만 볼 수 있고 30일 안에 지워짐, 2026-12-26) |
| 9-2 | 레포와 산출물에 비밀 | 커밋 기록 전체, 이미지 레이어, 화면 빌드 결과 | 비밀 검사 도구(gitleaks 등)를 전체 기록에, 이미지와 빌드 결과는 파일 목록과 소스맵 | 문제 없음 (gitleaks에 규칙을 더해 커밋 기록과 파일의 모든 버전, CI가 올린 이미지 둘의 레이어·환경 변수, 화면 빌드 결과를 검사. 소스맵 없음, 0a48e2f) |
| 9-3 | 디스코드 웹훅 주소 암호화 | `notification/discord/DiscordWebhookCipher` | 방식, 매번 다른 nonce를 쓰는지, 틀린 키일 때, 키를 바꾸는 동안 | 문제 없음 (AES-256-GCM. 같은 주소도 암호문이 매번 다름. 바꾼 암호문·다른 스터디로 옮긴 암호문이 풀리지 않는 것은 있는 테스트로 봄. 두 키를 함께 쓰는 동안, 옛 키를 뺀 뒤, 틀린 키로 앱을 띄워 봄, 0a48e2f) |
| 9-4 | 비밀을 바꾸는 절차 | `docs/ops/runbooks/secret-rotation.md` | 9.6 표의 비밀마다 절차가 있고 지금 설정과 맞는지 (실제 연습은 13-8) | 문제 없음 (9.6 표의 비밀마다 런북, 환경 변수 예시, 앱 설정과 맞댐. 웹훅 시크릿과 디스코드 암호화 키는 로컬에서 런북대로 바꿔 봄, 0a48e2f) |
| 9-5 | 보관 기간이 지나면 지워지는가 | `github/retention`, `notification/retention`, `notification/ops/OpsAlertRetention`, `deploy/compose.yaml`의 로그 설정 | 9.8 표의 줄마다 지우는 코드와 맞대고, 시계를 돌려 실제로 지워지는지. 접속 로그가 얼마나 남는지 | 고침 (#169) |
| 9-6 | 계정을 삭제한 뒤 남는 것 | 5.16, 이름에 `AccountDeletion`이 든 클래스 | 삭제한 뒤 모든 테이블에서 그 사람의 값을 검색 | 고침 (#170) |
| 9-7 | 9.8 표와 실제가 같은가 | 9.8 표, 테이블, 바깥으로 보내는 요청 | 저장하는 값, 바깥으로 보내는 값, 백업에 남는 기간을 비교 (처리방침과의 비교는 13-9) | 고침 (#172) |

## 10. 화면 (7장, 9.7)

| 번호 | 볼 것 | 볼 곳 | 확인하는 방법 | 결과 |
|---|---|---|---|---|
| 10-1 | 보안 헤더가 모든 응답에 붙는가 | `deploy/web/nginx/security-headers.conf`, `default.conf` | 화면, 정적 파일, `/api`, 오류 응답의 헤더를 비교. 개인 데이터가 든 응답에 캐시를 막는 헤더가 있는지 (Cloudflare 캐시는 13-3) | 고침 (#174) |
| 10-2 | CSP와 카카오 SDK | 위와 같음, `frontend/src/share` | 넓게 열린 곳(`unsafe-inline`, 와일드카드), SDK의 버전과 무결성 값이 고정돼 있는지 | 고침 (#177) |
| 10-3 | 서비스 워커 | `frontend/public/sw.js` | 알림을 눌렀을 때 여는 주소, 캐시에 개인 데이터가 남는지 | 고침 (#173) |
| 10-4 | 브라우저에 남는 값 | `localStorage`, `sessionStorage`, 조회 캐시, 푸시 구독 | 같은 브라우저에서 로그아웃하고 다른 사람이 로그인했을 때 앞 사람의 데이터나 알림이 보이는지 | 고침 (#176) |

## 11. 배포 파일 (9.2, 9.4, 9.6, 9.7)

| 번호 | 볼 것 | 볼 곳 | 확인하는 방법 | 결과 |
|---|---|---|---|---|
| 11-1 | 컨테이너 권한 | `Dockerfile`, `deploy/web/Dockerfile`, `deploy/compose.yaml` | root가 아닌지, 더 줄일 권한(읽기 전용, capability), `docker.sock`, 공개된 포트, 메모리 제한, 이미지를 다이제스트로 고정했는지 | 고침 (#180). 복구와 롤백 때 사람이 직접 돌리는 `postgres:17`에 다이제스트를 고정하지 않은 것은 받아들임 (서버에서 계속 도는 것이 아니고 공식 이미지이며, 문서의 명령 여러 곳을 함께 올려야 함, 2026-12-27) |
| 11-2 | 앱이 믿는 프록시 헤더 | `deploy/web/nginx/proxy-to-app.conf`, `default.conf` | 바깥에서 `X-Forwarded-*`·`CF-Connecting-IP`·`Host`를 넣어 보기 | 받아들임 (web은 서버에 포트를 열지 않아 바깥의 요청은 Cloudflare를 거쳐서만 들어옴. 믿는 범위를 더 좁히려면 Docker 네트워크의 주소를 고정해야 해서 얻는 것이 적음, 2026-12-27) |
| 11-3 | 밖에서 보이면 안 되는 주소 | `/actuator/**`, API 문서 | Nginx를 거쳐서, 또 경로를 인코딩하거나 `//`를 넣어 불러 보기 | 문제 없음 (`/actuator/**`, API 문서, `/admin/**`, `/error`를 인코딩, `//`, `..`, `;`, 대소문자로 바꾼 약 190가지로 Nginx를 거쳐 불러 봄. Cloudflare Access가 고르는 경로는 13-3에서 봄, 5657c60) |
| 11-4 | 배포 타이머가 믿는 것 | `deploy/scripts/deploy.sh`, `prod` 태그 | 태그를 옮길 수 있는 사람과 토큰(GHCR 설정은 사람이 봐요), 받은 이미지가 CI에서 만든 것인지 아는 방법 | 고침 (#175). GHCR 설정은 문제 없음 (사람이 두 패키지의 설정 화면에서 봄, 2026-12-27) |
| 11-5 | 배포·백업 스크립트의 비밀 | `deploy/scripts`, `deploy/systemd` | 명령 인자와 로그에 비밀이 보이는지, 암호화 전의 백업 파일이 남는지 (서버의 키로 백업을 지울 수 있는지는 13-6) | 고침 (#179) |
| 11-6 | DB 계정의 권한 | `deploy/db/roles.sql`, `schema.sql` | 앱·마이그레이션·백업 계정이 꼭 필요한 권한만 가졌는지 | 고침 (#178) |
| 11-7 | DB 연결 | `deploy/compose.yaml`, `deploy/env/app.env.example`, `deploy/scripts` | 앱과 백업이 인증서까지 확인하며 붙는지(`verify-full`), 틀린 인증서면 거절하는지 | 문제 없음 (다른 인증 기관, 다른 호스트 이름, TLS 없는 서버에 앱·Flyway·백업을 붙여 봄. 맞는 인증서에서만 붙음, 5657c60) |

## 12. CI와 의존성 (9.2, 9.7)

| 번호 | 볼 것 | 볼 곳 | 확인하는 방법 | 결과 |
|---|---|---|---|---|
| 12-1 | 워크플로 권한과 고정 | `.github/workflows/ci.yml` | 작업마다 권한이 꼭 필요한 만큼인지, 포크 PR이 비밀이나 쓰기 권한에 닿는지, 액션이 커밋 SHA로 고정됐는지, 누구나 받을 수 있는 아티팩트에 백업이나 비밀을 올리지 않는지 | 문제 없음 (워크플로를 읽고, 고정한 액션 커밋을 모두 원래 레포의 버전 태그와 대조함. `trivy-action`이 안에서 부르는 `setup-trivy`는 커밋으로 고정된 것만 봄, `29009d9`) |
| 12-2 | 알려진 취약점 | Gradle, npm, 베이스 이미지 | 지금 버전을 스캔하고, 무시하기로 한 항목의 까닭이 아직 맞는지. 열려 있는 Dependabot PR(2026-12-24에 11개)도 함께 | 고침 (#183, #184, #185, #189, #191). master `29009d9`의 이미지 검사와 `npm audit`가 통과했고, 무시하기로 한 항목의 까닭이 아직 맞고, 열린 Dependabot PR은 없음 |
| 12-3 | 에이전트에게 준 권한 | `.claude/`, 세션의 GitHub 권한 | 이슈·리뷰·외부 문서에 섞인 지시를 따르게 만들 수 있는지, 훅이 막는 범위 | 받아들임 (master 병합은 사람이 하고, 서버는 master CI가 서명한 이미지만 배포함 (#175), 2026-12-27) |
| 12-4 | 레포 설정 (사람) | 브랜치 보호(H-00), 코드·비밀 스캐닝, 협업자, 설치한 앱과 토큰 | 설정 화면에서 확인. 쓰지 않는 앱과 토큰 지우기 | 문제 없음 (사람이 설정 화면에서 봄. Dependabot 알림·보안 업데이트, 비밀 스캐닝과 push 보호, CodeQL, 비공개 취약점 신고를 켜고, 쓸 수 있는 액션을 좁히고 커밋 고정을 필수로 함, 2026-12-27) |

## 13. 실제 서버와 계정 (사람, 9.4~9.6, 9.10)

| 번호 | 볼 것 | 볼 곳 | 확인하는 방법 | 결과 |
|---|---|---|---|---|
| 13-1 | 열린 포트 | Lightsail 방화벽 (IPv4, IPv6) | 바깥에서 포트 스캔 | |
| 13-2 | SSH, OS, 비밀 파일 | 서버, `/etc/studybot/` | 키로만 로그인, root 로그인 꺼짐, 자동 보안 업데이트, 비밀 파일의 소유자와 권한 | |
| 13-3 | Cloudflare | 대시보드 | `/admin` Access, `/api/*`·`/oauth2/*`·`/login/*` 요청 수 제한(`/webhooks/*`는 빠지는지), 캐시 규칙(정적 파일만, `sw.js`와 `index.html`은 빠지는지), 'Always Use HTTPS', HSTS, Bot Fight Mode 꺼짐, 터널로만 들어오는지, 로그에 초대 토큰이 남는지 | |
| 13-4 | Supabase | 대시보드 | Data API 꺼짐, SSL 강제, IP 제한 | |
| 13-5 | 계정과 앱 권한 | AWS, GitHub, Cloudflare, Supabase, 카카오, 디스코드, UptimeRobot | 2단계 인증과 복구 수단, AWS 액세스 키가 없는지, 그 밖에 쓰지 않는 키. GitHub App이 가진 권한이 4.6과 같은지, 카카오 JavaScript 키가 등록한 도메인에서만 되는지 | |
| 13-6 | 백업 | R2 대시보드, 서버 | 서버의 키로 백업을 지우지 못하는지 (H-07에서 확인하는 것), 백업을 되살려 보기 | |
| 13-7 | 알림 | 예산, 헬스체크, 백업 실패, 운영 채널 | 일부러 내서 실제로 오는지 | |
| 13-8 | 비밀 교체 연습 | `docs/ops/runbooks/secret-rotation.md` | 하나를 골라 실제로 바꿔 보기 (9.6) | |
| 13-9 | 개인정보처리방침 | `/privacy` (H-08) | 게시됐는지, 9-7에서 본 실제와 같은지 | |

### 13절 확인 안내

위 표를 실제로 보는 방법이에요. 에이전트는 서버와 계정에 접근하지 않아서, 사람이 보고 결과를 세션 대화로 알려 주면 에이전트가 기준과 맞대어 결과 칸을 채워요 (사람이 정함 2026-12-29 "안내서 쓰고 대화로 확인"). 2026-12-29에는 계정도 서버도 없어서 아직 하나도 보지 않았어요.

기준은 스펙(4.6, 9.4~9.6, 9.8, 9.10)과 `deploy/README.md`예요. 스펙에 없는데 에이전트가 더한 기준은 **(제안)**, 확인하지 못한 것은 **(추측)**으로 적었어요. 화면의 메뉴 이름은 2026-12-29에 공식 문서로 봤고, 서비스가 바꿀 수 있어요.

**순서:** H-11을 먼저 끝내요. 그 전에는 앱을 올리지 않아요. 그다음 계정과 서버를 준비하며(H-07) 아래 순서로 봐요. 번호는 `deploy/README.md` '처음 적용하기'예요. 여러 날에 나눠 해도 돼요.

1. 계정을 만들며 **가**
2. 서버를 만들면 바로 **나**의 13-1과 13-2의 SSH·자동 업데이트
3. README 1~11번과, 12번의 로그 보관 명령까지
4. **나**의 나머지
5. README 12번의 타이머 켜기. **켜면 1분 안에 앱이 떠서 바깥에 열려요.** 그래서 4까지 끝난 다음에 켜요
6. README 13~16번을 하고 **다**
7. 운영을 시작하기 전에 **라**

새 세션에서는 "보안 점검 5번 묶음 이어서 해. '나'까지 준비했어"처럼 말하면 돼요.

| 때 | 볼 항목 |
|---|---|
| 가. 계정을 만들 때 | 13-5, 13-4의 Data API와 SSL |
| 나. 서버를 만든 뒤, 배포 타이머를 켜기 전 | 13-1, 13-2, 13-3의 설정, 13-4의 IP 제한, 13-6의 버킷 잠금 |
| 다. 앱을 올린 뒤 | 13-1 다시, 13-3의 HSTS와 실제 요청, 13-6의 되살리기, 13-7 |
| 라. 운영을 시작하기 전 | 13-8, 13-9 |

**결과를 알려 줄 때 가릴 것**

- **보내지 않는 것:** 비밀번호, 키, 토큰, 웹훅 주소, 복구 코드, env 파일의 내용.
- **다른 글자로 바꿀 것:** 서버 IP, 내 집 IP, 도메인, Supabase 프로젝트 ref, Cloudflare 팀 이름(`….cloudflareaccess.com`의 앞부분), 계정 ID, 이메일. 예: `<서버 IP>`. 화면 캡처보다 글로 적는 것이 안전해요.
- 기준과 다르게 나온 것은 이 파일이나 PR에 적지 않고 대화로만 알려 줘요 (위 '점검할 때 지킬 것').

#### 가. 계정을 만들 때

**13-5 계정과 앱 권한**

| 계정 | 볼 화면 | 통과 기준 |
|---|---|---|
| AWS | 루트로 로그인 → 오른쪽 위 계정 이름 → Security credentials | MFA가 있고, Access keys가 비어 있음 (9.6). 가입 메일과 전화번호가 지금 쓰는 것이고, 기기를 잃었을 때 쓸 두 번째 MFA가 있음 (제안). IAM 사용자를 만들었다면 그 사용자도 MFA가 있고 액세스 키가 없음 |
| GitHub | Settings → Password and authentication | 2단계 인증이 켜져 있고 복구 코드를 내려받아 둠 |
| Cloudflare | My Profile → Authentication | 2단계 인증이 켜져 있고 백업 코드를 보관함. My Profile의 API 토큰 목록에 쓰지 않는 것이 없음 |
| Supabase | Account settings → Security | MFA가 켜져 있고 복구 코드 10개를 보관함 (만들 때 한 번만 보여 줌) |
| 카카오, 디스코드 | 각 계정의 보안 설정 | 2단계 인증이 켜져 있고 복구 수단이 있음 |
| UptimeRobot | 대시보드 왼쪽 아래의 `…` → Security | 2단계 인증이 켜져 있음 (9.6. 무료 플랜에서도 돼요). 가입은 README 16번에 있지만, 계정은 이때 미리 만들어 함께 봐요 (제안) |

- 복구 코드는 그 계정의 2단계 인증 기기와 다른 곳에 둬요. 휴대폰 하나를 잃어도 들어갈 수 있어야 해요 (제안).
- **GitHub App(운영용):** GitHub의 Settings → Developer settings → GitHub Apps → Edit → Permissions & events를 4.6과 맞대요.
    - Repository의 Contents와 Metadata만 Read-only이고, 나머지는 Repository·Organization·Account 모두 No access예요.
    - 이벤트는 `push`를 구독해요. 설치 이벤트는 목록에 없어도 와요 (추측. 앱을 올린 뒤 Recent Deliveries에서 봐요).
    - 'Expire user authorization tokens'는 켜져 있고 'Request user authorization (OAuth) during installation'은 꺼져 있어요. Private key와 client secret은 지금 쓰는 것 하나씩만 있어요.
- **카카오 JavaScript 키:** 카카오 디벨로퍼스의 [앱] → [플랫폼 키] → [JavaScript 키]에서 JavaScript SDK 도메인에 운영 도메인만 있는지 봐요. 등록하지 않은 도메인의 요청은 카카오가 거절해요. 개발할 때 넣은 `localhost`가 있으면 지워요 (제안).

근거: [AWS 루트 사용자 액세스 키](https://docs.aws.amazon.com/IAM/latest/UserGuide/id_root-user_manage_delete-key.html), [GitHub 복구 코드](https://docs.github.com/en/authentication/securing-your-account-with-two-factor-authentication-2fa/configuring-two-factor-authentication-recovery-methods), [Cloudflare 2단계 인증](https://developers.cloudflare.com/fundamentals/user-profiles/2fa/), [Supabase MFA](https://supabase.com/docs/guides/platform/multi-factor-authentication), [GitHub App 설정](https://docs.github.com/en/apps/maintaining-github-apps/modifying-a-github-app-registration), [카카오 앱 설정](https://developers.kakao.com/docs/ko/app-setting/app), UptimeRobot [2단계 인증](https://help.uptimerobot.com/en/articles/11588518-set-up-two-factor-authentication-2fa-in-uptimerobot)과 [요금](https://uptimerobot.com/pricing.md)

**13-4 Supabase: Data API와 SSL**

- **Data API:** 대시보드의 Data API 화면에서 'Enable Data API'가 꺼져 있어요. 바깥에서 불러 보는 것으로는 꺼졌는지 알기 어려우니 스위치를 봐요.
- **SSL:** Database Settings → SSL Configuration의 'Enforce SSL on incoming connections'가 켜져 있어요. **새 프로젝트는 꺼져 있어요.** 정말 거절하는지는 '나'에서 봐요.

근거: [Data API 끄기](https://supabase.com/docs/guides/api/securing-your-api), [SSL Enforcement](https://supabase.com/docs/guides/platform/ssl-enforcement)

#### 나. 서버를 만든 뒤, 배포 타이머를 켜기 전

**13-1 열린 포트**

Lightsail의 새 Linux 서버는 **SSH(22번)와 HTTP(80번)를 모든 IP에, IPv4와 IPv6 방화벽 양쪽에** 열어 둬요. 두 방화벽은 따로라서 하나를 고쳐도 다른 하나는 그대로예요. 인스턴스 → Networking에서 고쳐요.

- **IPv4 Firewall:** 80번 규칙을 지워요. 22번은 'Restrict to IP address'로 내 IP만 넣고 'Allow Lightsail browser SSH/RDP'를 켜요 (9.6).
- **IPv6 Firewall:** 같은 일을 다시 하거나, 쓰지 않으면 이 인스턴스의 IPv6를 꺼요.

바깥에서는 이렇게 봐요. 내 서버의 주소가 맞는지 먼저 확인해요. 막힌 포트는 답이 없어서 몇 분 걸릴 수 있어요.

```bash
nmap -Pn -p- --min-rate 1000 <서버 IPv4>
```

IPv6를 켜 뒀으면 이것도 해요.

```bash
nmap -6 -Pn -p- --min-rate 1000 <서버 IPv6>
```

| 어디서 | 통과 기준 |
|---|---|
| 22번을 허용한 내 인터넷에서 | `22/tcp open`만 보임 |
| 다른 인터넷에서 (예: 휴대폰 테더링) | `open`이 하나도 없음 |

서버 안에서도 봐요. `0.0.0.0`, `[::]`, `*`에서 듣는 것이 SSH뿐이면 돼요. `127.`으로 시작하는 주소와, 주소를 받아 오는 `systemd-network`(68번, 546번)는 괜찮아요.

```bash
sudo ss -tulpn
```

근거: [Lightsail 방화벽](https://docs.aws.amazon.com/lightsail/latest/userguide/understanding-firewall-and-port-mappings-in-amazon-lightsail.html), [방화벽 규칙 고치기](https://docs.aws.amazon.com/lightsail/latest/userguide/amazon-lightsail-editing-firewall-rules.html)

**13-2 SSH, OS, 비밀 파일** (서버에서. Ubuntu 24.04 컨테이너에서 맞는 설정과 틀린 설정으로 돌려 봤어요)

SSH는 설정 파일을 하나씩 읽는 대신, 모두 합쳐 계산한 값을 봐요. 도는 SSH가 아니라 지금 파일로 계산한 값이라, 파일을 고쳤으면 먼저 `sudo systemctl restart ssh`를 해요. `passwordauthentication`, `kbdinteractiveauthentication`, `permitrootlogin`, `permitemptypasswords`가 모두 `no`, `pubkeyauthentication`이 `yes`예요.

```bash
sudo sshd -T | grep -E '^(passwordauthentication|kbdinteractiveauthentication|permitrootlogin|pubkeyauthentication|permitemptypasswords) '
```

- `openssh-server`를 막 설치한 상태에서는 비밀번호 로그인이 켜져 있고 `permitrootlogin`은 `without-password`(키로는 root 로그인 가능)였어요.
- `/etc/ssh/sshd_config.d/`에서는 **이름이 앞선 파일이 이겨요.** `50-cloud-init.conf`가 비밀번호 로그인을 켜 두면 `99-`로 시작하는 파일로는 끄지 못해요. `00-`으로 시작하는 이름을 써요.
- 고칠 때는 `sudo sshd -t`로 문법을 보고 다시 시작해요. 지금 접속을 끊지 말고, 새 창에서 다시 접속되는지 먼저 봐요.

내 PC에서는 비밀번호로 들어가지지 않는지 봐요. 비밀번호를 묻지 않고 `Permission denied (publickey)`가 나와야 해요.

```bash
ssh -o PubkeyAuthentication=no ubuntu@<서버 IP>
```

자동 보안 업데이트는 두 값이 `"1"`이고, 목록에 `-security`로 끝나는 줄이 있으면 돼요.

```bash
apt-config dump APT::Periodic::Update-Package-Lists APT::Periodic::Unattended-Upgrade
apt-config dump | grep 'Unattended-Upgrade::Allowed-Origins::'
```

- 기본 목록에는 우분투의 저장소만 있어요. Docker 공식 저장소에서 받은 Docker Engine은 저절로 올라가지 않으니 한 달에 한 번 손으로 올려요 (제안).
- 자동 재부팅은 기본으로 꺼져 있어요. `/var/run/reboot-required`가 있으면 재부팅해야 새 커널이 적용돼요 (제안).

비밀 파일은 `deploy/README.md` '서버 파일 위치'의 표와 맞대요. 이 명령은 내용을 보여 주지 않아요.

```bash
sudo stat -c '%a %U:%G %u:%g %n' /etc/studybot/*.env /etc/studybot/secrets/* /etc/studybot/backup-recipients.txt /etc/systemd/journald.conf.d/zz-studybot.conf /var/lib/studybot
sudo find /opt/studybot/repo ! -type l \( ! -user root -o -perm /022 \) | head
```

| 파일 | 통과 기준 |
|---|---|
| `app.env`, `tunnel.env`, `ops.env`, `backup.env` | `600 root:root` |
| `github-app-private-key.pem` | `400`, `10001:10001` (이름은 `UNKNOWN`으로 보여요) |
| `supabase-ca.crt`, `backup-recipients.txt`, `zz-studybot.conf` | `644 root:root` |
| `/var/lib/studybot` | `700 root:root` |
| `/opt/studybot/repo` | 두 번째 명령에 아무것도 나오지 않음. 여기의 스크립트를 root가 실행하니, 주인이 root가 아니거나 다른 사용자가 고칠 수 있는 파일이 있으면 안 돼요 |

백업의 개인키가 서버에 없는지도 봐요. 아무 파일도 나오지 않아야 해요.

```bash
sudo grep -rlE 'AGE-SECRET-KEY-1[0-9A-Z]{20}' /etc/studybot /root /home
```

9.6 '서버 (OS)'의 나머지도 이때 함께 봐요 (제안. 13절 표에는 없어요). `swapon --show`에 스왑이 보여요. README 12번의 로그 보관 확인 명령에서는 `Storage=persistent`, `MaxFileSec=1day`, `MaxRetentionSec=29day`, `SystemMaxUse=2G`가 보이고 맨 마지막 줄이 `ForwardToSyslog=no`예요.

**13-3 Cloudflare: 설정**

| 설정 | 볼 화면 | 통과 기준 |
|---|---|---|
| 터널 | Zero Trust의 Tunnel, 도메인의 DNS | 상태가 HEALTHY(cloudflared가 떠야 보이니 '다'에서). 공개 호스트 이름은 운영 도메인 → `http://web:8080` 하나. DNS에 서버 IP를 가리키는 레코드가 없음 |
| `/admin` 보호 | Zero Trust → Access controls → Applications | 운영 도메인의 `admin` 경로가 있고, 정책이 내 이메일만 허용. 경로를 `admin/*`로 적으면 `/admin` 자체는 빠지는데, 거기에는 `/admin/`으로 옮기는 응답뿐이라 괜찮아요 |
| 요청 수 제한 | Security rules | `deploy/README.md` 9번의 식·값과 같고 켜져 있음. 식에 `/webhooks/`가 없음 |
| Bot Fight Mode | Security Settings → Bot traffic | 꺼짐. WAF 규칙으로는 예외를 만들 수 없어요 |
| Always Use HTTPS | SSL/TLS → Edge Certificates | 켜짐. SSL/TLS 모드가 Off면 이 항목이 보이지 않아요 |
| HSTS | 위와 같은 화면 | 아직 꺼져 있음. 앱을 올린 뒤 README 15번에서 켜고 '다'에서 봐요 |
| 브라우저 캐시 | Caching의 Browser Cache TTL | Respect Existing Headers. 다른 값이면 `sw.js`의 `no-cache`를 더 긴 값으로 바꿀 수 있어요 (제안) |
| 캐시 규칙 | Cache Rules | 모든 것을 캐시하는 규칙이 없음 |
| 주소 정리 | Rules의 URL normalization | 'Normalize incoming URLs'가 켜짐 (기본값). 꺼지면 글자를 바꿔 적은 주소를 위 규칙들이 놓칠 수 있어요 (제안) |

공격받을 때 켤 Under Attack Mode가 도메인 첫 화면의 Quick Actions에 있는 것도 봐 둬요 (9.5).

근거: [Access 경로](https://developers.cloudflare.com/cloudflare-one/access-controls/policies/app-paths/), [Bot Fight Mode](https://developers.cloudflare.com/bots/get-started/bot-fight-mode/), [Always Use HTTPS](https://developers.cloudflare.com/ssl/edge-certificates/additional-options/always-use-https/), [HSTS](https://developers.cloudflare.com/ssl/edge-certificates/additional-options/http-strict-transport-security/), [Browser Cache TTL](https://developers.cloudflare.com/cache/how-to/edge-browser-cache-ttl/set-browser-ttl/), [URL normalization](https://developers.cloudflare.com/rules/normalization/settings/), [Under Attack Mode](https://developers.cloudflare.com/fundamentals/reference/under-attack-mode/)

**13-4 Supabase: IP 제한과 SSL이 정말 거절하는지**

Database Settings → Network Restrictions에 서버의 고정 IP(`/32`)만 있고 `0.0.0.0/0`과 `::/0`이 없어요. 내 PC를 잠깐 더했다면 지워요.

`-w`는 비밀번호를 묻지도 보내지도 않게 해요. 그래서 비밀번호 단계까지 갔는지로 거절하는지 알 수 있어요. SSL은 서버에서, IP 제한은 내 PC에서 봐요 (Docker가 있어야 해요).

```bash
sudo docker run --rm postgres:17 psql -w "host=<Session pooler 호스트> port=5432 dbname=postgres user=studybot_app.<프로젝트 ref> sslmode=disable" -c 'select 1'
```

```bash
docker run --rm postgres:17 psql -w "host=<Session pooler 호스트> port=5432 dbname=postgres user=studybot_app.<프로젝트 ref> sslmode=require" -c 'select 1'
```

둘 다 `no password supplied`가 나오면 **실패**예요. 그 연결을 받아 줬다는 뜻이에요. 다른 오류로 끊기면 거절한 거예요. Supabase가 어떤 문장으로 거절하는지는 확인하지 못했어요 (추측. 로컬 PostgreSQL에서만 돌려 봤어요). 호스트 이름을 틀려도 다른 오류가 나오니, 서버에서 두 번째 명령을 돌려 `no password supplied`가 나오는 것으로 주소가 맞는지 봐요.

근거: [Network Restrictions](https://supabase.com/docs/guides/platform/network-restrictions)

**13-6 백업: 서버의 키로 지우지 못하는지**

- `deploy/README.md` 10번의 '확인' 명령을 돌려요. `PUT 200`, `DELETE 409`가 나와야 해요.
- R2 버킷의 Settings에 접두사 `studybot/`의 잠금 29일과 수명 주기 30일이 있어요.
- 서버에 넣은 API 토큰은 그 버킷 하나의 Object Read & Write예요. Admin 권한이면 서버에서 잠금을 풀 수 있어요.
- 같은 화면의 Public Development URL이 꺼져 있고 Custom Domains가 비어 있어요 (제안. 버킷은 기본이 비공개예요).

근거: [R2 공개 버킷](https://developers.cloudflare.com/r2/buckets/public-buckets/)

#### 다. 앱을 올린 뒤

**13-1 다시:** '나'의 두 스캔과 `ss`를 한 번 더 해요. 결과가 같아야 해요. 컨테이너가 포트를 열지 않아서 앱을 올려도 달라지지 않아요.

**13-3 Cloudflare: HSTS와 실제 요청** (내 PC에서. 로그인하지 않은 요청만 보내요)

HSTS는 README 15번에서 켰어요. SSL/TLS → Edge Certificates에서 Max Age Header가 1개월, Apply HSTS policy to subdomains와 Preload가 Off인지 봐요 (9.5). No-Sniff Header도 Off예요 (README 15번).

먼저 HTTP가 HTTPS로 옮겨지는지 봐요. `301 https://<운영 도메인>/`이 나와야 해요.

```bash
curl -s -o /dev/null -w '%{http_code} %{redirect_url}\n' http://<운영 도메인>/
```

캐시와 HSTS는 아래를 통째로 붙여 넣어요. 캐시를 보려고 `sw.js`와 `/assets/` 파일은 두 번씩 불러요.

```bash
H=https://<운영 도메인>
show() { printf '%-34s ' "$1"; curl -s -o /dev/null -D - "$H$1" | tr -d '\r' | awk 'NR==1{s=$2} {k=tolower($1)} k=="cache-control:"{$1="";c=$0} k=="cf-cache-status:"{f=$2} k=="strict-transport-security:"{$1="";t=t $0} END{print s " | cache:" c " | cf: " f " | hsts:" t}'; }
JS=$(curl -s "$H/" | grep -oE '/assets/[^"]+\.js' | head -1)
for p in / /sw.js /sw.js "$JS" "$JS" /api/me; do show "$p"; done
```

| 주소 | 통과 기준 |
|---|---|
| 모두 | `hsts:`가 `max-age=2592000`이고 `includeSubDomains`와 `preload`가 없음 (9.5). 12개월로 올린 뒤에는 `31536000` (추측. Cloudflare 문서에는 12개월로만 나와요). 값이 두 개 보이거나, 올리기 전인데 `/api/me`에만 `31536000`이나 `includeSubDomains`가 보이면 앱의 값이 새어 나온 거예요 |
| `/`, `/sw.js` | `200`, `cache: no-cache`, `cf:`가 `HIT`이 아님. Cloudflare는 `.js`를 기본으로 캐시할 수 있는 파일로 봐서 `sw.js`를 따로 봐요 |
| `/assets/….js` | `200`, `cache: public, max-age=31536000, immutable`, 두 번째에 `cf: HIT` |
| `/api/me` | `401`, `cache:`에 `no-store`, `cf:`가 `HIT`이 아님 |

`/admin`은 글자를 바꿔 적어도 Access가 막아야 해요. 모두 `302`이고 옮겨 갈 주소가 `cloudflareaccess.com`이면 돼요. `200`, `401`, `403`이면 요청이 Access를 지나 서버까지 온 거예요. 앱이 다시 막고 있어도 Access 설정을 고쳐야 해요.

```bash
for p in /admin/ops /admin/notifications /%61dmin/notifications //admin/notifications /admin/; do
  curl -s -o /dev/null --path-as-is -w "$p %{http_code} %{redirect_url}\n" "$H$p" | cut -c1-110
done
```

요청 수 제한은 10초에 100번이 넘게 보내 봐요. `401`과 `429`가 섞여 나와야 해요. `429`가 없으면 규칙이 듣지 않는 거예요. 10초 뒤에 풀려요.

```bash
seq 150 | xargs -P 20 -I{} curl -s -o /dev/null -w '%{http_code}\n' "$H/api/me" | sort | uniq -c
```

- **웹훅:** GitHub App 설정 → Advanced → Recent Deliveries에 `push`와 설치 이벤트(`installation`, 레포를 더하거나 빼면 `installation_repositories`)가 모두 2xx로 있고, Cloudflare의 Security Events에 `/webhooks/`가 없어요.
- **초대 토큰:** 초대 링크를 하나 만들어 열어 본 뒤, Cloudflare의 Security Analytics와 Security Events에서 `/api/invitations/`를 찾아요. 목록은 요청의 일부만 보여 주고 늦게 올라올 수 있으니, 링크를 몇 번 열고 같은 때 보낸 다른 요청(예: `/api/me`)이 보이는지 먼저 봐요. 그것은 보이는데 토큰은 보이지 않으면 `문제 없음`이에요. 토큰이 보이면 통과가 아니에요. 며칠 동안 남는지 함께 알려 주고, 받아들일지 사람이 정해요. Nginx의 기록에서는 뺐지만 Cloudflare의 기록은 우리가 끄지 못해요. 확인한 초대는 철회해요.

근거: [Cloudflare 기본 캐시](https://developers.cloudflare.com/cache/concepts/default-cache-behavior/), [CF-Cache-Status](https://developers.cloudflare.com/cache/concepts/cache-responses/), [Security Analytics](https://developers.cloudflare.com/waf/analytics/security-analytics/), [Security Events](https://developers.cloudflare.com/waf/analytics/security-events/)

**13-6 백업: 되살려 보기**

개인키가 있는 PC에서 `docs/ops/runbooks/restore.md`의 1번, 2-a, 3번, 4번을 차례로 하고 '확인 방법'의 쿼리를 돌려요. 연습은 로컬 PostgreSQL에만 해요. 아래 셋이 모두 맞아야 통과예요.

- `pg_restore`가 오류 없이 끝남
- 주요 테이블의 행 수가 백업할 때와 맞음. 백업한 바로 뒤에 Supabase SQL 편집기에서 '확인 방법'의 첫 쿼리(조회만)를 돌려 적어 두고 견줘요
- 소유자와 권한을 보는 네 값이 모두 0. **이 값만으로는 알 수 없어요.** 아무것도 복원하지 않은 빈 DB에서도 0이에요

끝나면 풀어 둔 덤프를 지우고, `docker rm -f -v restore-db && docker network rm restore-practice`로 복원한 DB도 지워요. 둘 다 진짜 개인정보가 들어 있어요. `-v`를 빼면 컨테이너만 지워지고 데이터는 PC의 Docker 볼륨에 남아요. 연습한 날짜를 알려 주면 기록해요.

**13-7 알림**

| 알림 | 일부러 내는 방법 | 통과 기준 |
|---|---|---|
| 배포 결과 | 첫 배포 때 저절로 와요 | 운영 채널에 '✅ 배포 성공' |
| 백업 성공 | `sudo systemctl start studybot-backup.service` | '✅ 백업 성공' |
| 백업 실패 | 아래 명령. 백업을 만들기 전에 멈춰서 DB와 R2에는 닿지 않아요 | '❌ 백업 실패 (설정 확인)' |
| 앱용 운영 웹훅 | 아래 명령. 앱은 문제가 있을 때만 보내서, 주소가 맞는지만 봐요 | `204`가 나오고 운영 채널에 글이 옴 |
| 외부 헬스체크 | README 16번의 '확인'. UptimeRobot 모니터의 주소를 잠깐 없는 주소로 바꿨다가 되돌려요 | 멈춤과 되살아남이 운영 채널에 옴 (9.5, 9.9). 끝난 뒤 모니터의 주소가 `https://<운영 도메인>/actuator/health`, 간격이 5분이고 상태가 Up. 순서 6에서 이미 했으면 다시 하지 않고 그때 온 알림으로 봐요 |
| AWS 예산 | 월 $15 예산과 따로, 받는 주소가 같은 아주 작은 금액의 시험용 예산을 만들고 확인한 뒤 지워요 (제안) | 월 $15 예산이 있고(9.5), 시험용 예산의 메일이 옴. 예산 정보는 하루에 많아야 세 번 바뀌어서 다음 날까지 기다려요 |

백업 실패는 공개키 파일의 이름을 잠깐 바꿔서 내요. 마지막 줄까지 해야 다음 백업이 돌아요. 가운데 줄은 실패했다고 나오는 것이 맞아요.

```bash
sudo mv /etc/studybot/backup-recipients.txt /etc/studybot/backup-recipients.txt.off
sudo systemctl start studybot-backup.service
sudo mv /etc/studybot/backup-recipients.txt.off /etc/studybot/backup-recipients.txt
```

외부 헬스체크에서 없는 주소로 바꾸고 10분(제안)을 기다려도 멈춤 알림이 오지 않으면, 먼저 UptimeRobot에서 모니터의 상태를 봐요. Down이면 웹훅 주소나 모니터의 알림 연결이 틀린 것이니 주소를 되돌리고 README 16번을 다시 봐요. 계속 Up이면 404를 멈춤으로 세지 않는 거예요 (추측). **그때만** 모니터의 주소를 되돌린 뒤 아래 명령으로 cloudflared를 잠깐 멈춰 봐요. 그동안 화면과 웹훅이 실패하니 쓰는 사람이 없을 때 해요. 알림이 오면 바로 두 번째 명령으로 다시 켜요. 10분을 기다려도 오지 않으면 다시 켜고 실패로 봐요. 켜지 않으면 서비스가 끊긴 채로 있어요.

```bash
sudo docker compose --env-file /var/lib/studybot/images.env -f /opt/studybot/repo/deploy/compose.yaml stop cloudflared
```

```bash
sudo docker compose --env-file /var/lib/studybot/images.env -f /opt/studybot/repo/deploy/compose.yaml start cloudflared
```

앱용 웹훅은 서버에서 봐요. 주소는 화면과 명령 인자에 드러나지 않아요.

```bash
sudo grep -m1 '^STUDYBOT_OPS_DISCORD_WEBHOOK_URL=' /etc/studybot/app.env | sed -E 's/^[^=]*=(.*)$/url = "\1"/' | curl -sS -K - -H 'Content-Type: application/json' -d '{"content":"[studybot] 앱용 운영 웹훅 확인"}' -o /dev/null -w '%{http_code}\n'
```

Lightsail의 나가는 트래픽 알림과 Supabase의 사용량 메일(9.5)은 켜져 있는지만 봐요. Lightsail의 메일은 받는 주소를 확인하는 메일의 링크를 눌러야 오기 시작해요.

근거: [AWS Budgets](https://docs.aws.amazon.com/cost-management/latest/userguide/budgets-managing-costs.html), [Lightsail 알림](https://docs.aws.amazon.com/lightsail/latest/userguide/amazon-lightsail-notifications.html)

#### 라. 운영을 시작하기 전

**13-8 비밀 교체 연습:** GitHub 웹훅 시크릿을 권해요 (제안). 앱을 두 번 다시 만드는 절차라 순서를 틀리기 쉽고, 틀리면 자동 인증이 멈춰요. `docs/ops/runbooks/secret-rotation.md`의 그 줄대로 바꿔요. **`GITHUB_WEBHOOK_SECRET_PREVIOUS`를 비우고 app을 다시 만든 뒤에** 새로 push한 전달이 2xx면 통과예요. 비우기 전의 2xx로는 알 수 없어요. 앱이 두 값을 모두 받아서 새 값과 옛 값을 바꿔 넣어도 2xx예요. VAPID 키는 연습으로 바꾸지 않아요. 바꾸면 모든 기기가 알림을 다시 켜야 해요.

**13-9 개인정보처리방침:** 본문은 사람이 쓰고 에이전트가 `/privacy`에 옮겨요 (H-08). 지금 그 화면은 자리만 있어요.

- 9.8의 '처리방침에 넣을 것'이 모두 있고, 9.8 표의 줄마다 항목·목적·보관 기간이 맞아요. 본문을 주시면 에이전트가 표와 한 줄씩 맞대요.
- 카카오 공유 결과(H-16)나 디스코드 명령(H-15)을 켰으면 그 내용도 있어요.
- 로그인하지 않은 브라우저에서 `/privacy`가 열리고, 첫 화면에 링크가 있어요.

**결과 칸을 채우는 때:** 두 번에 나눠 보는 항목(13-1, 13-2, 13-3, 13-4, 13-6)은 앞의 것만 끝나면 `보는 중`으로 두고, 다 보면 `문제 없음 (사람이 봄. 본 방법, 날짜)`으로 바꿔요. 아홉 개가 모두 차면 5번 묶음이 끝나고 이 PR을 병합할 수 있어요.

## 14. S29·S30에서 새로 생기는 곳 (각 단계가 끝난 뒤)

S29와 S30이 끝난 뒤에 봤어요. 14-1과 14-2의 '볼 곳'은 확정된 결정 제안서 022에 맞췄어요.

| 번호 | 볼 것 | 볼 곳 | 확인하는 방법 | 결과 |
|---|---|---|---|---|
| 14-1 | 카카오 웹훅의 요청 확인 (S29) | 결정 제안서 022, `notification/kakao/` | 키가 없을 때, 틀릴 때, 비었을 때. 키가 로그에 남는지, 받은 값 가운데 DB에 남는 것이 정한 것뿐인지 | 문제 없음 (로컬 앱에 보내 봄: 키가 없거나 비었거나 다를 때, 여러 가지로 바꿔 쓴 헤더, 키가 없는 서버. 앱·Nginx·DB의 로그와 DB 전체에서 키·토큰·채팅방 값을 찾아봄. DB에는 스터디와 날짜, 전달 ID, 처리 상태만 남음, 29009d9) |
| 14-2 | 공유한 기록을 꾸밀 수 있는가 (S29) | 결정 제안서 022, `notification/kakao/`, `notification/share/` | 다른 스터디나 날짜의 공유로 바꾸기, 방장이 아닌 사람의 공유가 세어지는 길 | 문제 없음 (로컬 앱에 보내 봄: 토큰의 스터디·날짜·서명을 바꾸거나 모양을 바꾼 것, 멤버와 다른 스터디 사람이 받는 카드, 나와의 채팅, 같은 날 여러 번. 방장이 자기 스터디의 지난 날을 다시 세게 하는 것은 결정 제안서 022가 '알려진 한계'로 둔 것이고 지표에만 닿음, 29009d9) |
| 14-3 | 디스코드 서명 (S30, T24) | 5.15, `discord/webhook/` | 변조한 요청, 오래된 타임스탬프, 같은 요청을 다시 보내기 | 문제 없음 (로컬 앱에 점검용 키로 서명해 보내 봄: 본문·타임스탬프·서명을 바꾼 것, 5분 경계의 앞뒤, 이상한 숫자, 겹친 헤더, 큰 본문. 같은 `/면제`와 `/연결`을 취소·해제한 뒤 다시 보내도 바뀌지 않음, 29009d9) |
| 14-4 | 디스코드 계정 연결 코드 (S30) | 5.15, `discord/link/` | 맞혀 보기, 만료, 두 번 쓰기, 남의 코드로 연결하기 | 문제 없음 (로컬 앱에서 해 봄: 틀린·만료된·이미 쓴 코드의 답이 같음, 맞혀 보기 한도, 같은 코드나 여러 코드를 동시에 쓰기, 이미 이어진 계정, 로그인 없이 발급. 코드와 디스코드 사용자 ID가 로그에 없고 DB에는 코드의 해시만 있음, 29009d9) |
| 14-5 | 디스코드 명령의 권한 (S30) | 5.15, `discord/command/`, `progress/MyStudies.java` | 다른 서버나 채널에서 남의 스터디를 보거나 바꾸기 | 문제 없음 (로컬 앱에서 해 봄: 남의 스터디와 없는 스터디의 답이 같음, ID를 여러 모양으로 직접 넣기, 자동완성, 다른 서버와 채널, 내보낸 멤버, 삭제한 계정. 답은 모두 친 사람에게만 보이고 멘션이 꺼져 있음, 29009d9) |
