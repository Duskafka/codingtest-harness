# 진행 기록

세션을 끝낼 때 맨 위에 더해요. 양식은 `docs/workflow.md` 7장에 있어요. 최신 기록이 위에 와요.

## 2026-12-19 S18 inbox 워커와 DEAD (세션 1/1, S18 완료)
- 한 일: 수신은 저장만(202)하고 워커가 1초마다 `FOR NO KEY UPDATE SKIP LOCKED`로 처리, 묶음 10행이 꽉 차는 동안 이어서 처리. 실패는 30초·1분·2분·4분·8분 백오프, 6번째 실패에 DEAD(커밋 뒤 ERROR 로그 1줄·카운터). 관리자 재처리는 FAILED·DEAD를 같은 요청에서. 지표(지연 타이머, 결과·실패·DEAD 카운터, 상태별 게이지). 늦게 처리된 풀이는 받은 시각 멤버십·받은 시각으로 배정하고 그 사이 판정된 날을 다시 판정(`LATE_SOLVE`, judged_at 그대로, version+1, 정산 확정 기수 제외, progress `LateSolveRejudgment`를 judgment가 구현). P1/P2 측정 실험(`./gradlew experiment`), `docs/experiments/S18-inbox-worker.md`, 결정 제안서 014(ADR-005)·015(정정 모듈 경계), webhook-replay 런북 P2. T8 기대값·이름 변경, 계정 삭제 레이스 테스트 2개에 워커 처리 호출
- 상태: 빌드 통과(1069개, master 1030개). 새 테스트는 구현 전 실패 확인. github·progress·T8 테스트 3번 되풀이 통과. 측정(push 500건, 10% 첫 시도 실패): P1 응답 p95 59~69ms·지연 p95 47~52ms·FAILED 50 남음, P2 응답 p95 25~28ms·지연 p95 3.8~4.3초·실패 0(1초 한 묶음일 때는 지연 p95 52초). spec-reviewer '통과', 참고 지적은 고치거나 PR 스펙 변경 제안·판단 기록으로
- 사람이 정한 것 (2026-12-18, 지시 "S18 구현 시작해. 추측하지말고 질문해" 뒤 세션 선택지 10개, 모두 Recommended): 재처리 "같은 요청에서 처리", 자동 정정 "progress 인터페이스를 judgment가 구현", 테스트 워커 "스케줄 끄고 도우미가 처리", DEAD 알림 "오류 로그 + 지표", T8 "지금 승인", 정정 기록 "LATE_SOLVE, judged_at 그대로", 정정 알림 "S18에서는 알리지 않음", 백오프 "30초부터 2배", 측정 "같은 실험을 master와 브랜치에서", 브랜치 "feat/S18-inbox-worker". 2026-12-19: 워커 처리량 "꽉 차면 다음 묶음", 받은 뒤 닫힌 스터디 "지금처럼 빼고 S23에서 다시". 2026-12-20 (PR #101 열린 질문 3, 선택창): 정산 확정 기수의 판정하지 않는 날(가입 당일 등)에 늦게 처리한 풀이 "Keep counting it"(R4대로 그날 셈)
- 리뷰 반영 (CodeRabbit 4개, 사람 지시 "Watch PR 101" 2026-12-19): 코드와 대조해 4개 모두 반영, 테스트 먼저 실패 확인.
  - Major 1개: 배정이 기수 상태를 읽고 멤버 일 잠금을 기다리는 사이 정산이 확정되면 확정 기수의 판정을 고치던 경합 (R4 위반). 고칠 날의 기수 행을 멤버 일 다음에 `FOR SHARE`로 잠그고 다시 봄 (`MemberStudies#lockSettledOn`).
  - 관리자 재처리의 실패를 남기지 못하면 지난 결과로 200을 주던 것 → 500 (S15와 같게).
  - 런북 자동 회수 범위, 실험 문서의 P1 기준 커밋 고정.
  - 2차 리뷰 1개(확정 기수 검사를 판정하지 않는 날에도): R4 '늦게 처리된 풀이' 범위 밖이라 열린 질문 3으로 올리고, 사람이 "지금처럼 셈"으로 정함. 그 동작을 테스트로 고정(`lateSolveOnUnjudgedDayInSettledSeasonIsCounted`).
  - spec-reviewer(리뷰 반영분): 코드는 고칠 것 없음, '수정 필요'는 PR 본문 판단 기록 1·8·10이라 본문을 고침. 참고 지적(교착 근거 문장, 기수 행 순서, 테스트 도우미를 부른 스레드로 좁힘)도 반영.
- 다음: PR 검토·병합(사람, 꼭 봐 주세요: 재처리 계약, T8, 테스트 도우미) → 스펙 변경 제안을 받아들이면 docs PR → S19 누락 복구
- 막힌 것: 없음
- PR: #101

## 2026-12-17 P2 단계 문서 초안 S18~S25 (docs PR, 초안 작업, 단계 진행 아님)
- 한 일: 'P1 다음'대로 backlog P2를 단계 문서 8개로 펼침(S18 inbox 워커·DEAD, S19 누락 복구, S20 원장, S21 정산 스냅샷·주간 카드, S22 이의, S23 멤버 내보내기·스터디 닫기, S24 운영 지표·운영 채널 알림, S25 남용 방지·내 풀이 출처 필터). steps README 로드맵·mermaid·T번호 배치(T22→S22, T23→S20, T9·T30 원장 부분→S20), backlog P2 '단계' 열, docs/README 번호 표. 스펙에 없는 곳(모듈 화살표, 4.4에 없는 API, 정할 동작)은 단계마다 '판단 기록이 필요한 곳'과 PR 열린 질문·스펙 변경 제안으로. 전체 기록이 16개가 되어 가장 오래된 전체 기록(2026-12-12 S16 묶음 4, #80)을 한 줄로 줄임
- 상태: 문서만 바꿈(빌드 확인 안 함, CI가 돎). spec-reviewer 1차 '수정 필요' 19개 → 18개는 문서에서 고침(R14·5.8대로 내보낸 뒤 그날 배정·알림 빼기, 정해지지 않은 동작을 수용 기준에서 '판단 기록'으로: 판정 전 이의, OD-12 게이트 범위, 재처리 계약 변경, 워커가 늦어 전날 판정 뒤 처리한 풀이, 웹훅 없을 때 기동, NONE일 때 정정, 금액 0 이하, 스냅샷 모양, 수동 인증 제한. 단계 문서의 '초안' 머리말은 병합 뒤에도 맞는 문장으로). 남은 1개(T9·T30 나눔과 testing.md 8.2 '단계' 열)와 processes/README '작업 단계' 열은 PR 스펙 변경 제안. 2차 '수정 필요' 5개(S23 닫은 스터디의 남은 날·재가입 조건, S22 REVERSAL 조건과 R10 둘째 줄, S20 혼자 쓰기 CHARGE는 R10대로, S18 P1 재처리와 R6 선례) → 고침. 3차 '수정 필요' 1개(S23 닫은 뒤 마감 전 알림이 판단 기록에 없음) → 고침
- 사람이 정한 것 (2026-12-17, 지시 "P2 로 기능을 더 만들어" 뒤 세션 선택지, 모두 Recommended): 순서 "신뢰성 먼저", 화면 "단계마다 화면까지", 브랜치 "docs/p2-step-drafts". 질문 "그런데 내가 s17을 안 했는데 해야하나?"에는 S17은 완료(#48)이고 남은 H-11→H-07, H-04·H-10, H-08은 운영 전 사람 할 일이라 P2 개발을 막지 않는다고 답함
- 리뷰 반영 (CodeRabbit 13개, 사람 지시 "리뷰가 도착했어. 읽어보고 수정할 부분을 수정해봐" 2026-12-17): 스펙·코드와 대조해 12개 반영. S18 `DEAD` 알림을 수용 기준에(5.3), S19 재전송 풀이의 인정 시각(R3 예외를 적용하면 push 시각)은 수용 기준을 조건부로 두고 PR 열린 질문으로, S20 원장 권한 회수와 복구 런북(복원 `--no-privileges`로 기본 권한이 다시 붙음)·`DeployDbRolesIntegrationTest` 기대값은 PR에서 요청, S21 혼자 쓰기는 공유 권유 없음, S22 판정 전 반대는 판단 기록대로, S23 만료 알림은 `EXPIRED`·이미 만든 알림은 스터디 상태를 안 봄, S24 오늘 현황 API 지표·재시도 API 스펙 제안·경로, S25 수동 인증도 요청 수 제한(9.7, 값은 T29 테스트와 겹치지 않게). spec-reviewer '수정 필요' 6개(S19 해석을 정해진 것처럼 적음, S25 하루 5건 제한과 T29 충돌, S20 마이그레이션 회수와 빌드, 인용 둘 등) → 고침. S24 T19는 S15 `AdminAccessIntegrationTest` 선례대로 두고 문구만 밝힘(코멘트에 답함). 스레드 12개에 모두 답하고 10개 해결, S19(열린 질문 10)·S24 T19는 사람이 보도록 열어 둠
- 열린 질문 결정 (사람 지시 "여기에 선택창으로 띄워주면 내가 선택할게. pr에 선택지를 올리지 말고 이 세션에서 결정하자" 2026-12-17, 선택창 2026-12-17·18, 모두 Recommended): 25개를 스펙·결정 대장·S18~S25에 반영(커밋 02d93c3, 7f1fa04). OD-12 확정(방장 본인 건도 방장이 결정하고 모두 봄, 7일 미결정은 자동 기각), 4.2 화살표 5개, 앱용 운영 웹훅 H-13, 손 계산 H-14, 늦게 처리된 풀이 자동 정정(인정 시각으로 배정, 판정이 인정과 처리 사이일 때만, 면제권 날은 성공·반환, 확정 기수는 정정 안 함, 멤버십은 인정 시각), 재전송은 원래 전달 시각·`RECOVERY`, 대조 P3, 판정 전 반대, 닫기 예약, 재가입 409, 금액 표시는 규칙 항목, 이의 익명화, 깔때기, 스펙 변경 제안 1·2. S18 PR은 S12 T8 판정 먼저 경우의 기대값 변경을 요청해야 함(결정 24). spec-reviewer 결정 반영 1차 16개·2차 6개·3차 2개 → 고침
- 다음: PR 검토·병합(사람) → 새 세션에서 S18
- 막힌 것: 없음
- PR: #100

## 2026-12-16 S16 PR #97 스펙 변경 제안 반영 (docs PR, 단계 진행 아님)
- 한 일: #97 제안 1~3 반영. security.md 9.7 '보안 헤더'와 5.9 '주의할 것'에 카카오 CSP 도메인 셋(`script-src https://t1.kakaocdn.net`, `connect-src https://kapi.kakao.com`, `form-action https://sharer.kakao.com`), 단계 목록 H-06 메모에 SDK 도메인 등록·JavaScript 키(Admin·REST 아님)·카카오에 로그인하지 않은 PC 팝업 확인, infra.md 9.6 비밀 표의 카카오 키 보관 위치를 저장소 변수 → web 이미지 빌드 인자로. 코드·설정과 대조함(`security-headers.conf`, `ci.yml` image 잡). Dependabot #89~#93 정리안은 채팅으로 드림(#89 node 26은 `.nvmrc`·engines와 함께 올려야 해 닫기 권함, #91·#92·#93은 병합 권함. #90은 1.30.8 다이제스트 갱신일 뿐이라 nginx 1.30.9 보안 패치(CVE 6건)는 열린 PR이 없음. 선택지에서 #90을 1.30.9라고 잘못 적었고 채팅에서 바로잡음)
- 상태: 빌드 확인 안 함 (문서만 바꿈, CI가 돎)
- 사람이 정한 것 (2026-12-16, 지시 "두개 다 병합했어 이제 뭘 해야해" 뒤 세션 선택지, 모두 Recommended): 순서 "스펙 제안 docs PR 먼저"(S18~ 초안은 새 세션), 스펙 제안 "셋 다 반영", Dependabot "정리안만 받기"
- 다음: 이 PR 병합(사람), Dependabot 정리(사람) → 새 세션에서 'P1 다음': backlog P2·P3를 S18~ 단계 문서 초안으로 펼치는 docs PR. Node 22 지원 종료(2027-04-30) 전에 node 26으로 `.nvmrc`·engines·web Dockerfile을 함께 올리는 일과 web 이미지의 nginx 1.30.9 올리기를 어디서 할지 정하기
- 막힌 것: 사람 할 일 H-06(카카오 앱·저장소 변수·공유 확인)
- PR: #99

## 2026-12-16 S16 PR #97 CodeRabbit 리뷰 반영 (같은 세션 이어서, 단계 진행 아님)
- 한 일: 지적 다섯을 반영. CI `image` 잡 변경의 근거가 단계 문서에 없음(workflow.md 4장 'CI 워크플로는 단계 문서가 정한 경우에만') → docs PR #98(S16 만들 것 8에 카카오 키 빌드 인자, H-06 행에 저장소 변수 등록)을 따로 열고 #97은 그 뒤 병합. frontend README: 변수를 등록해도 배포한 이미지는 그대로(다음 master 이미지부터), 개발용 앱의 SDK 도메인(화면 주소)과 웹 도메인(카드 링크의 https 주소)을 나눔. 테스트가 개발자의 `frontend/.env.local` 키를 읽어 '공유 문구 복사' 오류 테스트가 미리 받은 카드의 같은 문구로 통과하던 것 → `vite.config.ts` `test.env`로 키를 비움. SDK가 준비되고 카드만 기다릴 때 버튼이 꺼지는 테스트
- 상태: 빌드 통과(백엔드 1030개). 프론트 368개(새 2개: 키 테스트는 `.env.local`이 있을 때 고치기 전 실패, 카드 대기 테스트는 조건을 바꾸면 실패 확인)·lint·typecheck 통과
- 사람이 정한 것: 지시 "코드래빗의 리뷰가 도착했어 반영해"(2026-12-16). docs PR은 같은 날 사람이 고른 "저장소 변수"(선택지 설명에 'CI image 잡이 빌드 인자로 넘겨요 … CI 워크플로가 바뀌어요')를 단계 문서에 옮김
- 다음: #98 병합 → #97 병합(사람) → 스펙 변경 제안(#97 본문)을 받아들이면 docs PR → backlog P2·P3를 S18~ 단계 문서 초안으로 펼치는 docs PR
- 막힌 것: 사람 할 일 H-06(앞 기록과 같음)
- PR: #97 (docs PR #98)

## 2026-12-16 S16 마지막 묶음: 카카오톡 공유 (세션 7, S16 완료)
- 한 일: 만들 것 5. 화면 6 방장 공유 칸에 '카카오톡으로 공유'(`src/share/kakao.ts`: SDK 2.8.5를 SRI와 함께 공유 칸이 보일 때만 넣음, 텍스트 템플릿은 제목·요약 두 줄과 '현황 보기', 200자를 넘으면 코드 포인트로 199자 + '…'). 공유 카드를 미리 받아 누른 그 자리에서 `sendDefault`(PC 팝업), 화면을 보는 동안 1분마다·면제권 뒤 다시 받고, 받은 지 2분 넘은 카드는 보내지 않음. 키 `VITE_KAKAO_JAVASCRIPT_KEY`가 없으면 복사만. web Dockerfile `ARG`, CI `image` 잡이 저장소 변수 `vars.KAKAO_JAVASCRIPT_KEY`를 빌드 인자로. CSP `connect-src https://kapi.kakao.com`, `form-action https://sharer.kakao.com`. `check-dist` 비밀값 모양 검사, frontend README 카카오 절, `.gitignore`에 `frontend/.env.local`. 수용 기준 '핵심 흐름 기록'·'비밀값' 체크, S16 '완료'
- 상태: 빌드 통과(백엔드 그대로 1030개, Maven Central·Docker Hub 429로 몇 번 다시 돌림). 프론트 366개(새 27개, 구현 전 실패 확인)·lint·typecheck·build 통과, 기존 테스트 기대값 그대로. 같은 다이제스트 Nginx(`mirror.gcr.io`)에 conf·dist를 올려 Playwright로 실제 SDK(가짜 키) 확인: PC 팝업·sharer form POST, 휴대폰 UA 셋의 kapi 요청, 새 CSP 위반은 SDK 숨은 폼의 style 속성 하나(막지 않음). spec-reviewer '수정 필요'(탭이 뒤에 있다 돌아오면 옛 카드가 나감, `!card.isError`를 지키는 테스트 없음, 인계 기록 양식) → 테스트 먼저 더하고 고침. web 이미지 `docker build`는 여기서 끝까지 못 돌려 CI `image` 잡이 처음 확인
- 사람이 정한 것 (2026-12-16, 지시 "S16 마지막 묶음을 시작해" 뒤 세션 선택지, 모두 Recommended): 키 넣기 "저장소 변수", 메시지 "텍스트 템플릿", 브랜치 "feat/S16-kakao-share"
- 다음: PR 검토·병합(사람) → 스펙 변경 제안(PR 본문)을 받아들이면 docs PR → P1 단계가 모두 '완료'라 backlog P2·P3를 S18~ 단계 문서 초안으로 펼치는 docs PR(steps README 'P1 다음')
- 막힌 것: 사람 할 일 H-06(카카오 앱 JavaScript SDK 도메인·웹 도메인에 운영 도메인 등록, 단톡방·오픈채팅방 공유 확인). PR 스펙 변경 제안 2가 H-06에 더하자는 것(아직 반영 안 됨): 저장소 변수 `KAKAO_JAVASCRIPT_KEY` 등록, 카카오에 로그인하지 않은 PC 브라우저에서 공유 팝업이 CSP `form-action`에 막히지 않는지 확인
- PR: #97

## 2026-12-16 S16 PR #95 열린 질문 반영 (docs PR, 단계 진행 아님)
- 한 일: PR #95 열린 질문 1을 반영. security.md 9.7 '남용 방지'의 앱 단 요청 수 제한 대상과 `docs/steps/backlog-p2-p3.md` P2 '남용 방지' 행에서 '테스트 알림'을 빼고, 화면 10 테스트 알림은 기기 안에서만 띄워 서버 요청이 없어 대상이 아니라고 적음. 전체 기록이 16개가 되어 가장 오래된 전체 기록(2026-12-06 S16 PR #58 스펙 변경 제안 반영, #64)을 한 줄로 줄임
- 상태: 문서만 바꿈(빌드 확인 안 함). spec-reviewer '통과', 가벼운 지적 둘(9.7 이유 문장에 product.md 2.6 참조, '다음'에서 고르지 않은 선택지 내용 빼기) 반영. 요청 수 제한은 P2라 코드·동작은 그대로(코드에 Bucket4j 없음, 수동 인증 하루 5건은 도메인 규칙 `SelfReportService.DAILY_LIMIT`)
- 사람이 정한 것 (2026-12-16, 지시 "열린 질문 정해서 docs pr하자 선택지와 장단점 알려줘" 뒤 세션 선택지, 모두 Recommended): 열린 질문 1 "(가) 두 곳에서 빼기"(고르지 않은 것: "(나) 디스코드 '테스트 게시'로 바꾸기", "(다) 그대로 두고 P2 때 정하기"), 브랜치 "docs/s16-test-notification-limit"
- 다음: 이 PR 병합(사람) → 카카오 공유(H-06 뒤, S16 마지막 묶음: 수용 기준 '핵심 흐름 기록'·'비밀값' 체크, S16 완료)
- 막힌 것: 사람 할 일 H-06(카카오 키)
- PR: #96

## 2026-12-14 S16 PR #94 스펙 변경 제안 반영 (docs PR, 단계 진행 아님)
- 한 일: PR #94 제안 1~3 반영. product.md 2.6 '그 밖의 화면 경로'에 `/notifications`(화면 10, 기기 안 테스트 알림을 누르면 열림), 화면 표 10행 핵심 요소에 '알림을 받는 기기(등록한 때·마지막으로 받은 때)와 해제'. api.md 4.4 '웹 푸시 구독'에 '로그아웃과 이 기기 구독'(`POST /logout` 전에 서버에 이 기기 구독의 해제를 보내 2초까지만 기다리고 브라우저 구독 해제, 실패해도 로그아웃, 서버는 다음 발송의 404·410으로 지움. 보내는 조건(기억한 구독이 로그인한 사용자 것일 때)은 PR #94 에이전트 판단이라 적지 않음). 전체 기록이 16개가 되어 가장 오래된 전체 기록(2026-12-06 S16 묶음 2, #58)을 한 줄로 줄임
- 상태: 문서만 바꿈(빌드 확인 안 함). 새 문장은 master 코드(`forgetThisDevice`·`FORGET_DEVICE_WAIT_MS`, `RootLayout`의 로그아웃, `routes.tsx`의 `/notifications`, `TEST_NOTIFICATION.url`, 화면 10 기기 목록)와 대조함. spec-reviewer '수정 필요'(사람이 정하지 않은 DELETE 조건을 '사람이 정함' 항목에 적음, 기기 안 테스트 알림의 출처 2026-12-12가 빠짐, 줄인 #58 요약에서 PR 열린 질문 답이 첫 지시 밑으로 들어감) → 셋 다 고침. security.md 9.7 '남용 방지'의 요청 수 제한 대상 '테스트 알림'(이제 서버 요청 없음)은 사람이 정하지 않아 PR 열린 질문 1로 올림
- 사람이 정한 것 (2026-12-14, 지시 "merge했어 다음 작업을 진행해" 뒤 세션 선택지, 모두 Recommended): 반영 범위 "셋 다 반영", 제안 2의 기다리는 시간 "2초까지 적기", 브랜치 "docs/s16-notifications-spec-changes". 제안의 바탕은 같은 날 "/notifications", "로그아웃 전에 이 기기 구독 지움", 리뷰 반영 "2초"
- 다음: 이 PR 병합(사람, 열린 질문 1 security.md 9.7 '테스트 알림' 요청 수 제한을 어떻게 할지) → 카카오 공유(H-06 뒤, S16 마지막 묶음: 수용 기준 '핵심 흐름 기록'·'비밀값' 체크, S16 완료). 실제 iPhone·푸시 서비스 수신은 운영 도메인에서 확인
- 막힌 것: 사람 할 일 H-06(카카오 키)
- PR: #95

## 2026-12-14 S16 묶음 6: 알림 설정·서비스 워커·매니페스트·알림 권한 (세션 6)
- 한 일: 서비스 워커 `public/sw.js`(push로 알림, tag 없음, 누르면 같은 출처 경로만 열기, `skipWaiting`·`clients.claim`, fetch·캐시 없음, `// @ts-check` + `tsconfig.sw.json`), 매니페스트·아이콘(SVG 원본, PNG는 `scripts/make-icons.mjs`), `check-dist` 허용 목록. `src/push/`(지원 판별·구독·이 기기 기억 `{userId, subscriptionId}`·상태 훅). 화면 10 `/notifications`(허용, iOS 홈 화면 안내, 기기 안 테스트 알림, 알림을 받는 기기 목록·해제), 머리글 링크, 초대 새 가입·만든 직후 '알림 받기' 칸, 로그아웃 전에 이 기기 구독 지움. Nginx `location = /manifest.webmanifest`(`application/manifest+json`, 이미지 mime.types에 없음). 프론트 README PWA 절, S16 수용 기준 'sw.js·index.html 캐시 안 함' 체크
- 상태: 빌드 통과(백엔드 그대로). 프론트 320개(새 57개. 먼저 쓴 53개는 구현 전 45개 실패·가드 8개 통과, 리뷰 뒤 4개 더하고 새 테스트 하나의 기대값에서 tag를 빼 tag 없음 3개 실패·가드 2개 통과)·lint·typecheck·build 통과. 기존 테스트 기대값 그대로. web 이미지 `docker build`는 Docker Hub 429라, 같은 다이제스트 Nginx를 `mirror.gcr.io`에서 받아 설정·dist를 올려 `curl -I`와 Playwright 17개(실제 CSP, CDP로 실제 push) 확인. spec-reviewer '수정 필요'(알림 tag `종류 url`이 날짜 없이 어제 마감 전 알림을 소리 없이 덮음) → 테스트 먼저 바꾸고 tag를 뺌, 판단 기록·스펙 변경 제안 지적은 PR 본문에, 가드 테스트 2개(해제 404, 방장 재수락 칸 없음) 더함, 로그아웃 DELETE 시간 제한은 클라이언트 전체 일이라 '그 밖에 발견한 것'. 2차 '수정 필요'(코드 통과, 본문 사실 문장: 서비스 워커도 Chromium에서는 `cookieStore`로 CSRF 쿠키를 읽음, conf.d의 `types`는 기본 목록에 더해짐, 테스트 수) → 본문 고침
- 리뷰 반영 (CodeRabbit Minor 8개 모두, 사람 지시 "리뷰 완료됐어" 2026-12-14 뒤 계획 승인, 테스트 먼저): 아이콘 스크립트 준비를 모듈(`npm install --no-save playwright`)·브라우저 두 단계로 적음, 로그아웃이 실패해도 이 기기 상태·내 구독 목록을 다시 읽음, 이 기기 상태를 읽지 못하면 안내와 '다시 시도', 가입 직후 칸의 성공 안내는 지금도 받는 중일 때만, 내 구독 목록 조회를 `mySubscriptionsQuery`로 모아 가입 직후 칸도 캐시를 보기만 함(등록 성공 때 캐시 목록에 새 id를 바로 더함), localStorage에 쓰지 못하면 이번 방문 동안 메모리에, 로그아웃 전 DELETE는 2초에 끊음, 알림 등록과 로그아웃은 서로 막음(mutation 키 `pushEnableKey`·`signOutKey`). 새 테스트 10개는 구현 전 모두 실패, 이 PR의 다른 새 테스트와 master 테스트 기대값은 그대로. 프론트 330개(새 67개)·lint·typecheck·build, `./gradlew build` 통과, 바뀐 테스트 파일 셋 다섯 번 되풀이 통과. 같은 Nginx에서 Playwright 20개(로그아웃 503 뒤 화면 10 갱신, 등록 중 로그아웃 버튼 꺼짐, DELETE가 멈추면 약 2.3초 뒤 로그아웃) 확인. 리뷰 반영분 spec-reviewer 3차 '통과': 판단 기록 넷은 PR 본문에, 사소함 다섯 중 넷 반영(로그아웃 실패 안내는 다시 읽기를 기다리지 않음, 저장하지 못한 이 기기 값을 저장소의 옛 값보다 먼저 씀, README의 2초 범위와 '알림 허용', 2초 테스트 하한 1.5초). '다시 시도가 다시 읽는 동안에도 켜짐'은 TanStack Query v5 `fetchState`(데이터가 없으면 다시 받을 때 pending)로 성립하지 않아 가드 테스트로 고정. 리뷰 반영 뒤 직접 찾은 틈(내 구독 목록 캐시가 5분 뒤 정리돼 '서버에 없음' 공유가 끊김)은 `gcTime: Infinity`로 고침. 4차 '통과', 판단 기록 지적(저장에 실패하면 옛 값이 남아 새로고침 뒤 옛 구독을 이 기기로 봄)은 옛 값을 지우기로 하고 테스트 먼저 고침. 새 테스트 5개 더해 프론트 335개(새 72개, 4개는 구현 전 실패·1개 가드), lint·typecheck·build, 바뀐 파일 셋 다섯 번 되풀이, Playwright 20개 다시 확인. `npm install --no-save playwright`가 package.json·lock을 바꾸지 않음을 실행해 확인. 스레드 7개에 답하고 해결, 본문 추가 지적은 PR 댓글로 답함. push 뒤 CodeRabbit 2차 리뷰(`bd8eb5b` 기준, Minor 3개 중 1개는 이미 고쳐 자동 해결)를 알리고 사람이 "둘 다 고치고 답·해결"(2026-12-14)을 골라 계획 승인: 등록에 성공하면 이 기기 상태를 캐시에 바로 넣고 다시 읽기는 기다리지 않아 POST 뒤 바로 로그아웃할 수 있음(서로 막기는 등록 쓰기까지), 저장하지 못한 이 기기 값은 다른 탭이 저장소에 새로 저장하거나 저장소를 비우면(`storage` 이벤트) 버림. 새 테스트 2개 구현 전 실패 확인. spec-reviewer 5차 '수정 필요'(코드 결함 없음): 캐시 넣기를 지키는 가드 2개 더함, 다른 탭 테스트를 브라우저가 실제로 보내는 이벤트 순서로 바꿈(셋 모두 지키는 코드를 빼면 실패 확인). 프론트 339개(새 76개)·lint·typecheck·build, 바뀐 파일 셋 다섯 번 되풀이, Playwright 20개 다시 확인(재시작 뒤 dockerd를 다시 띄움). 2차 스레드 2개에 답하고 해결
- 사람이 정한 것 (2026-12-14, 지시 "S16 묶음 6 시작해" 뒤 세션 선택지, 모두 Recommended): 경로 "/notifications", 권한 요청 "가입 완료·만든 직후에 버튼 칸", 로그아웃 "로그아웃 전에 이 기기 구독 지움", 브랜치 "feat/S16-notifications-pwa". 테스트 알림은 2026-12-12 "기기 안에서만 띄우기". 리뷰 반영(2026-12-14, 지시 "리뷰 완료됐어" 뒤 세션 선택지, 모두 Recommended): 범위 "8개 모두", 로그아웃 정리 기한 "2초", 로그아웃·등록 겹침 "서로 막기", 스레드 "답하고 해결"
- 다음: PR 검토·병합(사람) → 스펙 변경 제안(1. product.md 2.6 `/notifications`, 2. api.md 4.4 로그아웃 전 이 기기 구독 지움, 3. product.md 2.6 화면 10에 알림을 받는 기기 목록·해제)을 받아들이면 docs PR → 카카오 공유(H-06 뒤, S16 마지막 묶음: 수용 기준 '핵심 흐름 기록'·'비밀값' 체크, S16 완료). 실제 iPhone·푸시 서비스 수신은 운영 도메인에서 확인
- 막힌 것: 사람 할 일 H-06(카카오 키). 참고: Docker Hub 429면 `docker pull mirror.gcr.io/<이미지>@<다이제스트>`로 같은 이미지를 받을 수 있음(public.ecr.aws는 'Data limit exceeded')
- PR: #94

## 2026-12-13 S16 후속: 현황 멤버의 active와 방장 넘기기 후보 (fix PR, 단계 진행 아님)
- 한 일: 오늘 현황·그날 상세 `members[]`에 `active`(날과 상관없이 지금 멤버인지, api.md 4.4)를 내보냄. 오늘은 `RosterMember.active` 그대로(쿼리 더하지 않음), 지난 날은 `StudyAccess.activeMemberIds`(`findActiveUserIds`) 한 번. 마감 전 알림·디스코드 카드가 쓰는 `RosterMember.active`의 뜻은 그대로. `openapi.json` 갱신. 화면 9 멤버 목록과 넘길 사람을 `active`로 거름. 400이면 그때 캐시에 있던 명단이 그대로인 동안만 그 사람을 빼고, 명단을 새로 받으면 `active`가 정함(다시 가입하면 다시 보임, #85 CodeRabbit 지적. 같은 내용이면 structural sharing으로 참조가 같아 계속 뺌)
- 상태: 빌드 통과(1030개, 새 3개는 구현 전 실패 확인). 프론트 테스트 262개(새 4개, 구현 전 실패 확인)·lint·typecheck·build 통과, 넘기기 테스트 10번 되풀이 통과. 기존 테스트 기대값은 그대로(`dayMember` 기본값에 `active: true`만 더함). Playwright 6개 확인(나간 멤버 숨김, 400 → 나감 → 다시 가입, 휴대폰·어두운 모드). spec-reviewer '수정 필요'(PR 본문 주장, 다시 받기 전에 다시 가입하면 계속 숨는 경합) → 제외 목록을 그때 명단에 묶는 방식으로 바꾸고 테스트를 더함 → 2차 '수정 필요'(PR 본문만: 400 뒤 다시 받기 전에 같은 날 다시 가입하고 다른 변화가 없으면 내용이 같아 계속 숨음) → PR '남는 경우'에 적고 테스트 이름을 '내용이 바뀐 명단'으로 좁힘. 코드는 기존 400 테스트 기대값과 부딪혀 그대로 둠(PR '꼭 봐 주세요')
- 리뷰 반영 (CodeRabbit 1개, 사람 지시 "리뷰 완료됐어 반영해봐" 2026-12-13 뒤 계획 승인, 테스트 먼저): 400 제외를 명단 참조 대신 오늘 현황의 성공한 받기 횟수(`dataUpdateCount`, `useSyncExternalStore`로 쿼리 캐시에서 읽음)에 묶음. 400 뒤 받기가 한 번이라도 성공하면 `active`가 정해, 같은 날 다시 가입하고 다른 변화가 없어도 다시 보임. 받기가 실패하면 계속 뺌. 이 PR의 4번째 테스트를 같은 내용으로 넓힘(리뷰 전 구현에서 실패 확인), 가드 테스트 1개 더함(다시 받기 실패면 계속 뺌, 전에도 통과). 기존 400 테스트는 단언을 그대로 두고 다시 받는 응답에서 나간 그 사람만 `active` 거짓으로 바꿈(새 계약대로의 '이미 나갔음', PR 판단 기록 '꼭 봐 주세요'). 프론트 263개·lint·typecheck·build, 넘기기 10번 되풀이, `./gradlew build` 통과, Playwright 7개(같은 내용으로 다시 가입) 확인. spec-reviewer 3차 '수정 필요'(PR 본문 문구 두 곳, 답글 없음) → 고침. 스레드에 반영 커밋을 들어 답함(줄이 바뀌어 CodeRabbit 쪽에서 이미 해결됨)
- 사람이 정한 것 (2026-12-13, 지시 "다음 단계 진행해" 뒤 계획 승인): 인계 기록의 '다음'대로 이 fix PR. 제외 목록 처리는 승인한 계획(다시 받은 명단이 나갔다고 알려 준 뒤 `active`를 따름)에서 spec-reviewer 지적으로 바꿈(에이전트 판단, PR 판단 기록). 따르는 스펙은 #85 제안 1 "(가) active 필드", #86 열린 질문 1 "(나) 늘 지금 멤버인지"
- 다음: PR 검토·병합(사람) → 새 세션 S16 묶음 6: 화면 10 알림 설정(푸시 허용, iOS 홈 화면 안내, 기기 안 테스트 알림) + 서비스 워커·매니페스트·아이콘·알림 권한(만들 것 3·4, `check-dist.mjs` 허용 목록, `sw.js`·`index.html` 캐시 안 함 수용 기준) → 카카오 공유(H-06)
- 막힌 것: 없음. 참고: 워커가 바뀐 뒤 dockerd가 "failed to save containerd pid to disk: process with PID 460 is still running"이나 "timeout waiting for containerd to start"(로그에 'containerd is still running pid=…')로 뜨지 않으면, 그 PID가 없는 것을 확인하고 `/var/run/docker/containerd/containerd.pid`만 지운 뒤 `CLAUDE_CODE_REMOTE=true bash scripts/cloud-session-setup.sh`
- PR: #88

## 2026-12-13 S16 PR #86 열린 질문 결정 반영 (docs PR, 단계 진행 아님)
- 한 일: PR #86이 열린 질문 두 개를 정하지 않은 채 병합돼, 사람이 정한 것을 반영함. 열린 질문 1: api.md 4.4 '현황 멤버가 지금 멤버인지'를 그날 상세(`/days/{date}`)까지 넓히고 `active`는 날과 상관없이 지금 멤버인지로 적음. 열린 질문 2: 스펙을 바꾸지 않음(기수 중 규칙 변경의 `rule` ID 유지는 적지 않음. 화면 9는 지금처럼 1기 `SCHEDULED`와 `rule` ID를 함께 봄). 전체 기록이 16개가 되어 가장 오래된 전체 기록(#47)을 한 줄로 줄임
- 상태: 문서만 바꿈(빌드 확인 안 함). 새 문장은 `StudyDays.load`·`rosterOf`(오늘이면 `findMembersDuring`이 지금 활성 멤버십을 담음), `MembershipRepository.findActiveUserIds`와 대조함
- 사람이 정한 것 (2026-12-13, 지시 "열린 질문을 안 정래버렸어. 선택지와 장단점읗 비교해서 가져오면 내가 선택할게" 뒤 세션 선택지, 모두 Recommended): 열린 질문 1 "(나) 늘 지금 멤버인지", 열린 질문 2 "(가) 적지 않음"
- 다음: 이 PR 병합(사람) → 제안 1 fix PR(`fix/S16-member-active`, 테스트 먼저: 오늘 현황·그날 상세 `members[]`에 `active`. 오늘은 `RosterMember.active` 그대로, 지난 날은 `findActiveUserIds`로. `openapi.json` 갱신. 화면 9 넘기기 후보를 `active`인 멤버로 거름, 400이면 빼는 처리는 그대로. #85 CodeRabbit '다시 가입한 멤버' 지적은 거의 풀리지만, 고른 뒤 나감 → 400 → 다시 가입이면 제외 목록에 남아 숨는 경합은 남으니 fix PR에서 제외 목록 처리를 봄) → 새 세션 S16 묶음 6: 화면 10 알림 설정 + 서비스 워커·매니페스트·아이콘·알림 권한(만들 것 3·4) → 카카오 공유(H-06)
- 막힌 것: 없음
- PR: #87

## 2026-12-13 S16 PR #85 스펙 변경 제안 반영 (docs PR, 단계 진행 아님)
- 한 일: PR #85 제안 1~3 반영. api.md 4.4 '오늘 현황 멤버가 지금 멤버인지'(`/today` `members[]`의 `active`, 오늘 나간 사람은 거짓, 다시 가입했으면 참, 방장 넘기기 후보는 참인 멤버 중 방장 자신을 뺀 사람), api.md 4.4 '규칙 변경과 규칙 버전'에 1기 시작 전 변경은 1기 시작일 버전을 새 ID로 바꿔 `rule`로 돌려주고 `upcomingRules[]`가 빈다는 것(`StudyRuleService`), product.md 2.6 화면 경로 `/studies/{id}`에 읽기 전용 상세 내용. 전체 기록이 16개가 되어 가장 오래된 전체 기록(2026-12-01 S16 후속, #46)을 한 줄로 줄임
- 상태: 문서만 바꿈(빌드 확인 안 함). 새 문장은 서버 코드(`StudyRuleService.change`·`changeBeforeFirstSeason`, `StudyDayContext`)와 대조함. spec-reviewer '수정 필요'(`members[]`를 판정 대상이라고 잘못 적음, 사람이 고른 범위를 넘는 `/days/{date}`의 `active` 뜻과 기수 중 `rule` ID 유지·화면이 경로를 아는 법, 후보에서 방장 자신 빼기) → 고르지 않은 둘은 빼고 PR '열린 질문' 1·2로 올림
- 사람이 정한 것 (2026-12-13, 지시 "다음에는 뭘 해야할까" 뒤 세션 선택지, 모두 Recommended): 다음 작업 "docs PR 먼저", 제안 1 "(가) active 필드", 제안 2·3 둘 다 반영
- 다음: 이 PR 병합(사람, 열린 질문 1 `/days/{date}`의 `active` 뜻, 2 기수 중 `rule` ID 유지를 스펙에 적을지) → 제안 1 fix PR(`members[]`에 `active`를 내보내고 `openapi.json` 갱신, 화면 9 넘기기 후보를 `active`인 멤버로 거름. 400이면 빼는 처리는 그대로, 테스트 먼저) → 새 세션 S16 묶음 6: 화면 10 알림 설정(푸시 허용, iOS 홈 화면 안내, 기기 안 테스트 알림) + 서비스 워커·매니페스트·아이콘·알림 권한(만들 것 3·4, `check-dist.mjs` 허용 목록, `sw.js`·`index.html` 캐시 안 함 수용 기준) → 카카오 공유(H-06)
- 막힌 것: 없음
- PR: #86

## 2026-12-12 S16 묶음 5: 스터디 설정·스터디 상세·디스코드 상태 조회 (세션 5)
- 한 일: 백엔드 `GET /api/studies/{id}/channels/discord`(방장만, 혼자 쓰기는 200 빈 상태, T19)와 `openapi.json` 갱신. 화면 9 `/studies/:id/settings`(이름, 규칙 변경: 마지막 예정 버전으로 채워 `basedOnRuleId`·저장 전 적용 시점 묶음·409면 최신으로 다시 채움, 초대 링크, 디스코드 상태·등록·테스트 게시·지우기, 방장 넘기기: 후보는 `/today`의 `members[]`). `/studies/:id`를 읽기 전용 상세로(지금 규칙, 예정된 변경과 적용 시작일, R2 안내, 멤버의 스터디 나가기, 방장·혼자 쓰기는 안내). `ComingSoonPage` 지움. 규칙 폼·초대 링크·조회 키를 `src/studies/`로 옮김. 오늘 현황 머리에 상세·설정 링크. 단계 문서 T19 체크
- 상태: 빌드 통과(1027개, 새 5개는 구현 전 405로 실패 확인). 프론트 테스트 244개(새 54개, 구현 전 실패 확인. 이미 맞던 동작을 덮는 1개만 처음부터 통과)·lint·typecheck·build 통과. 기존 테스트 기대값은 그대로. Playwright 16개 확인(규칙 저장·409·1기 전, 디스코드 등록·테스트·GONE·지우기, 방장 넘기기, 상세 나가기, 휴대폰·어두운 모드). 눌러 보다 문구 두 곳 고침. spec-reviewer 1차 '수정 필요'(1기 전 적용 시점·첫날 길이 비교 대상, 넘기기 400이면 그 사람 빼기, 나가기 문구) → 2차 '수정 필요'(1기 전인지를 기수 상태가 아니라 오늘 현황 `studyDay`로, 5.13 주의) → 3차 '통과', 판단 기록 지적 둘(저장 뒤 오늘 현황 새로 받기, 실패 시 다시 불러오기)도 고침. 남는 것: 저장 전 묶음은 받아 둔 오늘 현황을 써서 화면을 연 채 1기 첫날이 되면 어긋날 수 있음(PR 판단 기록)
- 리뷰 반영 (CodeRabbit 16개 중 13개, 사람 지시 "코드래빗의 리뷰를 반영해봐. 무조건 반영하지 말고 필요하다고 생각되는 것만 반영해." 2026-12-13, 테스트 먼저): 위임 확인을 물어본 멤버 ID에 고정(빠지면 닫음), 보낸 뒤 상세가 바뀌었으면 늦게 온 저장 응답으로 덮지 않고 다시 받음, 이름·규칙 저장 중(409 처리까지) 폼 잠금·흐리게, 규칙 저장 직전 오늘 현황을 다시 받아 적용 시점이 바뀌면 보내지 않음(모른다고 보여 줬으면 확인 없이 보냄), 저장 뒤 안내는 응답의 지금 규칙 id로(서버 구현에 기대 스펙 변경 제안 3), 오늘 현황 재조회 실패면 적용 시점을 나누지 않음, 상세·설정·디스코드 재조회 실패 안내와 재조회 404면 찾지 못함(`StaleNotice`, 오늘 현황과 함께 씀), 숨은 벌금 금액은 기준 값으로, 초대 링크 복사 실패 안내(`browser.copyText`), 테스트 대기, 백엔드 새 테스트의 불리언 필드 검사. 반영 안 함 3개: 첫날 길이 서머타임 2건(R2는 기준 시각 차이, 드묾, PR '그 밖에 발견한 것'), 같은 날 다시 가입한 멤버 되살리기(스펙 변경 제안 1). 프론트 테스트 258개(새 15개 구현 전 실패 확인, 그중 1개는 바꾼 테스트)·lint·typecheck·build, `./gradlew build` 1027개 통과. Playwright 22개(잠금, 위임 확인 닫힘, 재조회 실패 안내, 복사 실패) 확인하고 잠긴 폼이 똑같아 보여 흐리게 함. 리뷰 반영분 spec-reviewer 4차 '통과', 판단 기록 지적(적용 시점을 모를 때 막히던 것)은 고침. 스레드 15개에 답하고 해결함
- 사람이 정한 것 (2026-12-12, 지시 "S16 묶음 5 시작해" 뒤 세션 선택지, 모두 Recommended): 범위 "9만, 10은 PWA와 다음 PR", 화면 10 테스트 알림 "기기 안에서만 띄우기"(서비스 워커 `showNotification`, 백엔드·스펙 변경 없음), 상세·나가기 "읽기 전용 상세 + 나가기", 브랜치 "feat/S16-study-settings"
- 다음: PR 검토·병합(사람) → 스펙 변경 제안(1. 오늘 현황 `MemberResponse`에 `active` 또는 방장용 멤버 목록 API, 2. product.md 2.6 `/studies/{id}` 상세 내용, 3. api.md 4.4 규칙 변경 응답에서 1기 전 변경이면 `rule`이 새 ID로 바뀐다는 것 또는 적용 시작일)을 받아들이면 docs PR → 새 세션 S16 묶음 6: 화면 10 알림 설정 + 서비스 워커·매니페스트·알림 권한(만들 것 3·4, `sw.js`·`index.html` 캐시 안 함 수용 기준), 테스트 알림은 기기 안 `showNotification` → 카카오 공유(H-06)
- 막힌 것: 없음
- PR: #85

## 2026-12-12 S16 후속: 철회한 수동 인증을 낸 직후 안내와 목록이 함께 보기 (fix PR, 단계 진행 아님)
- 한 일: PR #82 CodeRabbit 지적 2개를 고침. 화면 7에서 철회에 성공한 수동 인증 id를 페이지 상태로 올려 낸 직후 안내와 아래 목록이 함께 봄(한쪽에서 철회하면 다른 쪽도 철회한 것으로 보여 같은 인증에 DELETE를 다시 보내지 않음). 철회(204) 뒤 내 풀이 다시 받기가 실패해도 그 줄은 서버 철회 결과처럼 '인증에 쓰지 않음'·'철회함'이고 철회 버튼이 없음. 다른 탭에서 철회한 것은 다시 받은 목록으로만 앎
- 상태: 빌드 통과(1022개, 백엔드 코드는 그대로). 프론트 테스트 190개(새 5개, 구현 전 4개 실패, 회귀 1개는 처음부터 통과)·lint·typecheck·build 통과. Playwright로 세 장면 12개 확인. 기존 테스트 기대값은 그대로. spec-reviewer '통과', 고려 1개(안내 철회 실패 뒤 목록 철회면 실패 안내 숨김)·참고 2개 반영
- 사람이 정한 것 (2026-12-12, 지시 "기다리지 않아도 돼. 내가 #82 리뷰를 확인하고 병합했어. 다음 작업을 시작하자" 뒤 세션 선택지, 모두 Recommended): #82 CodeRabbit 지적 2개 "작은 fix PR로 고치기"(고친 뒤 #82 스레드 두 곳에 PR 링크로 답하고 해결), 제안 1 "docs PR로 반영"(PR #83), 묶음 5 "새 세션에서"
- 다음: 이 PR 병합(사람, #83은 병합됨. master를 merge해 progress.md 맨 위 충돌을 풂) → 새 세션에서 S16 묶음 5 설정(9)·알림 설정(10)·디스코드 상태 GET + T19. 화면 10 '테스트 알림'은 스펙에 API가 없어 계획 때 먼저 여쭤봄 → PWA·알림 권한, 카카오 공유(H-06)
- 막힌 것: 없음. 참고: 워커가 바뀐 뒤 dockerd가 "delete /var/run/docker.pid: process with PID 428 is still running"으로 뜨지 않으면, 그 PID가 없는 것을 확인하고 pid 파일만 지운 뒤 `CLAUDE_CODE_REMOTE=true bash scripts/cloud-session-setup.sh`
- PR: #84

## 2026-12-12 S16 PR #82 스펙 변경 제안 반영 (docs PR, 단계 진행 아님)
- 한 일: PR #82 제안 1을 api.md 4.4 '내 스터디 목록'에 반영(한 줄의 `timezone`은 스터디 시간대, 스터디 상세의 `timezone`과 같은 IANA 이름, 화면 2의 마감 `24:00` 표기에 씀). 인계 기록이 16개가 되어 가장 오래된 전체 기록(2026-11-30 OD-10 docs PR, #43)을 한 줄로 줄임
- 상태: 빌드 확인 안 함 (문서만 바꿈, CI가 돎)
- 사람이 정한 것 (2026-12-12, 지시 "기다리지 않아도 돼. 내가 #82 리뷰를 확인하고 병합했어. 다음 작업을 시작하자" 뒤 세션 선택지, 모두 Recommended): 제안 1 "docs PR로 반영"(제안 1은 PR #82 때 지시 "병합했어. 다음으로 뭘 할까" 뒤 세션 선택지 "목록에 timezone을 더하고 제안"에서 나옴), #82 CodeRabbit 지적 2개 "작은 fix PR로 고치기"(`fix/S16-withdraw-state-sync`), 묶음 5 "새 세션에서"
- 다음: 이 PR과 fix PR 병합(사람, 나중 병합 쪽이 progress.md 맨 위 충돌을 풂) → 새 세션에서 S16 묶음 5 설정(9)·알림 설정(10)·디스코드 상태 GET + T19. 화면 10 '테스트 알림'은 스펙에 API가 없어 계획 때 먼저 여쭤봄 → PWA·알림 권한, 카카오 공유(H-06)
- 막힌 것: 없음
- PR: #83

## 2026-12-12 S16 후속: 목록 철회, 만든 날 전날 링크, 화면 2 마감 24:00 (fix PR, 단계 진행 아님)
- 한 일: docs PR #81이 스펙에 넣은 것을 구현. 백엔드는 내 풀이 `selfReport`(`SolveRecordRepository` 세 쿼리를 `left join SelfReport`로, count 그대로), 스터디 상세 `firstStudyDay`(`StudyDays`와 같은 `calendar.studyDayOf(createdAt)`), 내 스터디 목록 한 줄 `timezone`(스펙 변경 제안 1), `openapi.json` 갱신. 화면 7은 인정된 수동 인증 줄에서 한 번 더 묻고 철회(철회한 줄은 '철회함'), 화면 6은 만든 날과 그 전에 전날 링크 없음, 화면 2는 마감 `24:00` 표기(한국 시간 아닌 스터디만 시간대 안내)
- 상태: 빌드 통과(1022개). 프론트 185개(새 9개)·lint·typecheck·build 통과. 구현 전 새 테스트 13개(백엔드 4, 프론트 9) 모두 실패 확인. Playwright 10개 확인. spec-reviewer '수정 필요'(필수: 기존 테스트 기대값 변경은 사람 승인 먼저)는 세션 선택지로 승인받아 반영, 고려·참고는 PR 본문에 적음
- 사람이 정한 것 (2026-12-12, 모두 Recommended): 지시 "병합했어. 다음으로 뭘 할까" 뒤 "이 세션에서 바로", "목록에 timezone을 더하고 제안", "한 번 더 묻기", "fix/S16-solves-withdraw-first-day". spec-reviewer 지적 뒤 기존 테스트 기대값 한 줄 "Approve this one line"(`MyStudiesPage.test.tsx` '카드에 오늘 내 상태가 보인다'의 `/마감 12월 1일 오전 4:00/` → `/마감 28:00/`, 커밋 `4e55718`)
- 다음: PR 검토·병합(사람) → docs PR(제안 1: api.md 4.4 목록 한 줄 `timezone`) → 묶음 5 설정(9)·알림 설정(10)·디스코드 상태 GET + T19 → PWA·알림 권한, 카카오 공유(H-06)
- 막힌 것: 없음. 참고: 워커 재시작 뒤 dockerd가 "timeout waiting for containerd"로 뜨지 않으면 `CLAUDE_CODE_REMOTE=true bash scripts/cloud-session-setup.sh`
- PR: #82

## 2026-12-12 S16 PR #80 스펙 변경 제안 반영 (docs PR, 단계 진행 아님)
- 요약: PR #80 제안 1~3과 '마감 표기'를 반영(product.md 2.6 `/solves`·면제권 위치·마감 `24:00` 표기, api.md 4.4 내 풀이 `selfReport`·상세 `firstStudyDay`). 사람이 정함: 2026-12-12 지시 "병합했어. 스펙 변경 제안 docs PR 진행해" 뒤 세션 선택지(모두 Recommended: "셋 다 반영", "24:00으로 통일 + 스펙에", "지금대로 멈추고 다시 고르기", "docs/s16-solves-spec-changes, 뒤는 작은 PR"). 빌드 확인 안 함(문서만). PR: #81

## 2026-12-12 S16 묶음 4: 오늘 현황·내 풀이·면제권 (세션 4)
- 요약: 화면 6(오늘 현황·그날 상세: 멤버별 상태·벌금, 방장 공유 문구 복사)·화면 8(내 오늘 칸의 면제권)·화면 7(`/solves`: 확인 대기 지정, 수동 인증·제출 직후 철회). 사람이 정함: 2026-12-12 지시 "S16 묶음 4 시작해" 뒤 세션 선택지(모두 Recommended: "/solves + 면제권은 오늘 현황 안", "제출 직후만 + 스펙 제안", "텍스트 복사만, 카카오는 H-06 뒤"), 리뷰 반영 지시 "리뷰가 끝났어. 대응해봐."(CodeRabbit 4개). 빌드 통과(프론트 176개). PR: #80

## 2026-12-10 PR #73 열린 질문 반영: 사람 할 일 H-12 (docs PR, 단계 진행 아님)
- 요약: 단계 목록 '사람 할 일'에 H-12(nginx 다음 stable 1.32가 나오면 web 베이스 올리기를 요청). 같은 날 앱 이미지 glibc CVE-2026-136270으로 모든 PR의 `image`가 막혀 PR #74(빌드 때 `apt-get upgrade`)로 풂. 사람이 정함: 2026-12-10 지시 "73 열린 질문 정하자. 선택지와 장단점을 가져와 내가 선택할게" 뒤 세션 선택지 "사람 할 일 H-12". 빌드 확인 안 함(문서만). PR: #75

## 2026-12-08 S16 PR #65 스펙 변경 제안 반영 (docs PR, 단계 진행 아님)
- 요약: PR #65 제안 2를 api.md 4.4 '설치된 레포 목록'에 반영(앞의 1,000개까지, 넘으면 400), 제안 1(내 풀이 `source` 필터)은 backlog P2 표에 한 줄. 사람이 정함: 2026-12-08 지시 "다 병합했어. 다음으로 뭘 하면 돼?" 뒤 세션 선택지(docs PR 먼저 → 묶음 4, 제안 2만 반영, Dependabot 정리안만), 2026-12-10 선택지(#71 닫기 + nginx 마이너 무시, glibc CVE는 빌드 때 apt 업그레이드 PR #74). 빌드 확인 안 함(문서만). PR: #72

## 2026-12-06 S16 묶음 3: GitHub 연결 (세션 3)
- 요약: 화면 5(`/github`: 설치 전 세 단계 안내, 레포 고르기·바꾸기(100개씩, 1,000개에서 멈춤), 정지 안내, 연결 뒤 테스트 커밋 확인), 홈이 `?github_setup=ok|unverified`면 `/github`로 보내 3초마다 1분까지 설치 확인, `RequireLogin`·`LoginCheckFailed`, Dependabot npm `typescript`·`@types/node` 메이저 무시. 사람이 정함: 2026-12-06 지시 "이어서 해" 뒤 세션 선택지(홈이 /github로 보내기, 내 풀이 최근 기록, 3초마다 최대 1분, #61·#63 닫고 무시 설정), 리뷰 반영 "PR #65에서 함께 고치기". 빌드 통과(프론트 98개). 실제 App 설치 흐름은 H-02. PR: #65

## 2026-12-06 S16 PR #58 스펙 변경 제안 반영 (docs PR, 단계 진행 아님)
- 요약: product.md 2.6에 '그 밖의 화면 경로'(`/studies/new` 화면 3, `/invite#토큰` 화면 4, `/github` 화면 5). 사람이 정함: 2026-12-06 지시 "이어서 해" 뒤 세션 선택지 범위 "세 경로 모두", Dependabot npm PR #59~#63은 "정리안만 가져오기". 빌드 확인 안 함(문서만). PR: #64

## 2026-12-06 S16 묶음 2: 스터디 만들기·초대 수락 (세션 2)
- 요약: 화면 3(`/studies/new`, 기본 + '규칙 바꾸기' 펼침, 만든 뒤 초대 링크)·화면 4(`/invite#토큰`, 규칙 요약·예정된 변경, 가입 → `/github`), 로그인 전 초대 토큰을 탭 sessionStorage에, Dependabot npm, Nginx `/api/invitations/` 접속 기록 끔. 사람이 정함: 2026-12-06 지시 "S17을 마무리했어. 이제 남은 일을 수행해. 추측하지말고 질문해" 뒤 세션 선택지(초대 주소 "/invite#토큰", 가입 뒤 "가입 완료 화면 → /github" 등). PR 열린 질문(지시 "열린 질문에 문구는 네가 추천해봐. 내가 보고 정할게. 선택하면 적용해서 pr을 닫자"): 이미 멤버 재수락 "내 목록으로 확인해 나눠 보여 주기", "CI 통과하면 squash 병합". 빌드 통과(백엔드 1018개, 프론트 68개). PR: #58

## 2026-12-05 S17 PR #48 스펙 변경 제안 반영 (docs PR, 단계 진행 아님)
- 요약: PR #48 제안 1·2·3·5·6·7과 제안 4 "npm 더하기" 반영(infra.md 9.6 비밀 파일·R2 잠금·프록시 헤더, architecture 4.1, security 9.7 Dependabot npm, 5.3 웹훅 한도 앱 5MB·Nginx 6MB, 새 H-11 배포 전 사람 보안 점검, S16 만들 것 9). 사람이 정함: 2026-12-05 지시 "docs PR부터 진행해 그리고 배포는 좀 나중에 진행하자…" 뒤 세션 선택지. 빌드 확인 안 함(문서만). PR: #57

## 2026-12-05 S17 배포 산출물 (세션 1/1)
- 요약: 앱·web 이미지(비root, 다이제스트 고정), Nginx, `deploy/compose.yaml`(cloudflared·web·app), env 예시, 배포·백업·알림·Compose 검사 스크립트와 systemd 유닛, DB 역할·스키마와 `DeployDbRolesIntegrationTest`, CI `image`·`publish` 잡과 Gradle 캐시, Dependabot, 결정 제안서 013, 런북 4개. 사람이 정함: 2026-12-04 지시 "S17 시작해. 추측하지말고 질문해" 뒤 세션 선택지(web 이미지 따로, DB 계정 분리, GHCR 공개 등), PR 열린 질문 R2 "잠금 29일 + 수명 주기 30일", `image` "필수로 넣기". 빌드 통과(1018개). 남은 사람 할 일 H-07·H-08. PR: #48

## 2026-12-01 S16 후속 PR #46 스펙 변경 제안 반영 (docs PR, 단계 진행 아님)
- 요약: api.md 4.4 '내 스터디 목록'의 `today`에 `exemptReason`. 제안 2(목록 API 소속)는 스펙에 모듈별 API 표가 없어 바꿀 곳 없음. 사람이 정함: 2026-12-01 지시 "이어서해" 뒤 제안 1 "받아들여 docs PR로 반영", 묶음 2 "새 세션에서". 빌드 확인 안 함(문서만). PR: #47

## 2026-12-01 S16 후속: 목록의 오늘 내 상태와 수동 인증 링크 정규식 (fix PR, 단계 진행 아님)
- 요약: api.md 4.4 목록 `today` 구현(목록 API를 progress 웹 `MyStudyController`로, study `MyStudyDays`, progress `MyStudyTodayService`, `today.exemptReason`), `SelfReportRequest` 정규식 `[Hh][Tt][Tt][Pp][Ss]?://\S+`, 화면 2는 목록 `today`로 그림. 사람이 정함: 2026-12-01 지시 "이어서 해" 뒤 "목록 API를 progress 웹으로 옮김", "exemptReason을 더하고 제안", 기존 프론트 테스트 하나 "그 테스트를 지움". 빌드 통과(백엔드 1012개, 프론트 31개). PR: #46

## 2026-12-01 S16 PR #44 스펙 변경 제안 반영 (docs PR, 단계 진행 아님)
- 요약: PR #44 제안 1~5 반영(api.md 4.4 목록 `today`·명세 파일과 null 규칙, security 9.7 CSP `img-src`·9.8 처리방침 `/privacy`, architecture 4.1 화면 경로, 단계 목록 H-00 필수 검사·H-08 메모, S17 만들 것 3도 맞춤). 사람이 정함: 2026-11-30 지시 "열린 질문 두 개를 결정하자. 선택지와 장단점을 가져와" 뒤 "프론트 /privacy 화면", "changes·frontend 둘 다 필수", 2026-12-01 지시 "이어서 해" 뒤 제안 1~4 반영, "작은 백엔드 fix PR → 묶음 2". 빌드 확인 안 함(문서만). PR: #45

## 2026-11-30 S16 프론트엔드 묶음 1: 골격·랜딩·내 스터디 (세션 1)
- 요약: 만들 것 1·7·8, 화면 1·2(만들 것 6은 경로만). `frontend/`(React·Vite·openapi-fetch·react-router·TanStack Query), `frontend/openapi.json`을 `OpenApiIntegrationTest`가 비교(갱신 `-PupdateOpenApi=true`), CI `changes`→`frontend` 잡. 사람이 정함: 2026-11-30 지시 "S16 시작해" 뒤 세션 선택지(모두 Recommended, 브랜치 `feat/S16-frontend-skeleton`, "스터디마다 /today 호출 + 제안", "백엔드 테스트가 비교", "/privacy 자리 화면"), 열린 질문(처리방침 "프론트 /privacy 화면", 필수 검사 "changes·frontend 둘 다 필수", CodeRabbit "②~⑥ 이 PR에서 고침, ①은 제안만"). 빌드 통과(프론트 30개). 참고: dockerd가 옛 pid로 안 뜨면 PID가 없는지 보고 `/var/run/docker.pid`를 지운 뒤 설정 스크립트, lockfile은 `npx npm@11 install`. PR: #44

## 2026-11-30 OD-10 프론트 코드 위치 결정 반영 (docs PR, 단계 진행 아님)
- 요약: 결정 대장 OD-10 확정(같은 레포의 `frontend/`), frontend.md 머리말, S16 결정 게이트·만들 것 1(위치)·새 만들 것 8(CI 프론트 잡: `frontend/`가 바뀔 때 설치·타입 검사·빌드, 첫 PR에서). 사람이 정함: 2026-11-30 질문 "S16이 아니라 17이야?" 뒤 세션 선택지(모두 Recommended, "OD-10 정하고 S16", "같은 레포 frontend/", "S16에서 CI에 추가"). 빌드 확인 안 함(문서만). PR: #43

## 2026-11-29 S15 후속: 혼자 남은 방장 탈퇴, 닫힌 스터디, 알림 90일 정리 (같은 세션, S15 마무리)
- 요약: S15 미체크 수용 기준 셋. 다른 활성 멤버가 없는 스터디의 방장도 계정 삭제 때 탈퇴시키고 스터디를 `CLOSED`로(V13), 닫힌 스터디 초대 수락 410, 알림 90일 정리 작업(ShedLock `notification-retention`), 배치·생성기의 닫힌 스터디 건너뛰기. 사람이 정함: 2026-11-29 세션 선택지(모두 Recommended, 기존 테스트는 "멤버를 더해 409 유지": 기대값 그대로). 빌드 통과(1000개). PR: #42

## 2026-11-29 S15 스펙 변경 제안과 열린 질문 결정 반영 (docs PR, 단계 진행 아님)
- 요약: PR #39 제안 1~10, PR #40 제안 1~3 반영, 결정 011·012 확정(혼자 남은 방장 예외, 위임이 먼저면 409), 이 PR 열린 질문 넷의 결정(알림 90일 정리, 빈 스터디 `CLOSED`, 관리자·재분석 세부, S15 만들 것 7·8과 새 수용 기준 둘), 남은 날 미판정(R14 예외)·스터디 닫기 백로그. 사람이 정함: 2026-11-29 세션 선택지(모두 Recommended). 다음은 코드 PR `fix/S15-sole-owner-deletion`. PR: #41

## 2026-11-29 S15 후속: 계정 삭제 경합과 CodeRabbit 리뷰 반영 (같은 세션, 단계 진행 아님)
- 요약: PR #39 CodeRabbit 지적 5건 + 열린 질문 6. 요청마다 탈퇴 확인 필터, `UserDirectory#requireActive`(사용자 행 `FOR KEY SHARE`, 탈퇴면 401)를 다섯 경로에, 설치 연결·위임은 사용자 행 먼저, 관리자 조회 `REPEATABLE_READ`, 결정 제안서 011 갱신. 사람이 정함: 2026-11-29 세션 선택지(모두 Recommended). 빌드 통과(990개). 참고: 워커 재시작 뒤 dockerd가 안 뜨면 옛 `/var/run/docker.pid`를 지우고 `CLAUDE_CODE_REMOTE=true bash scripts/cloud-session-setup.sh`. PR: #40

## 2026-11-29 S15 계정 삭제와 운영 도구 (세션 1/1)
- 요약: 결정 제안서 011(auth `AccountDeletionParticipant`, 단계 enum)·012(관리자 GitHub ID 허용 목록), `DELETE /api/me`(사용자 행 `FOR UPDATE` → 모듈 참여자 → 세션 삭제 → 익명화를 한 트랜잭션, 커밋 뒤 GitHub 설치 삭제), push 처리의 `FOR KEY SHARE` 확인, `github.retention`(payload 14일, 삭제된 설치 30일), 관리자 `/admin/**` 넷(수신함 다시 처리, 다시 판정, 확인 대기 다시 분석, 알림 조회), 마이그레이션 없음. 사람이 정함: 2026-11-29 계획 단계 세션 선택지 넷(모두 Recommended: auth 참여자 인터페이스, GitHub ID 허용 목록, 혼자 남은 방장 스펙대로 거절 + 제안, 브랜치 이름). 빌드 통과(976개). PR: #39

## 2026-11-28 S14 스펙 변경 제안 반영 (docs PR, 단계 진행 아님)
- 요약: PR #37 스펙 변경 제안 1~14와 결정 제안서 010 반영(architecture 4.2·충돌 2번, pseudocode, 5.8·5.9·5.10, R15, data-model 디스코드 채널, api.md 4.4 채널·공유 카드, 9.6·9.7, glossary, T18, 단계 목록 H-10, S16 만들 것). 사람이 정함: 2026-11-28 세션 선택지(반영 범위 네 묶음, 설정 조회 "표에 P1으로, S16에서 만듦")와 PR 열린 질문 4개(모두 Recommended: 만료 둘 다 24시간, 24시간+ 표기 유지, 이스케이프 스펙에 적음, 조회 GET 빈 상태. 코드 PR 없음, PR #36 열린 질문 3도 닫음). 병합은 지시에 따라 에이전트가 함. PR: #38

## 2026-11-28 S14 디스코드·결과 알림·공유 카드 (세션 1/1)
- 요약: 결정 제안서 010(DAILY_RESULT = 같은 트랜잭션 리스너), V12(`study_channels`, 알림 종류·채널 CHECK), 디스코드 채널 `PUT`·테스트 게시(공식 주소만, AES-256-GCM, 404·401·403이면 끄고 방장 `DISCORD_DISABLED`), 결과 알림(꺼진 채널이면 방장 웹 푸시), 공유 카드(지금 탈퇴한 멤버 뺌). 사람이 정함: 2026-11-28 계획 단계 세션 선택지와 PR 열린 질문 7개(모두 Recommended). 빌드 통과(930개). PR: #37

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
