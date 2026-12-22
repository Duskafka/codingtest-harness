package com.duskafka.studybot.appeal.service;

import java.time.Duration;
import java.time.Instant;

/**
 * 이의의 기한 (R11, OD-12). 두 기한 모두 날짜가 아니라 시각부터 센다 (사람이 정함 2026-12-22 S22 세션 "판정 시각 + 72시간, 신청 시각 +
 * 168시간"). 끝 시각이 되면 기한이 지난 것이다.
 */
public final class AppealPeriods {

	/** 판정한 뒤, 또는 반대가 인정돼 실패로 바뀐 뒤 신청할 수 있는 시간: 3일. */
	static final Duration FILING = Duration.ofHours(72);

	/** 신청한 뒤 방장이 결정할 수 있는 시간: 7일. */
	static final Duration DECISION = Duration.ofHours(168);

	private AppealPeriods() {
	}

	/**
	 * 신청 기한. 이 시각부터는 신청할 수 없다.
	 *
	 * @param judgedAt 판정한 시각이나, 반대가 인정돼 실패로 바뀐 시각
	 */
	static Instant fileBy(Instant judgedAt) {
		return judgedAt.plus(FILING);
	}

	/** 결정 기한. 이 시각부터는 결정할 수 없고 자동 기각된다. */
	public static Instant decideBy(Instant createdAt) {
		return createdAt.plus(DECISION);
	}

	/** 지금 자동 기각할 이의의 가장 늦은 신청 시각. */
	public static Instant overdueCreatedAt(Instant now) {
		return now.minus(DECISION);
	}

}
