package com.duskafka.studybot.progress.service;

/**
 * 한 멤버의 한 스터디 스트릭 (domain-rules 3.1).
 *
 * @param current 지금 스트릭. 마지막으로 실패한 날 뒤에 성공한 날 수
 * @param longest 가장 긴 스트릭
 */
public record Streak(int current, int longest) {

	/** 성공하거나 실패한 날이 없다. */
	static final Streak NONE = new Streak(0, 0);

}
