package com.duskafka.studybot.github.api;

import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * 앱 웹훅 전달 목록의 한 쪽 (S19).
 *
 * @param deliveries 이 쪽의 전달. GitHub가 준 순서(최신부터) 그대로
 * @param nextCursor 다음 쪽의 {@code cursor}. {@code Link} 헤더에 {@code rel="next"}가 없으면 {@code null}(마지막 쪽)
 */
public record WebhookDeliveryPage(List<WebhookDelivery> deliveries, @Nullable String nextCursor) {

	public WebhookDeliveryPage {
		deliveries = List.copyOf(deliveries);
	}

}
