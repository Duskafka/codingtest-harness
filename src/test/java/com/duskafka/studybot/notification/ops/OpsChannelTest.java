package com.duskafka.studybot.notification.ops;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * S24 수용 기준 '앱용 운영 채널 웹훅 값이 없으면 앱이 뜨지 않는다' (9.6). 주소는 가짜다. 환경 변수가 아예 없을 때는 기본값 없는 placeholder라 기동이
 * 실패한다 ({@code application.yaml}).
 */
class OpsChannelTest {

	private static final String TOKEN = "test-ops-token-not-real";

	private static final String URL = "https://discord.com/api/webhooks/1300000000000000001/" + TOKEN;

	private final ApplicationContextRunner contexts = new ApplicationContextRunner()
		.withUserConfiguration(OpsChannelConfiguration.class);

	@Test
	@DisplayName("S24: 공식 웹훅 주소면 뜬다. 설정과 빈을 찍어도 토큰은 나오지 않는다")
	void startsWithAnOfficialWebhook() {
		contexts.withPropertyValues("studybot.ops.discord.webhook-url=" + URL).run(context -> {
			assertThat(context).hasNotFailed();
			assertThat(context.getBean(OpsChannel.class).toString()).doesNotContain(TOKEN);
			assertThat(context.getBean(OpsChannelProperties.class).toString()).doesNotContain(TOKEN);
		});
	}

	@Test
	@DisplayName("S24: 웹훅 값이 없으면 뜨지 않는다")
	void failsWithoutTheWebhook() {
		contexts.run(context -> assertThat(context).hasFailed()
			.getFailure()
			.rootCause()
			.hasMessageContaining("STUDYBOT_OPS_DISCORD_WEBHOOK_URL"));
	}

	@ParameterizedTest(name = "[{0}]")
	@ValueSource(strings = { "", "   ", "http://discord.com/api/webhooks/1300000000000000001/" + TOKEN,
			"https://discord.example.invalid/api/webhooks/1300000000000000001/" + TOKEN,
			"https://discord.com/api/webhooks/1300000000000000001/" + TOKEN + "/slack" })
	@NullSource
	@DisplayName("S24: 비었거나 공식 주소가 아니면 뜨지 않고, 오류에 받은 값을 싣지 않는다")
	void rejectsAnythingElse(String url) {
		assertThatThrownBy(() -> OpsChannel.of(new OpsChannelProperties(url))).isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("STUDYBOT_OPS_DISCORD_WEBHOOK_URL")
			.hasMessageNotContaining(TOKEN);
	}

}
