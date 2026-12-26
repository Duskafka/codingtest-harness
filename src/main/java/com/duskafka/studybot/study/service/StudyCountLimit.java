package com.duskafka.studybot.study.service;

import com.duskafka.studybot.common.error.ConflictException;
import com.duskafka.studybot.study.persistence.MembershipRepository;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 한 사람이 하는 스터디 수의 한도 ({@link StudyLimits#STUDIES_PER_USER}, security.md 9.7 '남용 방지'). 스터디 만들기와 초대 수락이 함께 쓴다. 이미
 * 한도를 넘은 사람의 스터디는 그대로 두고 새로 하는 것만 막는다. 닫기를 예약한 스터디는 닫힐 때까지(닫히는 날의 판정이 끝날 때까지) 센다. 취소하면
 * 다시 하는 스터디가 되기 때문이다.
 */
@Component
@RequiredArgsConstructor
class StudyCountLimit {

	/** 하는 스터디가 한도만큼 있어 더 할 수 없음 (409 {@code code}). */
	static final String STUDY_LIMIT_REACHED = "STUDY_LIMIT_REACHED";

	private final MembershipRepository membershipRepository;

	/** 스터디를 하나 더 할 수 있는지 본다. 사용자 행을 {@code UserDirectory#requireActiveInTurn}으로 잠근 뒤에 불러야 겹친 요청도 넘지 못한다. */
	void requireRoom(long userId, Instant now) {
		if (this.membershipRepository.countActiveStudiesOf(userId, now) >= StudyLimits.STUDIES_PER_USER) {
			throw new ConflictException(STUDY_LIMIT_REACHED,
					"스터디는 한 사람이 " + StudyLimits.STUDIES_PER_USER + "개까지 할 수 있어요. 하지 않는 스터디를 나간 뒤 다시 해 주세요. 스터디를 닫으면 닫히는 날의 판정이 끝난 뒤에 빠져요.");
		}
	}

}
