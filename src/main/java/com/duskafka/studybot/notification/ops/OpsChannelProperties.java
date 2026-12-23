package com.duskafka.studybot.notification.ops;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 운영 채널 설정 (S24, infra.md 9.6 '앱용 운영 채널 웹훅').
 *
 * @param webhookUrl 운영 채널의 디스코드 웹훅 URL. 아는 사람은 누구나 그 채널에 글을 올릴 수 있어 비밀로 다룬다. 환경 변수로만 받고 기본값이 없다
 * ({@code STUDYBOT_OPS_DISCORD_WEBHOOK_URL})
 */
@ConfigurationProperties("studybot.ops.discord")
public record OpsChannelProperties(@Nullable String webhookUrl) {

	/** 비밀값이라 가린다. */
	@Override
	public String toString() {
		return "OpsChannelProperties[webhookUrl=***]";
	}

}
