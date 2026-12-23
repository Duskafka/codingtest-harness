package com.duskafka.studybot.notification.ops;

import com.duskafka.studybot.notification.discord.DiscordWebhook;
import com.duskafka.studybot.notification.discord.DiscordWebhookPolicy;

/** 운영 채널 (S24). 웹훅은 기동할 때 검사하고, 없거나 틀리면 앱이 뜨지 않는다. 받은 값은 오류에 싣지 않는다 (9.6). */
record OpsChannel(DiscordWebhook webhook) {

	/** 스터디 채널 웹훅과 같은 검사를 한다 ({@link DiscordWebhookPolicy}): 디스코드 공식 주소만 받는다. */
	static OpsChannel of(OpsChannelProperties properties) {
		return DiscordWebhookPolicy.parse(properties.webhookUrl())
			.map(OpsChannel::new)
			.orElseThrow(() -> new IllegalStateException(
					"운영 채널 웹훅(studybot.ops.discord.webhook-url, 환경 변수 STUDYBOT_OPS_DISCORD_WEBHOOK_URL)이 없거나 디스코드 웹훅 주소가 아니에요"));
	}

}
