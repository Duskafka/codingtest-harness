package com.duskafka.studybot.github.inbox;

import com.duskafka.studybot.common.inbox.HandlingResult;
import com.duskafka.studybot.common.inbox.InboxDelivery;
import com.duskafka.studybot.common.inbox.InboxHandler;
import com.duskafka.studybot.common.inbox.WebhookSource;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * GitHub가 아닌 소스 → 처리기 (결정 제안서 022). 처리기는 그 소스를 맡은 모듈이 스프링 빈으로 둔다 ({@link InboxHandler}). GitHub 웹훅은
 * 이벤트로 찾는 {@link com.duskafka.studybot.github.webhook.GithubEventHandlers}가 맡는다.
 */
@Component
class InboxHandlers {

	private final Map<WebhookSource, InboxHandler> bySource = new EnumMap<>(WebhookSource.class);

	InboxHandlers(List<InboxHandler> handlers) {
		for (InboxHandler handler : handlers) {
			if (handler.source() == WebhookSource.GITHUB) {
				throw new IllegalStateException("GitHub 웹훅은 이벤트 처리기가 맡아요: " + handler.getClass().getName());
			}
			InboxHandler existing = this.bySource.putIfAbsent(handler.source(), handler);
			if (existing != null) {
				throw new IllegalStateException("소스 %s에 처리기가 둘이에요: %s, %s".formatted(handler.source(),
						existing.getClass().getName(), handler.getClass().getName()));
			}
		}
	}

	/**
	 * 소스에 맞는 처리기로 처리한다. 부르는 쪽 트랜잭션 안에서 돈다.
	 *
	 * @throws IllegalStateException 처리기가 없거나 결과를 돌려주지 않음 (버그)
	 */
	HandlingResult handle(WebhookSource source, InboxDelivery delivery) {
		InboxHandler handler = this.bySource.get(source);
		if (handler == null) {
			throw new IllegalStateException("처리기가 없는 소스예요: " + source);
		}
		HandlingResult result = handler.handle(delivery);
		if (result == null) {
			throw new IllegalStateException("처리기가 결과를 돌려주지 않았어요: " + handler.getClass().getName());
		}
		return result;
	}

}
