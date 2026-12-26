# 024. 연결한 레포에 다른 사람이 올린 push를 누구의 풀이로 볼까

| 항목 | 내용 |
|---|---|
| 상태 | 확정 |
| 관련 | S08, S18, R3, R5, R7, R11, 5.2, 5.3, 5.4, 보안 점검 목록 4-5 (`docs/ops/security-inspection.md`, PR #145) |
| 제안 | 에이전트, 보안 점검 2번 묶음 뒤 세션 |
| 날짜 | 제안 2026-12-26 / 결정 2026-12-26 |

<!-- 여기부터 '검증 방법'까지 에이전트가 써요 -->

## 배경

push 웹훅이 오면 레포 번호로 연결을 찾고, 그 레포를 연결한 사람의 풀이로 기록해요 (5.3 'push 처리 순서'). 누가 올렸는지와 커밋 작성자가 누구인지는 보지 않아요. 올린 사람을 가릴지 말지를 적은 곳은 없었어요. 그래서 여럿이 쓰는 레포를 연결하면 다른 사람이 올린 풀이도 연결한 사람의 것이 돼요.

이것을 막을지, 그대로 둘지 정해야 해요. 정할 때 함께 본 사실이에요.

- **연결할 수 있는 레포는 본인 계정의 레포뿐이에요.** App을 설치한 계정과 설치한 사람이 같을 때만 연결해요 (5.2 처리 순서 1). 다른 사람이 여기에 push하려면 레포 주인이 협력자로 초대해야 해요.
- **커밋 작성자는 올리는 사람이 자기 컴퓨터에서 정하는 값이에요.** 다른 사람의 이름과 이메일도 적을 수 있어요.
- **`sender`는 GitHub가 채우는 값이지만, 늘 올린 사람을 가리킨다고 보장하지는 않아요.** GitHub 문서가 그렇게 여기지 말라고 적어요.
- **스터디는 서로 아는 사람끼리 해요.** 다른 사람의 풀이 파일을 자기 레포에 올리는 것은 어떤 검사로도 알 수 없어요. 이런 문제는 기록이 멤버 모두에게 보이는 것과 대화로 풀어요.

## 선택지

| 선택지 | 장점 | 단점 | 되돌리는 비용 |
|---|---|---|---|
| A. 그대로: 연결한 레포의 기본 브랜치에 올라온 push는 누가 올렸든 연결한 사람의 풀이 | 규칙이 하나라 알기 쉬움. 다른 계정이나 자동화 도구로 올려도 빠지지 않음 | 여럿이 쓰는 레포를 연결하면 다른 사람의 풀이도 셈 | 낮음 |
| B. 커밋 작성자가 연결한 사람일 때만 | 여럿이 쓰는 레포에서 자기 것만 셈 | 누구나 바꿀 수 있는 값이라 막지 못함. 이메일을 GitHub에 등록하지 않은 사람의 정상 풀이가 빠짐 | 낮음. 그사이 빠진 풀이는 되살리기 어려움 (원본은 14일) |
| C. `sender`가 연결한 사람일 때만 | 다른 사람이 자기 계정으로 올린 push를 걸러 냄 | 계정을 둘 쓰거나 GitHub Actions 같은 도구로 올리는 사람의 정상 풀이가 까닭 없이 빠짐. 받아서 직접 올리면 그대로 셈 | B와 같음 |
| D. 세되 '다른 사람이 올림'이라고 표시 | 막지 않으면서 멤버가 알 수 있음 | `sender`를 새로 저장하고 화면에 보여 줘야 함. 표시된 사람이 해명해야 하는 일이 생김. 수요가 확인되지 않음 | 중간 (컬럼과 화면) |

## 추천과 이유

**A.** 막는 효과보다 정상 풀이가 빠지는 손해가 커요. 이 서비스의 약속은 '평소처럼 커밋하면 저절로 인증된다'인데, B와 C는 까닭을 알기 어려운 누락을 만들어요. 막으려는 일은 B와 C를 써도 파일을 직접 올리면 그대로 할 수 있어요.

여럿이 쓰는 레포를 연결하는 사람이 실제로 많아지면 D부터 다시 봐요.

## 근거

- [GitHub Docs: Permission levels for a personal account repository](https://docs.github.com/en/account-and-profile/setting-up-and-managing-your-personal-account-on-github/managing-user-account-settings/permission-levels-for-a-personal-account-repository): 개인 계정의 레포에는 주인과 협력자만 있고, 협력자는 push할 수 있어요. 협력자 초대는 주인의 권한이에요.
- [GitHub Docs: Setting your commit email address](https://docs.github.com/en/account-and-profile/setting-up-and-managing-your-personal-account-on-github/managing-email-preferences/setting-your-commit-email-address): 커밋의 이메일은 컴퓨터의 `git config`에서 정해요. GitHub는 그 이메일로 커밋과 계정을 잇기 때문에, 등록하지 않은 이메일이면 이어지지 않아요.
- [GitHub Docs: Webhook events and payloads](https://docs.github.com/en/webhooks/webhook-events-and-payloads): `sender`는 이벤트를 일으킨 사용자이지만 "Don't assume `sender` always identifies the person who caused an event, and account for the `ghost` user in any security or business logic that relies on it." 이벤트가 사용자와 이어지지 않으면 `ghost`라는 자리만 채운 계정이 들어가기도 해요.
- 지금 동작은 로컬에 띄운 앱에서 확인했어요 (보안 점검 4-5, 2026-12-26).
- 추측: 백준허브가 올린 push의 `sender`는 확장에 로그인한 본인일 거예요. 실제 전달로 확인하지 않았어요.

## 검증 방법

- 코드는 바꾸지 않아요. 연결한 사람의 풀이로 기록하는 것은 S08의 push 처리 테스트(`PushWebhookIntegrationTest`)가 이미 봐요.
- 운영하면서 여럿이 쓰는 레포 때문에 생긴 이의나 문의가 있는지 봐요.

<!-- 여기부터 사람이 정해요. 사람이 요청하면 에이전트가 받아 적고, '결정' 절 맨 위에 그렇게 표시해요 (docs/workflow.md 3장). 요청이 없으면 에이전트는 비워 둬요 -->

## 결정

> 사람이 정했고 요청에 따라 에이전트가 받아 적었어요 (2026-12-26). 보안 점검 2번 묶음의 결과를 알려 드리며 "추천은 그대로 두고 까닭을 결정 제안서에 남기는 거예요"라고 여쭤봤고, "여덟 가지 모두 추천대로 진행해"라고 하셨어요. 표현을 고칠 부분은 직접 고쳐 주세요.

**A.** 연결한 레포의 기본 브랜치에 올라온 push는 누가 올렸든 연결한 사람의 풀이로 봐요. 커밋 작성자와 `sender`는 보지 않아요.

## 검토 메모

(사람이 따로 말하지 않아 비워 둬요.)
