package com.duskafka.studybot.github.inbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import com.duskafka.studybot.common.inbox.HandlingResult;
import com.duskafka.studybot.common.inbox.InboxDelivery;
import com.duskafka.studybot.common.inbox.InboxHandler;
import com.duskafka.studybot.common.inbox.WebhookSource;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** S29: GitHub가 아닌 소스의 처리기 찾기 (결정 제안서 022 1-A). */
class InboxHandlersTest {

	private static final InboxDelivery DELIVERY = new InboxDelivery(1, "delivery-1", "kakao-share",
			JsonMapper.shared().createObjectNode(), Instant.parse("2026-12-24T00:00:00Z"));

	@Test
	@DisplayName("S29: 소스에 맞는 처리기를 부르고 그 결과를 돌려준다")
	void callsTheHandlerOfTheSource() {
		RecordingHandler kakao = new RecordingHandler(WebhookSource.KAKAO, HandlingResult.PROCESSED);
		RecordingHandler discord = new RecordingHandler(WebhookSource.DISCORD, HandlingResult.IGNORED);
		InboxHandlers handlers = new InboxHandlers(List.of(discord, kakao));

		assertThat(handlers.handle(WebhookSource.KAKAO, DELIVERY)).isEqualTo(HandlingResult.PROCESSED);

		assertThat(kakao.handled).containsExactly(DELIVERY);
		assertThat(discord.handled).isEmpty();
	}

	@Test
	@DisplayName("S29: 한 소스에 처리기가 둘이거나 GitHub를 맡겠다는 처리기가 있으면 만들 수 없다 (앱이 뜨지 않는다)")
	void rejectsAmbiguousHandlers() {
		InboxHandler kakao = new RecordingHandler(WebhookSource.KAKAO, HandlingResult.PROCESSED);
		InboxHandler github = new RecordingHandler(WebhookSource.GITHUB, HandlingResult.PROCESSED);

		assertThatIllegalStateException().isThrownBy(() -> new InboxHandlers(List.of(kakao, kakao)))
			.withMessageContaining("KAKAO");
		assertThatIllegalStateException().isThrownBy(() -> new InboxHandlers(List.of(github)))
			.withMessageContaining("GitHub");
	}

	@Test
	@DisplayName("S29: 처리기가 없거나 처리기가 결과를 주지 않으면 처리 실패가 되게 예외를 던진다")
	void failsWithoutHandlerOrResult() {
		InboxHandlers handlers = new InboxHandlers(List.of(new RecordingHandler(WebhookSource.KAKAO, null)));

		assertThatIllegalStateException().isThrownBy(() -> handlers.handle(WebhookSource.DISCORD, DELIVERY))
			.withMessageContaining("DISCORD");
		assertThatIllegalStateException().isThrownBy(() -> handlers.handle(WebhookSource.KAKAO, DELIVERY));
	}

	private static final class RecordingHandler implements InboxHandler {

		private final WebhookSource source;

		private final @Nullable HandlingResult result;

		private final List<InboxDelivery> handled = new ArrayList<>();

		RecordingHandler(WebhookSource source, @Nullable HandlingResult result) {
			this.source = source;
			this.result = result;
		}

		@Override
		public WebhookSource source() {
			return this.source;
		}

		@Override
		public HandlingResult handle(InboxDelivery delivery) {
			this.handled.add(delivery);
			return this.result;
		}

	}

}
