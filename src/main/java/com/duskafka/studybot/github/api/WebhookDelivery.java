package com.duskafka.studybot.github.api;

import java.time.Instant;
import java.util.Objects;

/**
 * 앱 웹훅 전달 목록의 한 항목 ({@code GET /app/hook/deliveries}, S19). GitHub 문서의 필드 중 복구 작업이 쓰는 것만 담는다.
 *
 * @param id 전달 ID (숫자). 재전송 요청({@code POST /app/hook/deliveries/{id}/attempts})에 쓴다
 * @param guid 전달 GUID. 웹훅의 {@code X-GitHub-Delivery}이고 수신함의 {@code delivery_id}다. 재전송해도 같다
 * @param deliveredAt GitHub가 전달한 시각
 * @param redelivery 재전송한 전달인지
 * @param status 결과 문장. 성공이면 {@value #OK}다
 * @param statusCode 우리가 돌려준 HTTP 상태 코드 (닿지 못했으면 0일 수 있음)
 * @param event 이벤트 이름 (예: {@code push})
 * @see <a href="https://docs.github.com/en/rest/apps/webhooks#list-deliveries-for-an-app-webhook">GitHub 문서</a>
 */
public record WebhookDelivery(long id, String guid, Instant deliveredAt, boolean redelivery, String status,
		int statusCode, String event) {

	/** 성공한 전달의 {@code status}. GitHub 문서는 이 값이 아닌 전달을 실패로 본다 ("a status value that is not OK"). */
	public static final String OK = "OK";

	public WebhookDelivery {
		Objects.requireNonNull(guid, "guid");
		Objects.requireNonNull(deliveredAt, "deliveredAt");
		Objects.requireNonNull(status, "status");
		Objects.requireNonNull(event, "event");
	}

	public boolean succeeded() {
		return OK.equals(this.status);
	}

}
