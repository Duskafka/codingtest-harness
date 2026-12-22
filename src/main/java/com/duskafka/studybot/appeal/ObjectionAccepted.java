package com.duskafka.studybot.appeal;

import java.time.Instant;
import java.util.Objects;

/**
 * 수동 인증 반대가 인정됨 (사람이 정함 2026-12-22 S22 세션 "인정됐을 때만"). notification이 같은 트랜잭션에서 받아 그 수동 인증을 낸 멤버에게 알린다.
 * 신청자와 사유는 싣지 않는다.
 *
 * @param appealId 이의 ID
 * @param studyId 스터디 ID
 * @param studyName 스터디 이름
 * @param targetUserId 수동 인증을 낸 멤버
 * @param turnedIntoFailure 이 결정으로 그날 판정이 실패로 바뀌었는지
 * @param acceptedAt 인정한 시각
 */
public record ObjectionAccepted(long appealId, long studyId, String studyName, long targetUserId,
		boolean turnedIntoFailure, Instant acceptedAt) {

	public ObjectionAccepted {
		Objects.requireNonNull(studyName, "studyName");
		Objects.requireNonNull(acceptedAt, "acceptedAt");
	}

}
