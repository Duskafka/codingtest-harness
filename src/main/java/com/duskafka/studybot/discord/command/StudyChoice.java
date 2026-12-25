package com.duskafka.studybot.discord.command;

import java.util.Objects;

/**
 * 스터디 칸의 자동완성 한 줄.
 *
 * @param name 보이는 이름
 * @param value 고르면 칸에 들어가는 값 (스터디 ID)
 */
public record StudyChoice(String name, String value) {

	public StudyChoice {
		Objects.requireNonNull(name, "name");
		Objects.requireNonNull(value, "value");
	}

}
