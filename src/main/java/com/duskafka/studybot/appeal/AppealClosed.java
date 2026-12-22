package com.duskafka.studybot.appeal;

import java.time.Instant;
import java.util.Objects;

/**
 * 이의가 닫힘 (S22 만들 것 6). notification이 같은 트랜잭션에서 받아 신청자에게 알린다. 누가 결정했는지와 사유는 싣지 않는다.
 *
 * @param appealId 이의 ID
 * @param studyId 스터디 ID
 * @param studyName 스터디 이름
 * @param applicantUserId 신청자
 * @param outcome 어떻게 닫혔는지
 * @param closedAt 닫힌 시각
 */
public record AppealClosed(long appealId, long studyId, String studyName, long applicantUserId, Outcome outcome,
		Instant closedAt) {

	public AppealClosed {
		Objects.requireNonNull(studyName, "studyName");
		Objects.requireNonNull(outcome, "outcome");
		Objects.requireNonNull(closedAt, "closedAt");
	}

	/** 닫힌 까닭. */
	public enum Outcome {

		/** 방장이 인정함. */
		ACCEPTED,

		/** 방장이 기각함. */
		REJECTED,

		/** 7일 동안 결정이 없어 자동 기각됐거나, 대상 멤버가 계정을 삭제해 닫힘. */
		EXPIRED

	}

}
