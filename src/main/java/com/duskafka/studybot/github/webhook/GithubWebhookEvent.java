package com.duskafka.studybot.github.webhook;

import java.time.Instant;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * 처리기에 넘기는 웹훅 하나. 서명을 확인했고 수신함에 남긴 뒤다.
 *
 * @param inboxId 수신함 행 ID
 * @param deliveryId {@code X-GitHub-Delivery}. GitHub가 전달마다 붙이는 GUID다 (재전송이면 같은 값, S19)
 * @param event 이벤트 종류
 * @param payload 본문 JSON. 처리기가 자기 레코드로 바꿔 쓴다 (예: {@code JsonMapper#treeToValue})
 * @param receivedAt 서버가 받은 시각 = 수신함의 {@code received_at}
 * @param recognizedAt push의 풀이 인정 시각. 보통 {@code receivedAt}이다 (D5, 5.3 'push 처리 순서' 6). 누락 복구가 재전송을 요청해 받은
 * 전달이면 전달 목록에 남은 원래 전달 시각이다 (R3, S19 만들 것 2)
 * @param recovered 누락 복구가 재전송을 요청해 받은 전달인지. 그 풀이의 출처는 {@code RECOVERY}다 (R3)
 * @param supplement 처리기의 트랜잭션 밖 준비({@link GithubEventHandler#prepare})가 붙인 값. 없으면 {@code null}이다 (push: compare로
 * 받은 커밋 목록, S19 만들 것 4)
 */
public record GithubWebhookEvent(long inboxId, String deliveryId, GithubEvent event, JsonNode payload,
		Instant receivedAt, Instant recognizedAt, boolean recovered, @Nullable JsonNode supplement) {

	public GithubWebhookEvent {
		Objects.requireNonNull(deliveryId, "deliveryId");
		Objects.requireNonNull(event, "event");
		Objects.requireNonNull(payload, "payload");
		Objects.requireNonNull(receivedAt, "receivedAt");
		Objects.requireNonNull(recognizedAt, "recognizedAt");
	}

	/** 받은 시각으로 인정하는 보통 전달. */
	public GithubWebhookEvent(long inboxId, String deliveryId, GithubEvent event, JsonNode payload, Instant receivedAt) {
		this(inboxId, deliveryId, event, payload, receivedAt, receivedAt, false, null);
	}

	/** 누락 복구가 재전송을 요청해 받은 전달로 본다: 원래 전달 시각으로 인정하고 출처는 {@code RECOVERY}다 (R3). */
	public GithubWebhookEvent recoveredFrom(Instant originalDeliveredAt) {
		return new GithubWebhookEvent(inboxId, deliveryId, event, payload, receivedAt, originalDeliveredAt, true,
				supplement);
	}

	/** 트랜잭션 밖 준비가 붙인 값을 단다. */
	public GithubWebhookEvent withSupplement(@Nullable JsonNode newSupplement) {
		return new GithubWebhookEvent(inboxId, deliveryId, event, payload, receivedAt, recognizedAt, recovered,
				newSupplement);
	}

}
