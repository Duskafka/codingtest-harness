# 진행 기록

세션을 끝낼 때 맨 위에 더해요. 양식은 `docs/workflow.md` 7장에 있어요. 최신 기록이 위에 와요.

## 2026-12-06 S16 묶음 3: GitHub 연결 (세션 3)
- 한 일: 화면 5(`/github`): 설치 전 세 단계 안내(백준허브 [S41] 링크 → 풀이 레포·조직 안내 → App 설치, 설치 주소는 누를 때 받음), 레포 고르기(100개씩 더 보기)·바꾸기, 정지 안내, 연결 뒤 테스트 커밋 확인(`/api/me/solves` 최근 20개 중 GitHub 것 5개, 확인됨·확인 대기, 다시 확인). 홈이 `?github_setup=ok|unverified`를 보면 `/github`로 보내고, 화면은 그때만 3초마다 1분까지 설치를 다시 확인(받은 라우터 상태는 지워 새로 고침엔 다시 안 함). 머리글 'GitHub 연결' 링크, `RequireLogin`·`LoginCheckFailed` 공통 컴포넌트(화면 3·4·5·홈, 로그인 확인이 서버 오류면 로그인 안내 대신 다시 시도), Dependabot npm `typescript`·`@types/node` 메이저 무시
- 상태: 빌드 통과(백엔드 코드는 그대로). 프론트 테스트 98개(새 30개, 리뷰 반영 11개 포함)·lint·typecheck·build 통과, 구현 전 새 테스트 모두 실패, 타이머 테스트 5번 반복 통과. Playwright로 설치 → 돌아옴 → 확인 중 → 레포 고르기 → 연결 → 테스트 커밋, 1분 상한, 정지, 휴대폰·어두운 모드(가짜 API) 확인
- 사람이 정한 것 (2026-12-06, 지시 "이어서 해" 뒤 세션 선택지, 모두 Recommended): 돌아오는 곳 "홈이 /github로 보내기", 테스트 커밋 "내 풀이 최근 기록 보여 주기", 설치 대기 "3초마다 최대 1분 자동", Dependabot #61·#63 "닫고 무시 설정을 묶음 3에"
- 다음: PR 검토·병합(사람), docs PR #64 병합(사람, 나중 병합 쪽이 progress.md 맨 위 충돌을 풂) → 묶음 4 오늘 현황(6)·내 풀이(7)·면제권(8). 화면 5의 '내 풀이' 안내 세 곳(수동 인증·확인 대기 지정)에 화면 7 링크를 묶음 4에서 경로가 생기면 단다(경로는 스펙에 없어 묶음 4 PR에서 제안). 스펙 변경 제안 2(레포 목록 범위 1,000개를 api.md에)
- 리뷰 반영 (CodeRabbit 4개, 모두 반영, 테스트 먼저): `/api/me` 서버 오류를 비로그인과 구분, 레포 더 보기를 서버 범위 1,000개에서 멈추고 안내, 연결 성공 뒤 진행 중인 목록 조회 취소, 연결 요청 중 '그대로 두기' 끔. 리뷰 반영분 spec-reviewer가 짚은 같은 결함(초대 화면 4·홈)도 고침(사람이 정함 2026-12-06 "PR #65에서 함께 고치기", PR 지켜보기는 "지켜보기"). 다시 시도는 한 번도 답을 받지 못했을 때만 보이고, 받아 둔 답(로그인함·안 함)이 있으면 다시 조회가 실패해도 화면을 그대로 둠(spec-reviewer 고려 지적, 에이전트 판단). CodeRabbit 스레드 4개에 답하고 해결함
- 막힌 것: 없음. 실제 App 설치·웹훅 흐름 확인은 H-02(GitHub App 등록)
- PR: #65

## 2026-12-06 S16 묶음 2: 스터디 만들기·초대 수락 (세션 2)
- 한 일: 화면 3(`/studies/new`, 이름·모드·시작일 + '규칙 바꾸기' 펼침, R1 기본값, 만든 뒤 그룹이면 초대 링크 만들기·복사), 화면 4(`/invite#토큰`, 규칙 요약·예정된 변경·기수·만료, 가입, 404·410·409 안내, 가입 완료 → `/github`), 로그인 전 초대 토큰을 탭 sessionStorage에 두고 홈이 돌려보냄, `/github` 자리 화면, 만들 것 9 Dependabot npm, `deploy/README.md` 11번 '공개인지 확인'
- 상태: 빌드 통과(백엔드 1018개, 백엔드 코드는 그대로). 프론트 테스트 68개(새 37개)·lint·typecheck·build 통과, 구현 전 새 테스트 모두 실패(기수 중간 가입 1개는 고치기 전에도 참). Playwright로 만들기·초대 링크 복사·로그인 전 초대 → 로그인 뒤 돌아옴 → 가입·정원·만료 흐름(가짜 API) 확인. Nginx `/api/invitations/` 접속 기록 끔(`nginx -t`, 실제 요청으로 접속 기록에 토큰 없음 확인)
- 사람이 정한 것 (2026-12-06, 지시 "S17을 마무리했어. 이제 남은 일을 수행해. 추측하지말고 질문해" 뒤 세션 선택지, 모두 Recommended): 초대 주소 "/invite#토큰", 초대 만들기 "만든 직후 화면 + 설정(묶음 5)", 로그인 뒤 "브라우저에 잠깐 저장", 만들기 폼 "기본 + '규칙 바꾸기' 펼치기", 가입 뒤 "가입 완료 화면 → /github", 브랜치 "feat/S16-study-create-invite, 둘 다 포함". spec-reviewer 뒤: 토큰 기록 "Nginx에서 그 경로 기록 끄기", 판정 시작일 "judgedFrom과 기수 시작일 중 늦은 날". PR 열린 질문(지시 "열린 질문에 문구는 네가 추천해봐. 내가 보고 정할게. 선택하면 적용해서 pr을 닫자"): 이미 멤버 재수락 "내 목록으로 확인해 나눠 보여 주기"('이미 가입한 스터디예요'), 마무리 "CI 통과하면 squash 병합". CodeRabbit 2차 지적(다른 기기에서 나간 뒤 재가입) 뒤 "누를 때마다 새로 받기"
- 다음: CI 통과 뒤 squash 병합(사람 지시) → docs PR(PR #58 스펙 변경 제안: 2.6 화면 주소) → 묶음 3 GitHub 연결(화면 5, `/github`. 서버 `/github/setup`이 설치 뒤 돌아오는 곳) → 묶음 4·5, PWA·알림 권한, 카카오 공유(H-06)
- 막힌 것: 없음. 실제 GitHub 로그인 확인은 H-02, 카카오 공유는 H-06
- PR: #58

## 2026-12-05 S17 PR #48 스펙 변경 제안 반영 (docs PR, 단계 진행 아님)
- 한 일: PR #48 제안 1·2·3·5·6·7과 제안 4 결정을 반영. infra.md 9.6(서버 비밀 파일 셋, 비밀 표 위치·운영 웹훅 행, R2 키와 버킷 잠금, 백업 그림, 컨테이너 '프록시 헤더'), architecture 4.1 프록시 헤더, security 9.7 Dependabot npm, 5.3 웹훅 한도(앱 5MB, Nginx 6MB), 단계 목록 H-00 `image`·H-07 메모·새 H-11(배포 전 사람 보안 점검), 9.10 첫 줄, S17 만들 것 2, S16 만들 것 9(Dependabot npm)
- 상태: 빌드 확인 안 함 (문서만 바꿈, CI가 돎). PR #48 병합 뒤 master CI는 Maven Central 429로 두 번 실패, 세 번째 재실행에서 통과(Gradle 캐시 첫 저장, GHCR 두 패키지 생성, 이미 공개)
- 사람이 정한 것 (2026-12-05): 지시 "docs PR부터 진행해 그리고 배포는 좀 나중에 진행하자. 배포 전에 마지막에 내가 보안 이슈가 터지는 걸 막기 위해 점검할 거야" 뒤 세션 선택지(모두 Recommended): 반영 범위 "1·2·3·5·6·7 모두", 제안 4 "npm 더하기", 보안 점검 "새 사람 할 일 H-11"
- 다음: 이 PR 병합 → S16 남은 묶음(`dependabot.yml` npm 포함). `deploy/README.md` 11번 'GHCR 공개로 바꾸기'를 '공개인지 확인'으로 고치는 건 docs PR 범위 밖이라 다음 구현 PR에서. 배포(H-07)는 H-11 뒤
- 막힌 것: 없음. 열린 Dependabot PR 중 #50(Temurin 25→26), #56(Spring Boot 4.1→4.2), #51(nginx 1.30→1.31 mainline)은 기술 기준(Java 25, Boot 4.1)과 부딪혀요. 병합 전에 사람이 정해야 해요
- PR: #57

## 2026-12-05 S17 배포 산출물 (세션 1/1)
- 한 일: 앱·web 이미지(비root, 베이스 다이제스트 고정, web은 빌드 때 `apk upgrade`), Nginx 설정, `deploy/compose.yaml`(cloudflared·web·app, 호스트 포트·docker.sock 없음), env 예시 셋, 배포·백업·알림·Compose 검사 스크립트와 systemd 유닛, `deploy/db/roles.sql`·`schema.sql`과 `DeployDbRolesIntegrationTest`, CI `image`·`publish` 잡과 Gradle 캐시(actions/cache 대체 키), Dependabot, 결정 제안서 013(기록용), 런북 4개, `deploy/README.md`
- 상태: 빌드 통과(1018개, 새 6개). shellcheck·Compose 검사 통과, Trivy 두 이미지 0건, gitleaks 1건(S07 `PemPrivateKeysTest` 오탐). 배포 8가지 경우·백업 올리기·복구 런북을 샌드박스에서 돌림. systemd 실제 실행, GHCR·Tunnel·R2·Supabase, CI 캐시 저장·복원은 확인 못 함
- 사람이 정한 것: 2026-12-04 지시 "S17 시작해. 추측하지말고 질문해" 뒤 세션 선택지(모두 Recommended): web 이미지 따로, 서버 파일 수동 반영, 프록시 헤더는 Compose 환경 변수, Trivy는 고친 버전 있는 CRITICAL·HIGH, Dependabot 셋(npm은 제안), DB 계정 분리, GHCR 공개, Temurin 25 JRE, pg_dump 컨테이너·age·curl 호스트, PR에서도 이미지 검사, 운영 env 따로, "빌드 때 apk upgrade". 2026-12-05 CI 캐시 "actions/cache로 대체 키"(2026-11-27 'S17에서 다룸'을 이어서), spec-reviewer 지적에 웹훅 한도 "Nginx 6m + 스펙 변경 제안", DB 비밀번호 "만든 뒤 \password로". PR 열린 질문(지시 "내가 정해야할 것의 선택지와 장단점을 가져오면 선택할게"): R2 "잠금 29일 + 수명 주기 30일", `image` "필수로 넣기"
- 다음: PR 검토·병합 → 사람이 master 보호 필수 검사에 `image` 추가(H-00) → 첫 master 실행에서 GHCR 패키지 두 개가 생기면 사람이 공개로 바꿈 → H-07 서버 적용(`deploy/README.md` 처음 적용, R2 잠금 시험 포함) → docs PR(스펙 변경 제안)
- 막힌 것: 사람 할 일 H-07(서버·계정·비밀값), H-08(처리방침, 운영 시작 전)
- 참고: 샌드박스의 Docker Hub 429는 `mirror.gcr.io`에서 같은 다이제스트를 받아 태그만 붙였다. 이미지 빌드에 프록시 CA가 필요하면 Dockerfile 복사본에서만 넣는다(커밋하는 파일은 그대로)
- PR: #48

## 2026-12-01 S16 후속 PR #46 스펙 변경 제안 반영 (docs PR, 단계 진행 아님)
- 한 일: api.md 4.4 '내 스터디 목록'의 `today`에 `exemptReason`(면제 까닭, 아니면 null). PR #46 제안 2(목록 API 소속)는 스펙에 모듈별 API 표가 없어 바꿀 곳 없음
- 상태: 빌드 확인 안 함 (문서만 바꿈, CI가 돎)
- 사람이 정한 것 (2026-12-01, 지시 "이어서해" 뒤 세션 선택지, 모두 Recommended): 제안 1 "받아들여 docs PR로 반영", 묶음 2는 "새 세션에서"
- 다음: 이 PR 병합 → 새 세션 S16 묶음 2 `feat/S16-…`(스터디 만들기(3)·초대 수락(4). 초대 링크 화면 경로는 스펙에 없음(응답엔 토큰만), 묶음 2 PR의 판단 기록이나 열린 질문으로. 서버가 로그인 뒤 늘 `/`로 보내니 초대 토큰을 로그인 전에 저장했다가 돌아감. 초대 수락 화면은 규칙 요약과 `upcomingRules`)
- 막힌 것: 없음
- PR: #47

## 2026-12-01 S16 후속: 목록의 오늘 내 상태와 수동 인증 링크 정규식 (fix PR, 단계 진행 아님)
- 한 일: api.md 4.4 목록 `today` 구현. 목록 API를 progress 웹(`MyStudyController`)으로 옮김, study `MyStudyDays`(목록+그날 맥락 한 번에, 판정 여부는 `rosterOf`), progress `MyStudyTodayService`(내 멤버 일 한 번, `MemberDayProgress.evaluate`), `today.exemptReason` 더함. `SelfReportRequest` 정규식 `[Hh][Tt][Tt][Pp][Ss]?://\S+`. 화면 2는 카드별 `/today`를 지우고 목록 `today`로 그림. 명세 `pattern` JS 컴파일 테스트
- 상태: 빌드 통과(백엔드 1012개, 새 9개. 프론트 31개·lint·typecheck·build). 구현 전 새 백엔드 8개 중 7개 실패(쿼리 수 테스트는 옛 목록도 참), 프론트 새·바뀐 테스트 5개 실패. 재가입 처리를 빼면 R14 테스트가 실패하는 것 확인
- 사람이 정한 것 (2026-12-01, 지시 "이어서 해" 뒤 세션 선택지, 모두 Recommended): "목록 API를 progress 웹으로 옮김", "exemptReason을 더하고 제안", 기존 프론트 테스트 '오늘 현황을 불러오지 못한 카드는…' "그 테스트를 지움"
- 다음: PR 검토·병합 → docs PR(api.md 4.4 `today.exemptReason`, 목록 API가 progress 소속) → 새 세션 S16 묶음 2(스터디 만들기·초대 수락. 초대 토큰을 로그인 전에 저장)
- 막힌 것: 없음
- PR: #46

## 2026-12-01 S16 PR #44 스펙 변경 제안 반영 (docs PR, 단계 진행 아님)
- 한 일: PR #44(병합) 제안 1~5 반영. S17 만들 것 3도 같은 결정(9.7·4.1)에 맞춤. api.md 4.4 목록 `today`·명세 파일과 null 규칙, security 9.7 CSP `img-src` GitHub 사진·9.8 처리방침 `/privacy`, architecture 4.1 화면 경로 `index.html`, 단계 목록 H-00 필수 검사(`build`·`changes`·`frontend`)·H-08 메모
- 상태: 빌드 확인 안 함 (문서만 바꿈, CI가 돎)
- 사람이 정한 것: 2026-11-30 지시 "열린 질문 두 개를 결정하자. 선택지와 장단점을 가져와" 뒤 "프론트 /privacy 화면", "changes·frontend 둘 다 필수", "#44에 기록, 병합 뒤 docs PR". 2026-12-01 지시 "이어서 해" 뒤 제안 1~4 모두 반영, 다음 순서 "작은 백엔드 fix PR → 묶음 2"
- 다음: 이 PR 병합 → `fix/S16-studies-today-and-regex`(목록 `today` 구현 + T19, `SelfReportRequest` 정규식 `(?i)` 바꾸기, 명세 갱신, `StudyCard`의 카드별 `/today` 지우기. `today`는 progress의 멤버 일이라 study에 포트를 두고 progress가 구현, 4.2 방향 지킴) → 새 세션 S16 묶음 2
- 막힌 것: 없음
- PR: #45

## 2026-11-30 S16 프론트엔드 묶음 1: 골격·랜딩·내 스터디 (세션 1)
- 한 일: 만들 것 1·7·8, 화면 1·2, 만들 것 6은 경로만('준비 중'). `frontend/`(React·Vite·openapi-fetch·react-router·TanStack Query), `frontend/openapi.json`을 `OpenApiIntegrationTest`가 비교(갱신 `-PupdateOpenApi=true`), `common.openapi` 명세 null 변환기, 테스트 지원 엔드포인트 `@TestComponent`, CI `changes`→`frontend` 잡
- 상태: 빌드 통과(백엔드 새 테스트 3개, 프론트 테스트 27개·lint·typecheck·build). 구현 전 프론트 27개 중 25개 실패. Playwright 흐름(가짜 API)과 실제 백엔드 로그인 전 흐름 확인. spec-reviewer '수정 필요' 필수 2(명세에 섞인 테스트 엔드포인트, 인계 기록 길이) 반영. CodeRabbit 6건 중 5건 반영(프론트 테스트 30개), ①(`SelfReportRequest` 정규식 `(?i)`)은 백엔드라 PR '그 밖에 발견한 것'
- 사람이 정한 것 (2026-11-30, 지시 "S16 시작해" 뒤 계획 단계 세션 선택지, 모두 Recommended): 브랜치 `feat/S16-frontend-skeleton`, "스터디마다 /today 호출 + 제안", "백엔드 테스트가 비교", "/privacy 자리 화면". PR 열린 질문(같은 날, 지시 "열린 질문 두 개를 결정하자. 선택지와 장단점을 가져와", 모두 Recommended): 처리방침 "프론트 /privacy 화면", 필수 검사 "changes·frontend 둘 다 필수", 반영 "#44에 기록, 병합 뒤 docs PR", CodeRabbit "②~⑥ 이 PR에서 고침, ①은 제안만"
- 다음: PR 검토·병합 → 사람이 master 보호 규칙 필수 검사에 `changes`·`frontend` 추가(H-00) → docs PR(스펙 변경 제안 1~5: 9.8 처리방침 위치, H-00·H-08 메모 포함) → 묶음 2(스터디 만들기·초대 수락. 로그인 뒤 서버가 늘 `/`로 보내니 초대 토큰을 로그인 전에 저장)
- 막힌 것: 없음. 실제 GitHub 로그인 확인은 H-02, 처리방침 본문은 H-08. 세션 재개 뒤 dockerd가 옛 pid로 안 뜨면 그 PID가 없는지 보고 `/var/run/docker.pid`를 지운 뒤 설정 스크립트
- 참고: npm 10.9 `npm install`은 arborist 오류라 lockfile은 `npx npm@11 install`(`npm ci`는 npm 10도 됨). 백엔드 API를 바꾸면 명세 갱신 명령을 돌려야 build 통과. 프론트 테스트는 `src/test/fakeApi.ts`·`renderRoute`
- PR: #44

## 2026-11-30 OD-10 프론트 코드 위치 결정 반영 (docs PR, 단계 진행 아님)
- 한 일: 결정 대장 OD-10 확정(같은 레포의 `frontend/`), frontend.md 머리말, S16 결정 게이트·만들 것 1(위치)·새 만들 것 8(CI 프론트 잡: `frontend/`가 바뀔 때 설치·타입 검사·빌드, 첫 PR에서)
- 상태: 빌드 확인 안 함 (문서만 바꿈, CI가 돎)
- 사람이 정한 것 (2026-11-30, 질문 "S16이 아니라 17이야?" 뒤 세션 선택지, 모두 Recommended): "OD-10 정하고 S16", OD-10 "같은 레포 frontend/", 프론트 CI "S16에서 CI에 추가"
- 다음: 이 PR 병합(PR #42는 병합됨, S15 완료) → 새 세션 S16 첫 PR `feat/S16-frontend-skeleton`(골격, openapi 타입, 랜딩·내 스터디, CI 프론트 잡). 공유 화면 PR 전에 H-06(카카오 키) 필요. 그다음 S17
- 막힌 것: 없음
- PR: #43

## 2026-11-29 S15 후속: 혼자 남은 방장 탈퇴, 닫힌 스터디, 알림 90일 정리 (같은 세션, S15 마무리)
- 한 일: S15 미체크 수용 기준 셋. 계정 삭제의 study 단계가 다른 활성 멤버가 없는 스터디의 방장도 탈퇴시키고 그 스터디를 `CLOSED`로(V13: `studies_status_ck`에 CLOSED), 닫힌 스터디의 초대 수락은 410(미리보기는 그대로), 알림 90일 정리 작업(`notification.retention`, ShedLock `notification-retention`, 매시 47분, 500행씩, 상태 무관). 배치·생성기가 목록을 읽은 뒤 닫혀도 건너뛰게 `StudySeasons#prepare`(스터디 행 잠금 뒤)·`JudgingDays#nextDue`·`ReminderDays#due`에서 상태 확인. `StudyStatus` 주석, 결정 011 '잠금'·검증 방법, S15 체크·'완료'
- 상태: 빌드 통과 (1000개, 새 10개). 구현 전 새 테스트 10개 중 8개 실패(남은 둘은 수락이 먼저면 409·섞인 409에 닫지 않음, 지금 동작 고정). 조건 빼 보기 10개 모두 걸림. spec-reviewer '수정 필요'(필수 1: GROUP 테스트 준비 데이터) 반영
- 사람이 정한 것 (2026-11-29, 모두 Recommended): docs PR #41의 결정(혼자 남은 방장 탈퇴, CLOSED, 남은 날 미판정, 알림 90일, '위임 먼저'), 기존 테스트 "멤버를 더해 409 유지"(`ownerCannotDeleteAccount` 준비 데이터에 활성 멤버 하나. 기대값은 그대로, PR에서 요청)
- 다음: PR 검토 → 병합 → 새 세션 S17 배포 산출물 (architecture 4.1 Nginx `/admin/*`, 런북 rejudge·webhook-replay는 api.md '관리자 도구')
- 막힌 것: 없음. 알려진 한계: 면제권 사용과 자기 계정 삭제의 교착(결정 011 '잠금' 알려진 예외)은 그대로
- PR: #42

## 2026-11-29 S15 스펙 변경 제안과 열린 질문 결정 반영 (docs PR, 단계 진행 아님)
- 한 일: PR #39 제안 1~10, PR #40 제안 1~3 반영(범위는 승인된 계획). 결정 011·012 받아 적어 확정(011 '결정'에 혼자 남은 방장 예외), '잠금'에 CodeRabbit PR #40 지적(위임이 먼저면 409). 이 PR 열린 질문 넷의 결정: 알림 90일 정리, 빈 스터디 `CLOSED`(glossary·data-model·R14·5.16), 관리자·재분석 세부를 api.md·5.17·5.4에, S15 만들 것 7·8과 새 수용 기준 둘(미체크). 3차 검토 뒤 남은 날 미판정(R14 예외), 흐름도 '위임 먼저'·스터디 닫기 백로그
- 상태: 빌드 확인 안 함 (문서만 바꿈, CI가 돎). spec-reviewer 1·2차 '수정 필요' 모두 반영, 3차 '수정 필요' 반영, 4차 검토
- 사람이 정한 것 (2026-11-29, 모두 Recommended): "병합했어 다음 진행해" 뒤 결정 011·012 "받아 적고 확정", 혼자 남은 방장 "다른 멤버 없으면 탈퇴 허용", "H-07에 더함", "14일 그대로", "BATCH 그대로", 알림 기록 "남김", "docs PR → 코드 PR". "열린 질문 선택지와 장단점 가져와봐 선택할게" 뒤 "90일 뒤 삭제", "닫는 상태 CLOSED 추가", "이 docs PR에 옮김", "멤버를 더해 409 유지". 3차 충돌에 "바로 닫고 남은 날은 판정 안 함", "'위임 먼저'로 바꾸고 종료는 백로그"
- 다음: 이 PR 병합 → 코드 PR `fix/S15-sole-owner-deletion`(혼자 남은 방장 탈퇴와 CLOSED, 새 마이그레이션, 초대 거절, 알림 90일 정리. `ownerCannotDeleteAccount`는 준비 데이터에 멤버를 더해 409 유지하고 PR에서 밝힘. `StudyStatus` 주석의 옛 흐름도 문구도 고침. S15 체크·'완료') → 새 세션 S17
- 막힌 것: 없음. S15 상태는 '진행 중'(미체크 수용 기준 셋이 코드 PR 전까지 미구현)
- PR: #41

## 2026-11-29 S15 후속: 계정 삭제 경합과 CodeRabbit 리뷰 반영 (같은 세션, 단계 진행 아님)
- 한 일: PR #39 CodeRabbit 지적 5건 + 열린 질문 6. 요청마다 탈퇴 확인 필터, `UserDirectory#requireActive`(사용자 행 `FOR KEY SHARE`, 탈퇴면 401)를 초대 수락·수동 인증·푸시 구독·스터디 만들기·레포 연결에, 설치 연결·위임은 사용자 행을 먼저 잡음, 삭제된 가입 전 설치 계정 값 비움, 관리자 조회 `REPEATABLE_READ`, 결정 제안서 011 본문 갱신
- 상태: 빌드 통과 (990개, 새 14개). 구현 전 14개 중 12개 실패(위임 교착 500 재현). 조건 빼 보기 10개 모두 걸림. spec-reviewer 1·2차 '수정 필요' 모두 반영
- 사람이 정한 것 (2026-11-29, 지시 "병합했어. 다음엔 뭘 해야할까" 뒤 세션 선택지, 모두 Recommended): "후속 PR → docs PR", "요청마다 탈퇴 확인", "다섯 경로 모두"(계획 승인으로 레포 연결·스터디 만들기 더함), 다음 단계 "S17 배포 산출물"
- 다음: PR #40 검토·병합 → docs PR `docs/s15-spec-changes`(PR #39 열린 질문 1~5·7을 선택지로, PR #39 제안 1~10 + PR #40 제안 1~3) → 새 세션 S17(4.1 Nginx `/admin/*`가 입력)
- 막힌 것: 없음. 참고: 워커가 재시작되면 옛 `/var/run/docker.pid` 때문에 dockerd가 안 뜬다. 그 PID가 없는지 보고 파일을 지운 뒤 `CLAUDE_CODE_REMOTE=true bash scripts/cloud-session-setup.sh`. 빌드 전 `docker info` 확인
- PR: #40

## 2026-11-29 S15 계정 삭제와 운영 도구 (세션 1/1)
- 한 일: 만들 것 1~6.
    - 결정 제안서 011(auth `AccountDeletionParticipant`, 단계 enum `MEMBERSHIPS → STUDY_DAYS → SOLVES → NOTIFICATIONS → GITHUB`)과 012(GitHub ID 허용 목록)
    - `DELETE /api/me`: 사용자 행 `FOR UPDATE` → 모듈 참여자 → 세션 행 삭제 → 익명화(한 트랜잭션) → 커밋 뒤 `DELETE /app/installations/{id}`. 실패하면 설정 화면 안내, 다시 시도 안 함
    - push 처리는 사용자 행 `FOR KEY SHARE` 확인
    - `github.retention`(payload 14일, 삭제된 설치 30일, ShedLock `github-retention`)
    - 관리자 `/admin/**` 네 개: 수신함 다시 처리, 다시 판정(`JudgingDays#judgedDay`), 확인 대기 다시 분석(`verification.CommitContents` ← github), 알림 조회
    - 마이그레이션 없음
- 상태: 빌드 통과 (테스트 976개, 새 테스트 46개). 구현 전 새 테스트 43개 중 40개 실패(통과 3개는 아무것도 안 해도 참). 조건 빼 보기 21개 중 20개 걸림(17번 대상 쿼리의 버전 조건은 잠그는 쿼리가 다시 봐서 혼자는 안 걸리고, 둘 다 바꾸면 걸림). spec-reviewer '수정 필요' → 필수 1(알림 행은 남기고 지우는 건 스펙 변경 제안으로)·고려 8 반영(가입 전 설치를 이어서 지움, 관리자 조회 INFO 로그, 경합·재분석 한계는 판단 기록)
- 사람이 정한 것 (2026-11-29, 지시 "S15 시작해" 뒤 계획 단계 세션 선택지, 모두 Recommended): 삭제 방식 "auth 참여자 인터페이스", 관리자 판별 "GitHub ID 허용 목록", 혼자 남은 방장 "스펙대로 거절 + 제안", 브랜치 "feat/S15-account-deletion-admin". 결정 제안서의 '결정' 칸은 받아 적기 요청이 없어 비움(PR 열린 질문 1)
- 다음: 사람이 PR 검토(판단 기록 '꼭 봐 주세요': 응답 모양, GitHub 실패 정책, 잠금, 지우는 범위, 막지 않은 경합, 관리자 API, 다시 분석)와 열린 질문 7개 → 병합 → docs PR(9.8 표, 4.1 Nginx `/admin/*`, 알려진 충돌 3·7번, api.md, 5.16, 9.6 환경 변수, 5.4, data-model, 5.17) → S16(OD-10) 또는 S17
- 막힌 것: 없음. 혼자 남은 방장은 계정을 지울 수 없음(열린 질문 2). 운영 관리자 ID는 배포 때 넣어야 함(열린 질문 3)
- 참고:
    - GitHub 설치 삭제의 성공 응답은 문서상 202라 2xx를 모두 성공으로 본다
    - 관리자 테스트는 `AdminUsers`(가짜 GitHub ID 4900001, 테스트 공용 설정)를 쓴다
    - 경합 테스트는 설치 행을 먼저 잠가 실제 삭제를 멈춘다
    - 새 모듈 참여자를 더하려면 단계 enum에 단계를 더해야 앱이 뜬다
    - 첫 빌드는 Maven Central 429로 두 번 실패해 백오프로 다시 돌림
- PR: #39

## 2026-11-28 S14 스펙 변경 제안 반영 (docs PR, 단계 진행 아님)
- 한 일: PR #37(병합)의 스펙 변경 제안 1~14와 결정 제안서 010을 문서에 반영
    - 결과 알림: architecture 4.2·알려진 충돌 2번 다룸, pseudocode '판정 배치'·'발송', 5.10
    - 알림·디스코드: 5.8 표(`DISCORD_DISABLED`, `DAILY_RESULT` 채널·만료·대신 보내기 키)와 '디스코드'·'탈퇴한 멤버' 줄, 5.9 카드·주의할 것, R15
    - 계약: data-model '디스코드 채널 테이블'·알림 CHECK, api.md 4.4(채널 GET·PUT·테스트, 공유 카드, `code` 다섯), 9.7 디스코드 주소, 9.6 키·공개 주소, glossary, testing T18, product 2.6 화면 경로
    - 대장·단계: 결정 대장 010, 단계 목록 H-10, S14 만들 것 4·T18, S16 만들 것(GET·화면 경로), backlog 금액 켜기
- 상태: 빌드 확인 안 함 (문서만 바꿈, CI가 돎)
- 사람이 정한 것 (2026-11-28, 지시 "병합했어 docs PR 시작해" 뒤 세션 선택지): 반영 범위 네 묶음 모두(여러 개 고르는 질문, 추천 표시 없음), 설정 조회 "표에 P1으로, S16에서 만듦"(Recommended). 근거는 S14 세션과 PR #37 열린 질문 결정(같은 날). PR 열린 질문 4 (2026-11-28, 지시 "각각의 열린 질문의 선택지를 가져와 장단점을 비교해서 선택할게. 선택하고 문서에 반영하고 merge하자" 뒤 세션 선택지, 모두 Recommended): 만료 "둘 다 24시간"(5.8 표, PR #36 열린 질문 3도 닫힘), 마감 "24시간+ 표기 유지"(5.9), 이스케이프 "스펙에 적음"(5.8·5.9·9.7), 조회 GET "빈 상태, 혼자 쓰기도 200"(api.md·S16). 모두 지금 코드 그대로라 코드 PR 없음. 병합은 지시에 따라 에이전트가 함
- 다음: 이 PR 병합 → 새 세션에서 S15(계정 삭제와 운영 도구, 선행 S07·S12·S13 완료, 알려진 충돌 3·7번 결정 제안서) 또는 S16(결정 게이트 OD-10 열림). '한 세션에 단계 하나'라 이 세션에서는 하지 않음
- 막힌 것: 없음. 운영 배포 전 H-04·H-10. spec-reviewer '수정 필요' → 필수 3(제안에 없는 에이전트 값 셋을 빼고 PR 열린 질문으로, 결정 008 대신 5.10을 근거로)과 고려 반영. 그 열린 질문은 사람이 정해 다시 넣음
- PR: #38 (열린 질문 없음, 2026-11-28 모두 정함)

## 2026-11-28 S14 디스코드·결과 알림·공유 카드 (세션 1/1)
- 한 일: 만들 것 1~6. 결정 제안서 010(DAILY_RESULT = 같은 트랜잭션 리스너). V12(`study_channels`, notifications 종류·채널 CHECK). study `StudyDayJudged`(`markJudged`가 진행 지점을 올린 트랜잭션에서 발행)·`StudyProfiles`, progress `StudyDayBoards`, judgment는 `markJudged` 예외를 오류로 세고 그 스터디만 멈춤. notification `discord`(공식 주소만 T27, AES-256-GCM·기동 때 재암호화, JDK HttpClient, 429 Retry-After→본문 retry_after, 404·401·403은 리비전이 같을 때 끄고 방장 `DISCORD_DISABLED`, 임베드는 발송 때 DB에서), 채널 `PUT`·테스트 게시, `DISCORD_STATUS`, `result.DailyResultNotifier`·`DailyResultFallback`(꺼진 채널의 결과는 방장 웹 푸시로), 공유 카드(지금 탈퇴한 멤버 뺌), `link.PublicLinks`, `card.Cards`
- 상태: 빌드 통과 (테스트 930개, 이 PR의 새 테스트 98개). 처음 구현 전 새 테스트 82개 중 79개 실패(통과 3개는 아무것도 안 해도 참: 쉬는 날 알림 없음, toString, 엔드포인트가 없어도 404인 T19). 조건 빼 보기 30개 모두 걸림. 처음 구현에서 기존 판정 테스트 2개가 실패해(리스너가 날짜 검사로 판정을 막음) 결과 수를 멤버 일만 읽게 고침. spec-reviewer '수정 필요' → 필수 2(010 'A의 세부'의 judgment 변경, 인계 기록)와 고려(`run()` 테스트) 반영. 열린 질문 결정 반영은 테스트 16개 중 10개 구현 전 실패, 조건 빼 보기 7개 모두 걸림, spec-reviewer 2차 '통과'(고려 중 테스트·주석 반영)
- 사람이 정한 것 (2026-11-28, 지시 "S14를 시작해. 브랜치명은 CLAUDE.md에 명시된 규칙처럼 해" 뒤 계획 단계 세션 선택지, 모두 Recommended): 브랜치 `feat/S14-discord-share`, DAILY_RESULT "같은 트랜잭션 리스너", 혼자 쓰기 "둘 다 거절"(디스코드·공유 카드 409), 벌금 금액 "S14는 늘 뺌", 디스코드 설정 조회 "PUT 응답에만 담고 제안"
- PR 열린 질문 결정 (2026-11-28, 지시 "이 열린질문의 선택지와 선택지의 장단점을 가져오면 내가 선택할게. 선택 후 결정해서 PR에 기록한 후 MERGE할까?" 뒤 세션 선택지, 모두 Recommended): 1 금액 켜기 "P2로 미룸", 2 테스트 게시 제한 "P2 백로그 그대로", 3 "401·403도 404처럼 끄고 방장 알림"(구현), 4 운영 환경 변수 둘 "새 H-10 하나로", 5 그날 탈퇴한 멤버 "카드·현황 게시에서 뺌"(구현, 결과는 그대로), 6 화면 경로 "지금 경로를 규칙으로 확정", 7 꺼진 채널의 결과 알림 "방장 웹 푸시로 대신 보냄"(구현, 키 `DAILY_RESULT:{study}:{day}:owner`), 병합 "반영·기록까지, 병합은 사람"
- 다음: 사람이 PR #37 검토·병합(판단 기록 '꼭 봐 주세요') → docs PR(결정 대장 010, PR 스펙 변경 제안 1~14: 4.2·알려진 충돌 2번, 5.8·5.9·5.10, data-model, api.md, R15, 9.7, 9.6, glossary, backlog 금액 켜기, 화면 경로 규칙, 단계 목록 H-10, testing T18·S14 401·403) → S15 또는 S16(OD-10)
- 막힌 것: 사람 할 일 H-05(실제 디스코드 게시 확인). H-10(암호화 키·공개 주소)은 docs PR에서 목록에 더함
- 참고: S15는 `study_channels`도 스터디를 지울 때 함께 지워야 함(FK). `@IntegrationTest` 밖에서 앱을 띄우는 테스트는 디스코드 키(`DiscordTestKeys`)도 넣어야 뜸. 디스코드 테스트는 `DiscordStub`(WireMock), 결과 알림 테스트는 `DailyJudgmentBatch#judgeStudy`(`run()`은 2025년 날짜로). 이 컨테이너는 Gradle 캐시가 비어 Maven Central 429로 첫 빌드가 여러 번 실패해 백오프로 다시 돌림
- PR: #37

## 2026-11-28 S13 스펙 변경 제안 반영 (docs PR, 단계 진행 아님)
- 요약: PR #35 스펙 변경 제안 1~11 반영(architecture 4.2 리스너·충돌 5번, data-model 알림 테이블, api.md 구독 API, 9.7·9.6, 5.8·pseudocode 마감 전 알림, R2, glossary). 사람이 정함: 2026-11-28 세션 선택지(순서 "docs PR → S14", 네 묶음 모두). 제안 밖 넷은 PR 열린 질문. PR: #36

## 2026-11-27 S13 알림 기반과 웹 푸시 (세션 1/1)
- 요약: V11(`notifications`, `push_subscriptions`), 마감 전 알림 생성(1분·ShedLock)·발송(5초·SKIP LOCKED, 백오프), RULE_CHANGED(같은 트랜잭션 리스너, 취소 키), 웹 푸시(zerodep, VAPID·aes128gcm, 허용 도메인), 구독 API 4개. 사람이 정함: 2026-11-27·28 세션 선택지(모두 Recommended). 빌드 통과(832개). PR: #35

## 2026-11-27 OD-11 웹 푸시 라이브러리 결정 제안서 009 (docs PR, S13 세션 안)
- 요약: 결정 제안서 009(A zerodep 2.1.5, B Tink, C nl.martijndwars, D JDK 직접), 사람이 A를 골라 결정 대장 OD-11 확정·architecture 기술 스택·5.8·S13 게이트에 반영. 사람이 정함: 2026-11-27 세션 선택지(모두 Recommended). 빌드 확인 안 함(문서만). PR: #34

## 2026-11-27 S12 스펙 변경 제안 반영 (docs PR, 단계 진행 아님)
- 요약: PR #32의 결정과 받아들인 스펙 변경 제안 반영(쿼리 수, 정산 72시간, 5.13 알려진 한계, `result_source` `BATCH`·`season_id`, 현황 정산 필드, 충돌 9·11). 사람이 정함: 2026-11-27 세션 선택지(순서 "docs PR → S13", CI 캐시 "S17에서 다룸"). 빌드 확인 안 함(문서만). PR: #33

## 2026-11-27 S12 판정 배치와 기수 자동 연장 (세션 1/1)
- 요약: V10(`shedlock`, `seasons.settling_started_at`), `DailyJudgmentBatch`(스터디마다 기수 준비 → 판정 시각이 지난 날을 오래된 순서로, 멤버마다 트랜잭션), 다음 기수 행 자동 생성·진행·72시간 뒤 종료, 현황 `penaltyType`·`fineAmount`·`failCount`·`fineTotal`, 결정 제안서 008. 사람이 정함: 2026-11-27 세션 선택지(모두 Recommended). 빌드 통과(761개). PR: #32

## 2026-11-26 S11 스펙 변경 제안 반영 (docs PR, 단계 진행 아님)
- 요약: PR #29(병합)의 결정과 제안을 R7·5.6·api.md 4.4(수동 인증·면제권·승인 API '미정'·`code`)·data-model `self_reports`·S11 문서에 반영. 사람이 정함: 2026-11-26 세션 선택지(모두 Recommended). PR: #30

## 2026-11-26 S11 수동 인증과 면제권 (세션 1/1)
- 요약: V9 `self_reports`, 수동 인증 제출·철회(그 스터디의 고른 날만, 하루 5건에 철회 포함, 철회 때 바꿔 끼움·다음 날 유예 push면 409), 면제권 사용·취소(당일만), 현황 `exemptionsRemaining`·`selfReportRatio`. 사람이 정함: 2026-11-26 세션 선택지(모두 Recommended). 빌드 통과(729개). PR: #29

## 2026-11-26 OD-09 결정 반영 (docs PR, 단계 진행 아님)
- 요약: OD-09(면제권 미리 쓰기 = 당일만)를 결정 대장·R8·pseudocode '면제권 사용'·5.7·S11 단계 문서에 반영. 사람이 정함: 2026-11-26 세션 선택지 "당일만", "docs PR 먼저 + feat/S11"(모두 Recommended). PR: #28

## 2026-11-26 S10 스펙 변경 제안 반영 (docs PR, 단계 진행 아님)
- 요약: PR #26 제안 다섯 개 반영(R6 늦은 지정의 '그날'·'판정됐다' 기준, api.md 내 풀이 `status` 필터와 오류 `code` 규칙, glossary `MemberDayStatus`·`ExemptReason`, S10 만들 것 3·4). 사람이 정함: 2026-11-25·26 세션 선택지(모두 Recommended). PR: #27

## 2026-11-25 S10 오늘 현황·내 풀이·확인 대기 지정 (세션 1/1)
- 요약: `GET /api/studies/{id}/today`·`/days/{date}`, `GET /api/me/solves`(`status` 필터), `PATCH /api/me/solves/{id}`(확인 대기 지정, 풀이 기록 → 멤버 일 순서로 잠금), 409 `code`(`ConflictException(code, detail)`). 사람이 정함: 브랜치, 일부만 판정된 날 "전부 409", "조회 포트", 유예 안 확인 대기의 전날이 FAIL이면 409(R6), 열린 질문 넷. 빌드 통과(654개). PR: #26

## 2026-11-25 S09 스펙 변경 제안 반영 (docs PR, 단계 진행 아님)
- 요약: PR #24 제안 1~3과 결정 반영(5.5 잠금 순서·배정할 때의 멤버십, 부록 D, data-model 멤버 일 메모, R4·R14, Q2, 결정 대장 007·ADR-006, S09·S10·S12 문서). spec-reviewer 1·2차 지적은 사람에게 물어 반영(같은 날 재가입, 탈퇴 기준). PR: #25

## 2026-11-25 S09 스터디 일 배정과 멤버 일 (세션 1/1)
- 요약: V8(`member_days`, `study_day_solves`), `MemberStudies`, `AssignmentPlan`, `StudyDayAssigner`(잠글 행을 (스터디 일, 스터디 ID) 순서로 `INSERT ON CONFLICT` → `FOR UPDATE`), 결정 제안서 007. 사람이 정함: 브랜치 "feat/S09-study-day-assignment", 탈퇴 "활성 멤버십만", 007 "A 행 잠금 + 전역 순서", 스펙 변경 제안 1~3 반영. 빌드 통과(592개). PR: #24

## 2026-11-25 PR #21 스펙 변경 제안 반영 (docs PR, 단계 진행 아님)
- 요약: PR #21 제안 1~6 반영(api.md 4.4 규칙 변경 메모·`basedOnRuleId`, R2 1기 시작 전 변경, R4·R9·5.10·5.5 유예는 D+1 규칙, 5.8 REMINDER 시점, S09·S12·S13·S16, 버전 달력 `RuleVersionCalendar`). 사람이 정함(2026-11-25): "프론트 계약: api.md와 S16", "R2 1기 시작 전 변경", "R9 문구 명확화", "S09·S12 버전 달력", 알림 시각 "그날(D)의 규칙". 남은 열린 질문: PR #21 3·4·5, PR #20 6·7. PR: #23

## 2026-11-24 다음 기수 행을 만드는 시점 반영 (docs PR, 단계 진행 아님)
- 요약: 다음 기수 행은 이번 기수가 시작될 때 S12 판정 배치가 만들고(늘 한 기수 앞섬) 시작일에 ACTIVE로 바꿈. R13·3.4·5.13·5.10·pseudocode `startSeasons`·S12에 반영. PR 열린 질문 결정(2026-11-25): judgment → study 화살표(알려진 충돌 11번), 스터디 행 잠금 + 결정 제안서 006 확정. PR: #22

## 2026-11-24 S05 남은 일: 규칙 변경 API와 T11 (세션 2)
- 요약: `PUT /api/studies/{id}/rules`(`basedOnRuleId` 409), `common.time.RuleVersionCalendar`(버전에 걸친 스터디 일, `isInGrace`·`judgeAt`), 상세 `upcomingRules`. 사람이 정함: "S05에서 스터디 일까지", "모두 1기 시작일부터", "현재 규칙 + 예정된 변경", "규칙 전체를 받음", "예정 변경도 보여 줌", "거절 (409)", "기준 버전 ID를 받음", "바꾼 뒤의 유예". 빌드 통과(553개). PR: #21

## 2026-11-24 OD-07·OD-08 결정 반영 (docs PR, 단계 진행 아님)
- 요약: OD-07·OD-08을 결정 대장(확정), 스펙(R2·R9·R13, glossary `JudgmentResult`, 5.13, api `PUT /rules`, testing T11, product), 단계 문서(S05·S09·S12)에 반영. 사람이 정함: 다음 기수 "마지막 날 다음 날 바로", 기수 밖 날 "판정 대상에서 뺀", 규칙 변경 "일부는 다음 기수부터", 길이가 달라지는 하루 "새 기수 첫날". 세부 질문 8개는 PR 열린 질문. PR: #20

## 2026-11-24 S08 스펙 변경 제안 반영 (docs PR, 단계 진행 아님)
- 요약: PR #18 제안 1~3 반영(data-model `solve_records` `parser_version`·경로 UNIQUE와 부작용·CHECK, 빈 `path_prefix`, 5.4 '확인 대기', pseudocode `processPush`, 5.3 'push 처리 순서'). 사람이 정함: 제안 1~3 모두 반영. 5.3 항목 번호는 코드 주석이 가리켜 밀지 않음. PR: #19

## 2026-11-24 S08 push 처리와 풀이 기록 (세션 1/1)
- 요약: V7 `solve_records`, `PushEventHandler`(삭제·연결 없음·기본 브랜치 아님 → IGNORED), `GithubSolveRecorder`(문제마다 CONFIRMED, 식별 못 한 커밋은 확인 대기 하나, 인정 시각 = 수신함 `received_at`), 배정 연결 지점 `StudyDayAssignment`. 사람이 정함: 빈 `path_prefix` "레포 전체", 확인 대기 "커밋마다 하나", 기본 브랜치 "레포마다", 경로 접두사 설정 "지금은 만들지 않음". 빌드 통과(500개). PR: #18

## 2026-11-24 S07 후속: 설치 삭제 시각 deleted_at (V6, 같은 세션)
- 요약: V6(`github_installations.deleted_at` + V5 시절 DELETED 행 백필 + 상태 CHECK). 사람이 정함: '삭제된 지 30일' 기준 "deleted_at 컬럼", "새 후속 PR로 V6". 교훈: 작업 전·마이그레이션을 고치기 전에 `git fetch origin master`로 병합 여부를 본다(병합된 V5를 고친 커밋을 push했던 일). 빌드 통과(463개). PR: #16, 재발 방지 chore PR #17

## 2026-11-23 S07 GitHub App 연결 (세션 1/1)
- 요약: V5(`github_installations`, `linked_repositories`), 설치 웹훅 처리기, 가입 때 연결(커밋 뒤 `@Async`), App JWT·설치 토큰 캐시, `GET /api/github/install-url`·`GET /github/setup`(302)·레포 목록(1개면 자동 연결)·`PUT /api/me/linked-repository`. 리뷰 반영으로 웹훅 행 잠금, `repositories_revision`, 잠근 뒤 확인은 네이티브 쿼리(open-in-view). 사람이 정함: 키는 파일 경로로만, 계정 값 NULL 허용, 설치 중 + 삭제 뒤 30일. 빌드 통과(460개). PR: #14, docs PR #15

## 2026-11-23 S06 후속 결정 반영 (docs PR, 단계 진행 아님)
- 요약: PR #12에서 사람이 정한 것(네 이벤트 모두 처리기 필수, ping 200, `last_error`는 예외 종류, payload 14일 뒤 비움, 5MB 초과 413 + 경고 로그)을 S08·pseudocode·data-model·5.3에 반영. PR #12 '그 밖에 발견한 것'(OSIV, 수신함 엔티티 위치, 헤더 제어 문자 → 500)은 정하지 않음. PR: #13

## 2026-11-23 S06 웹훅 수신 기반 (세션 1/1)
- 요약: V4 `webhook_inbox`, `POST /webhooks/github`(본문 5MB까지, 서명, 수신함 INSERT ON CONFLICT 별도 트랜잭션 → 새 트랜잭션에서 처리기 + 상태, 실패면 FAILED), 시크릿 교체(현재·옛), 처리기 인터페이스 `github.webhook.GithubEventHandler`, `PingEventHandler`. 사람이 정함: ping "수신함에 넣고 200", 본문 한도 "5MB 유지 + 경고 로그", `last_error` "예외 종류만". `spring.jpa.open-in-view`가 켜져 있음. 빌드 통과(376개). PR: #12

## 2026-11-23 S05 스터디·규칙·기수·초대·멤버십 (세션 1)
- 요약: V3(studies, study_rules, seasons, memberships, invitations), 만들기·목록·상세·이름 변경·위임, 초대 만들기·철회·미리보기·수락, 탈퇴, `StudyAccess`(비멤버 404, 비방장 403). 정원 동시성은 스터디 행 잠금 + 조건부 UPDATE(결정 제안서 006). 사람이 정함: 시작일 "다음 날~30일 뒤", 초대 철회 "DELETE 엔드포인트 추가". 테스트는 `study/StudyTestSupport` 상속. Hibernate 7.4의 PostgreSQL 쓰기 잠금은 `FOR NO KEY UPDATE`. 빌드 통과(322개). PR: #11

## 2026-11-22 S04 스펙 변경 제안 반영 (docs PR, 단계 진행 아님)
- 요약: PR #9 제안 두 건 반영(architecture 4.1 Nginx 경로에 `/logout`·`/github/setup`·`/actuator/health`, data-model `users` github_id CHECK·deleted_at). 훅은 `docs/S[0-9]*` 브랜치를 단계 브랜치로 봐서 스펙 수정을 막으니 문서 전용 PR 브랜치는 `docs/S`로 시작하지 않게 한다. PR: #10

## 2026-11-22 S04 로그인과 세션 구현 (세션 1, 이어서)
- 요약: GitHub App 사용자 인증 로그인, DB 세션(`studybot.SPRING_SESSION`), `__Host-Http-SESSION` 쿠키 빈과 30일 롤링 필터, `csrf.spa()`, `/webhooks/**` 별도 체인, `GET /api/me`, `POST /logout`, 토큰 미저장. 공유 테스트 컨텍스트에서 `csrf()` 후처리기를 쓰지 말고 쿠키로 토큰을 받을 것. dockerd가 죽어 있으면 `CLAUDE_CODE_REMOTE=true bash scripts/cloud-session-setup.sh`. 빌드 통과(238개). PR: #9

## 2026-11-22 S04 로그인과 세션: OD-02 결정 제안서와 결정 반영 (세션 1)
- 요약: 결정 제안서 005(GitHub 로그인 방식), 사람이 B(GitHub App 사용자 인증)를 고름. 결정 대장·스펙·단계 문서에 반영, H-03은 H-02에 합침. 시작할 때 `git fetch origin master`부터 하기. PR: #8

## 2026-11-22 OD-01·OD-05·OD-06 결정 반영 (docs PR, 단계 진행 아님)
- 요약: 결정 대장(OD-05·06 확정, 제안서 003·004, D22)과 스펙(architecture '세션'·'Lombok', infra 9.4 `studybot`, data-model, api 4.5, security)·단계 문서(S04·S06·S17)에 반영. 문서만 바꿈. PR: #7

## 2026-11-22 하네스 변경: 사람이 정한 결정의 문서 반영을 에이전트에게 (단계 진행 아님)
- 요약: 사람 요청으로 결정 반영을 에이전트가 `docs/` 브랜치의 문서 전용 PR로 하게 규칙을 바꿈(workflow 2~5·9장, 문서 머리 안내, 루트 README). 훅·CLAUDE.md 등은 사람이 적용(`d529511`). 단계 브랜치(`feat/…`, `docs/S<번호>-…`)에서는 스펙·결정 대장을 못 고침. PR: #6

## 2026-11-22 OD-05·OD-06 결정 제안서 (S04·S05·S06 게이트 준비, 단계 진행 아님)
- 요약: 결정 제안서 003(Lombok, 사람이 정함: 허용 목록 + `@Builder`)과 004(스키마 `studybot`). Lombok 애너테이션은 SOURCE 보존이라 ArchUnit으로 못 봄. 빌드 통과(189개). PR: #5

## 2026-11-22 OD-01 결정 제안서 (S04 게이트 준비, 단계 진행 아님)
- 요약: 결정 제안서 002(로그인 유지). 사람이 정함: DB 세션, 30일 롤링만(추천과 다름), SameSite=Lax + `__Host-Http-`. 앱(Android·iOS)은 P1 이후 계획, 로그아웃·탈퇴는 즉시 무효화. PR: #4

## 2026-11-22 S03 문제 식별 파서 (세션 1/1)
- 요약: `verification.ProblemParser`(파서 버전 1), `ProblemRef`, `Platform`(BOJ·PROGRAMMERS·LEETCODE), 커밋 샘플 18개(모두 '추측', H-01). 백준허브 일괄 업로드는 결과 없음(사람이 정함). 빌드 통과(189개). PR: #3

## 2026-11-22 S02 시간 계산 (세션 1/1)
- 요약: `common.time`의 `StudyTimeRule`·`StudyCalendar`(`studyDayOf`, `boundaryOf`, `isInGrace`, `reminderAt`, `judgeAt`, `isRestDay`), 서머타임 경계 테스트. 다른 모듈은 그날의 규칙으로 `StudyTimeRule`을 만들어 쓴다. 빌드 통과(113개). PR: #2

## 2026-11-21 S01 공통 기반 리뷰 반영 (세션 2)
- 요약: PR #1 CodeRabbit 4건 반영(반환값 검증 실패 500, 객체 오류 `field` null, 요청 이름 그대로, `docker info` 시간 제한), H-00 완료 확인, 결정 001 확정 기록. 빌드 통과(64개). PR: #1

## 2026-11-21 S01 공통 기반 (세션 1/1)
- 요약: 모듈 패키지·ArchUnit, `Clock` 주입·`now()` 금지, `@IntegrationTest`·`MutableClock`, problem+json, Actuator health만, springdoc 기본 꺼짐, 세션 준비 스크립트, 결정 제안서 001. 빌드 통과(61개). PR: #1

## 2026-11-21 하네스 문서 추가 (사람)
- 요약: CLAUDE.md, docs/(spec, steps, decisions, workflow), .claude/(훅, spec-reviewer), PR 템플릿

## 2026-11-21 S00 첫 커밋 (에이전트, master 직접)
- 요약: Gradle 9.9.2 wrapper, Spring Boot 4.1.3·Java 25, Testcontainers(`postgres:17`) contextLoads, CI(`build` 잡), 최소 README. JDK 25·dockerd 명령은 첫 세션 보고(H-09)
