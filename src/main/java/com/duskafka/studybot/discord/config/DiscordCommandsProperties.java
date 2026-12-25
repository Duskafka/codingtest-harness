package com.duskafka.studybot.discord.config;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 디스코드 명령 설정 (S30, 결정 제안서 023). 채널에 게시하는 웹훅의 설정({@code studybot.discord.encryption} 등)은 notification 모듈에 있다.
 *
 * @param publicKey 디스코드 애플리케이션의 공개키 (32바이트의 hex). 디스코드가 보낸 명령인지 확인하는 데 쓴다. 비밀이 아니다
 * ({@code DISCORD_PUBLIC_KEY}). 비어 있으면 앱은 뜨고 명령만 꺼진다. 형식이 틀리면 앱이 뜨지 않는다
 */
@ConfigurationProperties("studybot.discord.commands")
public record DiscordCommandsProperties(@Nullable String publicKey) {

	/** 공개키가 있어서 명령을 받는 서버인지. */
	public boolean enabled() {
		return this.publicKey != null && !this.publicKey.isBlank();
	}

}
