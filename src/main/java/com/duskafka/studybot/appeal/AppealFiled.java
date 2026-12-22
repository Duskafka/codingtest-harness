package com.duskafka.studybot.appeal;

import java.time.Instant;
import java.util.Objects;

/**
 * 이의가 새로 들어옴 (S22 만들 것 6). notification이 같은 트랜잭션에서 받아 방장에게 알린다 (결정 제안서 010 방식, architecture.md 4.2). 신청자
 * 이름과 사유는 싣지 않는다.
 *
 * @param appealId 이의 ID
 * @param studyId 스터디 ID
 * @param studyName 스터디 이름
 * @param ownerUserId 지금 방장. 신청자 자신일 수도 있다
 * @param filedAt 신청 시각
 */
public record AppealFiled(long appealId, long studyId, String studyName, long ownerUserId, Instant filedAt) {

	public AppealFiled {
		Objects.requireNonNull(studyName, "studyName");
		Objects.requireNonNull(filedAt, "filedAt");
	}

}
