# S22. 이의

> `backlog-p2-p3.md` P2 '이의' 행을 펼친 단계예요 (초안 작업, `docs/workflow.md` 4장).

| 항목 | 내용 |
|---|---|
| 단계 | P2 |
| 선행 | S11, S19, S20 |
| 결정 게이트 | OD-12 (방장 본인 관련 이의의 결정권자, 7일 동안 결정하지 않은 이의의 처리). 정해지기 전에는 그 두 부분을 만들지 않아요 (범위는 아래 '판단 기록') |
| 사람 할 일 | 없음 |
| T번호 | T22, T19 |

## 목표

잘못된 판정을 공정하게 바로잡고, 그 과정이 기록으로 남게 한다. 정정은 멤버 일 결과와 원장에 함께, 한 번만 반영된다 (5.12, R11, architecture 6장 ③).

## 읽을 문서

- `docs/spec/processes/5.12-appeal.md` 전체
- `docs/spec/domain-rules.md`: R7 (다른 멤버의 반대), R10, R11, R15, 3.4 상태 다이어그램(멤버 일, 수동 인증, 이의), 3.5 판정 예시의 이의 두 줄, 3.6 Q4
- `docs/spec/pseudocode.md`: '이의 결정'
- `docs/spec/data-model.md`: 4.3 `appeals`·`member_days`·`self_reports`·`penalty_ledger` 행, '멤버 일 테이블'(`result_source`), '수동 인증 테이블'
- `docs/spec/glossary.md`: 이의 (`Appeal`)
- `docs/spec/api.md`: 4.4의 이의 두 줄, 오류 응답 규칙(`STUDY_DAY_JUDGED`의 이의 안내), 4.5 권한 표의 이의 두 줄
- `docs/spec/processes/5.08-deadline-reminder.md`: '알림 종류'의 `APPEAL` 줄
- `docs/spec/processes/5.14-recovery.md`: 대조 (복구 근거)
- `docs/spec/architecture.md`: 4.2 모듈 구조(`appeal --> judgment`, `judgment --> ledger`), 6장 ③
- `docs/spec/testing.md`: T22, 8.1 '동시성'
- `docs/spec/security.md`: 9.7 '남용 방지', 9.8
- `docs/spec/product.md`: 2.6 화면 12 이의함
- `docs/spec/frontend.md`
- `docs/decisions/README.md`: OD-12, D19

## 만들 것

1. **이의 테이블:** `appeals`를 새 마이그레이션으로 만든다. 대상별 `OPEN` 이의는 하나다 (부분 UNIQUE, data-model 4.3).
2. **신청:** `POST /api/studies/{id}/appeals`. 종류는 (a) 본인 판정 정정 요청(`JUDGMENT`), (b) 다른 멤버의 수동 인증 반대(`SELF_REPORT_OBJECTION`)다. 판정 후 3일 안에만 받는다 (수동 인증 반대를 판정 전에도 받을지는 아래 '판단 기록'). 사유와 증거 링크(선택)를 남긴다 (R11, 4.5 권한 표).
3. **결정:** `POST /api/studies/{id}/appeals/{aid}/decision` (방장, 인정 또는 기각). 한 트랜잭션에서 멤버 일 결과를 바꾸고(`version` 확인), 원장을 정정하고, 이의 상태를 바꾼다 (pseudocode '이의 결정').
    - 판정 정정 인정: FAIL → SUCCESS, REVERSAL(그날 CHARGE한 금액, `APPEAL:{appealId}`). 되돌릴 CHARGE가 없으면(벌금 방식 `NONE`) 아래 '판단 기록'
    - 수동 인증 반대 인정: 수동 인증 `REJECTED`, 센 수 다시 계산, 목표 미달이 되면 SUCCESS → FAIL과, 벌금 방식이 있으면 CHARGE(`APPEAL:{appealId}`, R10)
    - `version`이 충돌하면 409로 다시 시도하게 한다. 누가 언제 결정했는지(`decided_by`, `decided_at`)를 남긴다 (5.12)
4. **알림:** 신청하면 방장에게, 결정하면 신청자에게 웹 푸시 (5.8 `APPEAL`, `APPEAL:{id}:{event}`).
5. **복구 근거:** 복구 작업(S19)이 찾은 근거를 이의 화면에 보여 준다 (예: "GitHub 기록상 23:59에 push됨", 5.12 만들 것).
6. **화면 12 이의함:** 신청(오늘 현황·그날 상세·`STUDY_DAY_JUDGED` 안내에서 들어옴)과 방장의 결정. `frontend/openapi.json` 갱신.

## 만들지 않을 것

- OD-12에 걸린 것: 방장 본인 관련 이의의 결정, 7일 동안 결정하지 않은 이의의 처리(`EXPIRED`) (결정 게이트)
- 이의 신청 요청 수 제한 (S25)
- '승인 필요' 모드의 수동 인증 승인·거부 (알려진 충돌 6번, 맡을 단계 미정)

## 수용 기준

- [ ] T22: 같은 이의를 동시에 두 번 결정하면 정정(멤버 일 결과와 원장)은 한 번이다. 진 쪽은 409다
- [ ] 판정 정정을 인정하면 FAIL이 SUCCESS가 되고, 그날 CHARGE가 있으면 REVERSAL이 같은 금액으로 한 줄 생긴다 (없을 때는 아래 '판단 기록'). 잔액이 원장 합과 같다 (R12)
- [ ] 수동 인증 반대를 인정하면 수동 인증이 `REJECTED`가 되고, 목표 미달이 되면 SUCCESS가 FAIL이 되고, 벌금 방식이 있으면 CHARGE가 생긴다 (3.5 판정 예시, R10)
- [ ] 기각하면 멤버 일과 원장은 그대로다
- [ ] 판정 후 3일이 지났거나 같은 대상에 열린 이의가 있으면 신청이 거절된다 (판정 전 신청은 아래 '판단 기록')
- [ ] 본인 판정이 아닌 판정 정정, 본인 수동 인증에 대한 반대는 거절된다 (4.5 권한 표)
- [ ] 혼자 쓰기 스터디는 이의가 없다 (R15)
- [ ] 방장이 아닌 멤버의 결정은 403이다
- [ ] T19: 다른 스터디의 이의 신청·결정은 404다
- [ ] 신청과 결정에 알림이 한 번씩 만들어진다
- [ ] 화면 12에서 신청 → 방장 결정 흐름을 실제로 눌러 본 기록이 PR에 있다

## 주의할 것

- 이의 결정과 다른 정정이 겹칠 수 있어요. 멤버 일 `version`으로 충돌을 감지해요 (5.12).
- 기수 정산 확정은 정산 중이 된 뒤 72시간이에요(R13). 그 뒤의 정정이 기수 스냅샷(S21)과 어떻게 만나는지 확인해요.
- `result_source`는 CHECK가 없어요. 이의 정정은 `APPEAL`이에요 (pseudocode).

## 판단 기록이 필요한 곳

- 모듈 경계: 방장 확인(`StudyAccess`, study), 수동 인증 `REJECTED`(verification), 알림 행 넣기(notification)로 가는 화살표가 appeal에서 없어요 (architecture 4.2: `appeal --> judgment`만). 정정은 judgment가 맡고 원장은 `judgment --> ledger`로 쓸 수 있지만, 나머지는 결정 제안서나 스펙 변경 제안으로 올려요
- 결정 게이트의 범위: 결정 대장은 OD-12가 'P2 이의' 전체를 막는다고 적었는데, 이 문서는 방장 본인 관련 건과 7일 미결정 처리만 막는다고 좁혔어요. 에이전트의 해석이라 PR '열린 질문'에서 사람이 확인해요. 좁힌다면, OD-12가 정해지기 전에 방장 본인 관련 이의(방장 본인 판정의 정정, 방장의 수동 인증에 대한 반대)가 들어오면 신청을 거절할지, 받아 두고 결정만 막을지도 정해야 해요
- 판정 전 신청: 판정 정정은 정정할 판정이 없어요. 수동 인증 반대는 R7이 '판정 후 3일까지'라고만 적어서 판정 전에 받을지 열려 있어요 (의사코드 '이의 결정'은 판정 전이면 센 수만 다시 세는 흐름이에요). 사람이 정할 일이라 PR '열린 질문'에 올려요
- 벌금 방식이 `NONE`일 때의 정정: R10 첫 줄은 실패의 CHARGE를 '벌금 방식이 있을 때'로 묶었지만, 둘째 줄(판정 정정 → FAIL→SUCCESS는 REVERSAL, SUCCESS→FAIL은 CHARGE)과 의사코드 '이의 결정'에는 조건이 없어요. 첫 줄의 조건을 정정에도 적용해 `NONE`이면 CHARGE를 만들지 않는 쪽으로 읽지만(domain-rules가 먼저, `docs/workflow.md` 4장), R10에 적혀 있지 않은 해석이에요. 되돌릴 CHARGE가 없는 판정 정정(그날 `NONE`이었거나 백필 전), 정정 CHARGE의 금액(그날 규칙의 금액)과 함께 판단 기록 '꼭 봐 주세요'에 남겨요
- '판정 후 3일'의 기준 시각 (`judged_at` + 72시간 / 그날 마감 뒤 3일)
- 판정 정정 요청 대상이 FAIL이 아닐 때(예: 면제), 반대한 수동 인증이 이미 철회됐을 때의 처리
- 이의함 목록 조회 API가 4.4에 없어요 (스펙 변경 제안)
- 혼자 쓰기 스터디·기한 밖·중복 신청의 오류 `code` ('꼭 봐 주세요')
- 계정 삭제 때 이의 기록(사유·증거 링크)을 지울지 익명화할지 (9.8 표에 없음, 스펙 변경 제안)
- 복구 근거: S19에서 판정 전 대조를 넣지 않으면 무엇을 근거로 보여 줄지
