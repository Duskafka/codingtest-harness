package com.duskafka.studybot.common.inbox;

import java.time.Instant;
import tools.jackson.databind.JsonNode;

/**
 * 처리기에 넘기는 수신함의 웹훅 하나 ({@link InboxHandler}).
 *
 * @param inboxId 수신함 행 ID
 * @param deliveryId 보낸 곳이 준 전달 ID
 * @param eventType 이벤트 이름
 * @param payload 받을 때 남긴 JSON
 * @param receivedAt 처음 받은 시각. 다시 시도해도 바뀌지 않는다
 */
public record InboxDelivery(long inboxId, String deliveryId, String eventType, JsonNode payload, Instant receivedAt) {
}
