package com.duskafka.studybot.discord.command;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

/**
 * 디스코드에서 친 명령 하나 (S30, 5.15). 서명을 확인한 요청에서 필요한 값만 꺼낸 것이다. 명령 토큰과 사용자 이름은 쓰지 않아서 담지 않는다.
 *
 * <p>디스코드 사용자 ID는 개인정보이고(9.8) 칸에는 연결 코드가 들어 있을 수 있어서 {@link #toString}에 넣지 않는다.
 *
 * @param interactionId 상호작용 ID. 같은 요청이 또 왔는지 이것으로 가른다
 * @param discordUserId 명령을 친 디스코드 사용자 ID
 * @param name 명령 이름 (예: {@code 현황})
 * @param options 칸 이름과 넣은 값
 * @param sentAt 디스코드가 요청에 서명한 시각 (초 단위). 명령을 친 때다
 * @param receivedAt 앱이 요청을 받은 시각. 첫 응답 한도 3초를 여기서부터 센다
 */
public record SlashCommand(String interactionId, long discordUserId, String name, Map<String, String> options,
		Instant sentAt, Instant receivedAt) {

	public SlashCommand {
		Objects.requireNonNull(interactionId, "interactionId");
		Objects.requireNonNull(name, "name");
		Objects.requireNonNull(sentAt, "sentAt");
		Objects.requireNonNull(receivedAt, "receivedAt");
		options = Map.copyOf(options);
	}

	/** 칸에 넣은 글자. 비워 두었으면 빈 글자다. */
	String option(String optionName) {
		return this.options.getOrDefault(optionName, "").strip();
	}

	@Override
	public String toString() {
		return "SlashCommand[interactionId=" + this.interactionId + ", name=" + this.name + "]";
	}

}
