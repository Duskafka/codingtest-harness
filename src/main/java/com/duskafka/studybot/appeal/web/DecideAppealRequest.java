package com.duskafka.studybot.appeal.web;

import jakarta.validation.constraints.NotNull;

/**
 * 이의 결정 요청 (S22 만들 것 3).
 *
 * @param decision {@code ACCEPTED}(인정) / {@code REJECTED}(기각)
 */
record DecideAppealRequest(@NotNull Decision decision) {

	/** 방장의 결정. */
	enum Decision {

		/** 인정: 판정과 원장을 정정한다. */
		ACCEPTED,

		/** 기각: 아무것도 바꾸지 않는다. */
		REJECTED

	}

}
