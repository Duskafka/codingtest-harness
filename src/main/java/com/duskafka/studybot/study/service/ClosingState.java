package com.duskafka.studybot.study.service;

import com.duskafka.studybot.study.StudyClosingErrors;
import com.duskafka.studybot.study.persistence.Study;
import com.duskafka.studybot.study.persistence.StudyRuleRepository;
import com.duskafka.studybot.study.persistence.StudyStatus;
import java.time.Instant;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 스터디가 지금 닫혔는지, 닫는 중인지 (S23). 닫히는 날이 끝난 뒤 판정 배치가 {@code CLOSED}로 바꿀 때까지의 사이도 닫힌 것으로 본다
 * ({@link Study#isOverOn}). 바꾸는 쪽은 스터디 행을 잠근 뒤에 본다 (결정 제안서 006).
 */
@Component
@RequiredArgsConstructor
class ClosingState {

	private final StudyRuleRepository ruleRepository;

	/** 닫혔는지. 예약이 있을 때만 오늘을 세려고 규칙 버전을 읽는다. */
	boolean isOver(Study study, Instant now) {
		if (study.getClosingDay() == null) {
			return study.getStatus() == StudyStatus.CLOSED;
		}
		LocalDate today = StudyTimeline
			.calendar(this.ruleRepository.findByStudyIdOrderByEffectiveFromAsc(study.getId()), study.zoneId())
			.studyDayOf(now);
		return study.isOverOn(today);
	}

	/** 닫혔으면 409 {@value StudyClosingErrors#STUDY_CLOSED}. */
	void requireNotOver(Study study, Instant now) {
		if (isOver(study, now)) {
			throw StudyClosingErrors.closed();
		}
	}

	/** 닫혔으면 409 {@value StudyClosingErrors#STUDY_CLOSED}, 닫기를 예약했으면 409 {@value StudyClosingErrors#STUDY_CLOSING}. */
	void requireNotClosing(Study study, Instant now) {
		requireNotOver(study, now);
		if (study.getClosingDay() != null) {
			throw StudyClosingErrors.closing();
		}
	}

}
