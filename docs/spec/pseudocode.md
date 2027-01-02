# 의사코드

> 스펙 문서예요. 사람이 정한 내용만 담아요. 에이전트는 사람이 정한 결정을 `docs/` 브랜치의 문서 전용 PR로 반영하고, 그 밖에 바꿀 게 있으면 PR의 '스펙 변경 제안'에 적어요 (`docs/workflow.md` 4장).
>
> - 설계 의도를 보여 주는 의사코드예요. 그대로 옮기지 말고, 부딪히면 규칙(`domain-rules.md`)과 모듈 의존 규칙(`architecture.md` 4.2)을 우선해요.
> - 판정 결과 알림(`DAILY_RESULT`)은 judgment가 부르지 않아요. study가 진행 지점을 올리는 트랜잭션에서 이벤트를 발행하고 notification이 같은 트랜잭션에서 행을 넣어요 (사람이 정함 2026-11-28, 결정 제안서 010, `architecture.md` '알려진 충돌과 빈 곳' 2번 다룸).

## 스터디 일 배정과 풀이 기록 (R4, R5)

```
planStudyDay(study, user, t):                      -- 잠그기 전: 바뀌지 않는 조건만 본다
    cal = RuleVersionCalendar(study)               -- 규칙 버전에 걸친 달력 (common.time)
    N = cal.studyDayOf(t)
    prev = N - 1
    if cal.isInGrace(t)                            -- startOf(N) + rule(N).grace
       and cal.isJudgeTarget(user, prev)           -- 가입·기수. 가입일은 배정에 쓰는 멤버십 (recordSolve는 인정 시각의 것, 5.5 '배정 대상')
       and not isRestDay(rule(prev), prev):
        return plan(N, candidate = prev)
    return plan(N, candidate = none)

assignStudyDay(plan, md, receivedAt):              -- 잠근 뒤: md는 잠근 후보 전날 행
    if plan.candidate is none: return plan.N
    if md.judgedAt > receivedAt:                   -- P2 늦게 처리된 풀이: 받은 뒤 판정된 전날은 실패일 때만 (R4)
        return md.result == FAIL ? plan.candidate : plan.N
    if md.result is null
       and md.exemptionUsedAt is null
       and md.solvedCount < rule(plan.candidate).dailyGoal:
        return plan.candidate
    return plan.N

recordSolve(user, problem, receivedAt, source):    -- push·누락 복구. 수동 인증은 이 길을 쓰지 않고 그 스터디의 고른 날에만 센다 (R7)
    solve = insert solve_records(...) on conflict do nothing
    if solve was duplicate: return
    plans = [planStudyDay(study, user, receivedAt) for study in activeStudiesAt(user, receivedAt)]   -- 인정 시각에 멤버였던(joined_at <= t, left_at이 없거나 t < left_at) 활성 스터디와 방장의 예약으로 닫힌 스터디. 계정 삭제로 닫힌 스터디는 빠짐. P3 이어가기에서 그만한 스터디는 마지막 날의 유예가 끝날 때까지 들어감 (R4·R14, 5.5 '배정 대상')
    rows = 모든 plan의 (후보 전날, N) 행, (스터디 일, 스터디 ID) 순서로 정렬               -- 결정 제안서 007. 닫히는 날 뒤의 N 행은 뺌 (P2)
    for row in rows:                               -- 한 트랜잭션(풀이들의 인정 시각이 같음), 전날로 배정해도 N 행을 잠금
        locked[row] = lockMemberDay(row.study, user, row.day)   -- INSERT ON CONFLICT DO NOTHING + SELECT FOR UPDATE
    for plan in plans:
        md = plan.candidate ? locked[(plan.study, plan.candidate)] : none
        day = assignStudyDay(plan, md, receivedAt)
        if plan.study.closingDay is not null and day > plan.study.closingDay:
            continue                               -- P2 닫히는 날 뒤의 풀이는 이 스터디에서 세지 않음 (R4 '닫힌 스터디'). P3 이어가기에서 그만한 스터디는 마지막 날 뒤의 풀이도 같음 (R14)
        target = locked[(plan.study, day)]
        correcting = target.judgedAt > receivedAt  -- P2 늦게 처리된 풀이: 배정한 날이 받은 뒤 판정됨 (R4). 판정하지 않는 날은 거짓이라 확정 기수여도 셈
        if correcting
           and (seasonOf(plan.study, day).status == CLOSED                 -- 잠그기 전에 읽은 기수 상태
                or lockSeasonForShare(plan.study, day).status == CLOSED):  -- 멤버 일을 모두 잠근 뒤 기수 행 FOR SHARE로 다시 봄 (5.5 '잠금 순서')
            continue                               -- 정산이 확정된 기수의 판정은 고치지 않고, 이 스터디에서는 세지 않음 (R4)
        if insert study_day_solves(plan.study, user, day, problem) on conflict do nothing:
            member_days.solvedCount = count(study_day_solves where study, user, day)
            if correcting:
                rejudge(target)                    -- judgment가 구현한 LateSolveRejudgment, 같은 트랜잭션 (결정 015). 이미 SUCCESS면 그대로 둠 (R4). 아니면 R9로 다시 판정해 결과가 바뀌면 result_source = LATE_SOLVE, judged_at 그대로, version + 1
```

`assignStudyDay`의 늦은 풀이 줄과 `recordSolve`의 정정 경로는 S18 PR #101 구현(`StudyDayAssigner`, `AssignmentPlan#decide`)대로예요 (R4 '늦게 처리된 풀이' 사람이 정함 2026-12-17·18·20, 의사코드 반영은 사람이 정함 2026-12-20 PR #102 CodeRabbit 리뷰 뒤 세션 선택지 "Add it here").

## push 웹훅 처리 (5.3)

```
onGithubWebhook(rawBody, headers):
    if not verifyGithub(rawBody, headers["X-Hub-Signature-256"]): return 401
    event = headers["X-GitHub-Event"]
    if event not in {push, installation, installation_repositories, ping}: return 204
    inbox = insert webhook_inbox(GITHUB, headers["X-GitHub-Delivery"], rawBody, now)
            on conflict do nothing                   -- 별도 트랜잭션으로 먼저 커밋
    if inbox was duplicate: return 200
    try:
        process(inbox)                               -- P1: 같은 요청 안, 새 트랜잭션
        inbox.status = PROCESSED (또는 IGNORED)
    catch e:
        inbox.status = FAILED, inbox.lastError = 예외 종류(e)  -- 메시지는 로그에만 (개인정보가 들어갈 수 있음)
    if event == ping: return 200                     -- 5.3 응답 코드 표. ping도 수신함에는 남김
    return 202

processPush(inbox):
    p = parse(inbox.payload)
    if p.deleted: return IGNORED
    repo = activeLinkedRepo(p.repository.id) ?: return IGNORED
    if p.ref != "refs/heads/" + repo.defaultBranch: return IGNORED   -- 연결 레포를 찾은 뒤 그 레포의 기본 브랜치와 비교
    for c in p.commits:                               -- 풀이와 확인 대기를 합쳐 5,000개를 남기면 멈춤 (5.3 '주의할 것')
        parsed = parser.parse(c.message, c.added + c.modified)
        if parsed.problems is empty:                  -- 확인 대기는 커밋마다 하나 (5.4)
            path = first(parsed.unidentifiedPaths where inPrefix(path, repo.pathPrefix))   -- 접두사가 비면 레포 전체
            if path: insert solve_records(repo.user, PENDING_IDENTIFICATION, c.sha, raw_path = path,
                                          received_at = inbox.receivedAt) on conflict do nothing
            continue
        for problem in parsed.problems:
            recordSolve(repo.user, problem, inbox.receivedAt, GITHUB)   -- 인정 시각 = 수신 시각
```

## 판정 배치 (R9, R10)

```
every 5 minutes with ShedLock:
  for study in studiesToJudge:                       -- ACTIVE와, P2 예약으로 닫혔고 SETTLING 기수가 남은 스터디 (5.10 처리 순서 5)
    startSeasons(study)       -- 예정이면서 시작일이 된 기수는 ACTIVE, 마지막 기수 행이 시작했으면 다음 기수 행(SCHEDULED)을 만듦 (5.13)
                              -- 마지막 행의 시작일이 오늘보다 뒤가 될 때까지 되풀이. 길이는 그 시작일의 규칙, 끝 날짜는 StudyCalendar.seasonEndDay
                              -- 정산 중이 된 뒤 72시간이 지난 기수는 CLOSED (R13)
                              -- P2 닫기를 예약했으면 다음 기수 행을 만들지 않고, 예약으로 닫혔으면 정산 확정만 함 (R14)
                              -- 스터디 행 잠금, 판정과 따로 짧은 트랜잭션 (결정 제안서 006)
    day = study.lastJudgedDay + 1                    -- 아직 판정한 날이 없으면 1기 시작일. P2 그 전에 닫기를 예약했으면 닫히는 날
    while study.status == ACTIVE and cal.judgeAt(day) <= now:   -- 기준 시각 + 유예 + 10분
        for member in judgeTargets(study, day):
            transaction:
                md = lockMemberDay(study, member, day)
                if md.result is not null: continue  -- 다시 돌려도 안전
                rule = study.ruleAt(day)
                if isRestDay(rule, day):              md.result = EXEMPT_REST
                elif md.solvedCount >= rule.dailyGoal: md.result = SUCCESS   -- 면제권은 반환 처리
                elif md.exemptionUsedAt is not null:  md.result = EXEMPT_TICKET
                else:
                    md.result = FAIL
                    if rule.penaltyType != NONE:      -- P2부터
                        insert ledger(CHARGE, rule.fineAmount, key = "JUDGE:" + md.id)
                md.judgedAt = now
        if any member failed: stop this study         -- 다음 실행이 그날부터 (5.10 처리 순서 3)
        transaction:                                  -- 하루치가 모두 끝난 뒤 (study.markJudged)
            owner = study.owner
            if not holdActive(owner): stop            -- 결과 알림을 받을 수 있는 방장의 사용자 행을 스터디 행보다 먼저 (결정 제안서 011)
                                                      -- 혼자 남은 방장이 계정을 삭제했으면 그날을 지나가지 않음 (R14 예외)
            if not advance(study.lastJudgedDay = day, study.owner == owner): stop
                                                      -- 이미 그날 뒤면(두 실행이 겹침) 발행하지 않음. 그사이 방장이 바뀌었으면 다음 실행이 새 방장으로 다시 함
            if day가 진행 기수의 마지막 날: season.status = SETTLING      -- R13
            if day == study.closingDay: study.status = CLOSED           -- P2 닫기 예약 (R14, 결정 제안서 018)
            publish StudyDayJudged(study, day)        -- 결과 알림은 같은 트랜잭션 (결정 제안서 010)
        -- 이 트랜잭션이 실패하면(결과 알림 행 넣기 실패 포함) 진행 지점도 그대로예요.
        -- 오류로 세고 이 스터디만 멈춰요. 다른 스터디는 계속 판정하고, 다음 실행이 그날부터 다시 해요.
        day = day + 1

on StudyDayJudged(study, day):                        -- notification 리스너, 위 트랜잭션 안
    if now >= cal.startOf(day + 2): return            -- 다음 스터디 일까지 지난 날(오래 꺼졌다 따라잡음)은 만들지 않음
    if no SUCCESS, FAIL, EXEMPT_TICKET result on (study, day): return   -- 쉬는 날, 판정 대상 없음
    expiresAt = cal.startOf(day + 2)                  -- 판정한 날 다음 스터디 일 끝
    if study.discordEnabled:
        insert notifications(DAILY_RESULT, DISCORD, study, day, expiresAt) on conflict do nothing
    else:                                             -- 혼자 쓰기도 여기 (디스코드 없음, R15)
        insert notifications(DAILY_RESULT, WEB_PUSH, owner, day, expiresAt) on conflict do nothing
    -- payload는 숫자만 (예: "11/20 결과: 성공 1명 · 실패 2명"). 디스코드 임베드의 이름은 발송할 때 만듦
```

## 마감 전 알림 (5.8)

```
every minute with ShedLock:                          -- 생성
  for study in activeStudies:
    day = cal.studyDayOf(now)                       -- 지금 시각의 스터디 일이라 now < cal.startOf(day + 1)이 늘 참:
                                                    -- 마감이 지난 날은 따로 막지 않아도 만들지 않음
    if study.lastRemindedDay == day: continue
    if now < cal.reminderAt(day): continue
    transaction:
        for m in judgeTargets(study, day)
                 where not rest day and exemption not used and solvedCount < goal
                   and m has not left the study now      -- 그날 다시 가입했으면 대상 (사람이 정함, 2026-11-27 S13)
            insert notifications(REMINDER, m, day, expiresAt = cal.startOf(day + 1)) on conflict do nothing
        if any targets:
            if study.mode != SOLO:                    -- 혼자 쓰기는 공유 유도 없음 (R15)
                insert notifications(SHARE_PROMPT, owner, day) on conflict do nothing
            if study.discordEnabled: insert notifications(DISCORD_STATUS, study, day, expiresAt = cal.startOf(day + 1)) on conflict do nothing
        study.lastRemindedDay = day

every minute with ShedLock:                          -- 두 번째 알림 생성 (P3, 결정 제안서 021)
  for study in activeStudies where 두 번째 알림을 켠 멤버가 있음:
    day = cal.studyDayOf(now)
    if study.lastRemindedDay != day: continue         -- 그날 첫 알림을 만든 뒤에만
    transaction:
        for m in (위 첫 알림과 같은 대상) where m이 두 번째 알림을 켬:
            at = cal.startOf(day + 1) - m.secondReminderMinutes
            if at <= cal.reminderAt(day) or now < at: continue         -- 첫 알림보다 늦을 때만
            first = notifications(REMINDER, m, day)                    -- 없을 수 있음 (첫 알림 때는 남지 않았던 멤버)
            if first.status in (PENDING, SENDING, EXPIRED): continue   -- 첫 알림이 대신함. 만료됐으면 두 번째도 같은 마감이라 보내지 못함
            if first.status == SENT and first.sentAt >= at: continue   -- 두 번째 시각이 되고 나서야 나갔음
            insert notifications(REMINDER, m, day, key = first의 키 + ":second", expiresAt = cal.startOf(day + 1)) on conflict do nothing

every 5 seconds:                                      -- 발송
    rows = select from notifications
           where status = PENDING and nextAttemptAt <= now
           order by (type is REMINDER first), id limit 100 for update skip locked   -- 마감 전 알림 먼저 (5.8)
    for n in rows:
        n.status = SENDING, n.lockedUntil = now + 2m  -- 먼저 커밋
        if now >= n.expiresAt:            n.status = EXPIRED; continue
        if n has a user and now is in n.user's quiet hours:       -- P3. n.study의 시간대로 셈. 설정을 저장하는 중이면 기다렸다가 그 뒤의 시각으로 방해 금지와 만료를 봄
            n.status = PENDING, n.nextAttemptAt = n.heldUntil = 방해 금지가 끝나는 시각; continue   -- 시도 횟수는 그대로
        if n.channel is DISCORD and not n.study.discordEnabled:   -- 해제했거나 404·401·403으로 꺼짐 (S14)
            if n is DAILY_RESULT:                     -- 결과는 방장 웹 푸시로 대신 (사람이 정함 2026-11-28)
                insert notifications(DAILY_RESULT, WEB_PUSH, owner, n.day, key = n.key + ":owner",
                                     expiresAt = n.expiresAt) on conflict do nothing
            n.status = SKIPPED; continue
        if n is REMINDER and (solved or exempted or left the study): n.status = SKIPPED; continue
        if n is the second REMINDER and n.user turned it off: n.status = SKIPPED; continue            -- P3
        if n is RULE_CHANGED and a newer RULE_CHANGED exists for (n.study, n.user): n.status = SKIPPED; continue
        if n has a user and n.user is no longer a member of n.study: n.status = SKIPPED; continue
        r = send(n)                               -- 웹 푸시는 받는 사람의 구독(기기)마다 보내고 모아서 정함 (5.8 '기기 여럿')
        201       → SENT                          -- 한 기기라도 받음
        404, 410  → delete subscription, FAILED   -- 그 기기의 구독만 지움. 다른 기기가 받았거나 재시도면 그쪽을 따름
        429, 5xx  → PENDING, nextAttemptAt = backoff(n.attempts++)   -- Retry-After 또는 30초 × 2^(시도 횟수 − 1), 최대 30분 (5.8)
        -- 디스코드 행 (S14): 임베드는 이때 DB에서 만들고 allowed_mentions는 비움
        --   2xx → SENT
        --   404·401·403 → 리비전이 같을 때 웹훅을 끄고 방장에게 DISCORD_DISABLED, FAILED.
        --                 DAILY_RESULT면 위처럼 방장 웹 푸시로 대신
        --   429 → PENDING, nextAttemptAt = Retry-After 헤더(없으면 본문 retry_after)
        --   5xx·연결 실패 → PENDING, 백오프 / 그 밖 4xx → FAILED (끄지 않음, 마지막 오류만)
    -- 별도 정리: SENDING인데 lockedUntil이 지난 행은 PENDING으로 되돌림
```

(`studies.last_reminded_day`는 판정 배치의 `last_judged_day`와 같은 역할의 진행 지점이에요.)

## 면제권 사용 (R8)

```
useExemption(study, user, day):
    require day == cal.studyDayOf(now) and not restDay(day)   -- 그날에만 (OD-09). 오늘이면 기준 시각 전이다
    require study.closingDay is null or day <= study.closingDay   -- P2 닫힌 스터디면 409. 취소도 같다 (R8)
    transaction:
        lock memberships(study, user)                  -- 이 사용자의 면제권 계산을 한 줄로 세움
        md = lockMemberDay(study, user, day)
        if md.exemptionUsedAt is not null: return       -- 같은 날 두 번은 한 번만 (S11, api.md 4.4 면제권)
        require md.solvedCount < goal
        used = count member_days in current season
               where exemption_used_at is not null and result is distinct from SUCCESS
        require used < rule.exemptionsPerSeason
        md.exemptionUsedAt = now
```

## 이의 결정 (R11, P2)

```
decideAppeal(appeal, accept):
    transaction:
        md = member_days by appeal (version 포함)
        if accept and appeal.type == JUDGMENT and md.result == FAIL:
            md.result = SUCCESS, md.resultSource = APPEAL
            if 되돌릴 CHARGE가 있음:                      -- 벌금 방식 '없음'이나 백필 전이면 없음 (R10)
                insert ledger(REVERSAL, chargedAmount(md), key = "APPEAL:" + appeal.id)
        if accept and appeal.type == SELF_REPORT_OBJECTION and report.status == ACCEPTED:   -- 본인이 이미 철회했으면 바꿀 것이 없음 (R11)
            report.status = REJECTED
            replaced = 같은 문제의 GitHub 풀이가 대신 셈 (R7)
            md.solvedCount 다시 계산
            if md.result == SUCCESS and not replaced and md.solvedCount < goal:
                md.result = 면제권을 쓴 날 ? EXEMPT_TICKET : FAIL, md.resultSource = APPEAL
                if md.result == FAIL and 그날 규칙의 벌금 방식 != NONE:
                    insert ledger(CHARGE, fine, key = "APPEAL:" + appeal.id)
        appeal.status = accept ? ACCEPTED : REJECTED
    -- version 충돌이면 예외 → 409 → 다시 시도
```

## 서명 검증 (Java)

```java
// GitHub: X-Hub-Signature-256 = "sha256=" + HMAC-SHA256(secret, 원본 바이트)
boolean verifyGithub(byte[] body, String header, byte[] secret) throws GeneralSecurityException {
    if (header == null || !header.startsWith("sha256=")) return false;
    Mac mac = Mac.getInstance("HmacSHA256");
    mac.init(new SecretKeySpec(secret, "HmacSHA256"));
    byte[] expected = mac.doFinal(body);
    byte[] actual;
    try {
        actual = HexFormat.of().parseHex(header.substring("sha256=".length()));
    } catch (IllegalArgumentException e) {
        return false;                                  // 16진수가 아니면 거절
    }
    return MessageDigest.isEqual(expected, actual);    // 상수 시간 비교
}

// 디스코드: 공개키(hex 32바이트)를 X.509 형식으로 감싸야 JDK가 읽을 수 있음
static final byte[] ED25519_X509_PREFIX = HexFormat.of().parseHex("302a300506032b6570032100");

PublicKey discordPublicKey(String hex) throws GeneralSecurityException {
    byte[] raw = HexFormat.of().parseHex(hex);
    byte[] encoded = new byte[ED25519_X509_PREFIX.length + raw.length];
    System.arraycopy(ED25519_X509_PREFIX, 0, encoded, 0, ED25519_X509_PREFIX.length);
    System.arraycopy(raw, 0, encoded, ED25519_X509_PREFIX.length, raw.length);
    return KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(encoded));
}

boolean verifyDiscord(PublicKey key, String signatureHex, String timestamp, byte[] body)
        throws GeneralSecurityException {
    Signature sig = Signature.getInstance("Ed25519");
    sig.initVerify(key);
    sig.update(timestamp.getBytes(StandardCharsets.UTF_8));  // 타임스탬프 + 원본 바이트 순서
    sig.update(body);
    return sig.verify(HexFormat.of().parseHex(signatureHex));
}
```
