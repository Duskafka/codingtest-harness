package com.duskafka.studybot.github.admin;

import com.duskafka.studybot.auth.LoginUser;
import com.duskafka.studybot.github.inbox.InboxProcessor;
import com.duskafka.studybot.github.inbox.InboxProcessor.ReprocessOutcome;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 관리자 도구: 수신함 행 다시 처리 (S15 만들 것 5, S18 만들 것 5, 5.17 'inbox 행 다시 처리 (FAILED, DEAD)'). 관리자 판별은 보안 설정이 한다
 * (결정 제안서 012). 같은 요청 안에서 처리한다 (사람이 정함 2026-12-18 S18 세션 "같은 요청에서 처리").
 */
@Slf4j
@RestController
@RequiredArgsConstructor
class AdminWebhookInboxController {

	private final InboxProcessor processor;

	/**
	 * 실패한({@code FAILED})·더 시도하지 않는({@code DEAD}) 행을 같은 처리기로 다시 처리한다. 200과 처리 뒤 상태({@code PROCESSED}·
	 * {@code IGNORED}, 또 실패하면 FAILED 행은 {@code FAILED}(시도 한도면 {@code DEAD}), DEAD 행은 {@code DEAD})를 돌려준다. 없는 행은
	 * 404, FAILED·DEAD가 아니면 409 {@code INBOX_NOT_FAILED}, 원본을 지운 행은 409 {@code INBOX_PAYLOAD_PURGED}다.
	 */
	@PostMapping("/admin/webhook-inbox/{inboxId}/reprocess")
	ReprocessResponse reprocess(@PathVariable long inboxId, @AuthenticationPrincipal LoginUser admin) {
		log.info("관리자가 수신함 행을 다시 처리해요: admin={}, inbox={}", admin.userId(), inboxId);
		ReprocessOutcome outcome = this.processor.reprocess(inboxId);
		return new ReprocessResponse(outcome.inboxId(), outcome.status().name(), outcome.attempts(), outcome.lastError());
	}

	/**
	 * @param status 처리 뒤 수신함 상태
	 * @param attempts 처리한 횟수 (처음 처리 포함)
	 * @param lastError 마지막 실패의 예외 종류 (S06 '예외 종류만'). 성공하면 {@code null}
	 */
	record ReprocessResponse(long inboxId, String status, int attempts, @Nullable String lastError) {
	}

}
