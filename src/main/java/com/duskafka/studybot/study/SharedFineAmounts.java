package com.duskafka.studybot.study;

import com.duskafka.studybot.common.error.NotFoundException;
import com.duskafka.studybot.study.persistence.Study;
import com.duskafka.studybot.study.persistence.StudyRepository;
import com.duskafka.studybot.study.persistence.StudyRule;
import com.duskafka.studybot.study.persistence.StudyRuleRepository;
import com.duskafka.studybot.study.service.StudyTimeline;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.OptionalInt;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 단톡방·디스코드 채널로 나가는 카드에 금액을 넣을지 (S21 만들 것 4, 5.9 '벌금 금액은 기본으로 빼고 방장이 켤 때만', 사람이 정함 2026-12-17, PR #100). 규칙의
 * '공유 카드 벌금 금액 표시'이고, 바꾸면 다음 스터디 일부터 적용된다 (R2). notification이 부른다 (notification → study, architecture.md 4.2).
 * 권한 검사는 하지 않는다.
 */
@Component
@RequiredArgsConstructor
public class SharedFineAmounts {

	private final StudyRepository studyRepository;

	private final StudyRuleRepository ruleRepository;

	private final Clock clock;

	/**
	 * 그 스터디 일의 현황·결과에 넣을 1회 벌금 금액(원). 그날 규칙이 표시를 껐거나, 벌금 방식이 '없음'이거나, 금액이 0원이면 빈 값이다.
	 */
	@Transactional(readOnly = true)
	public OptionalInt perFailureOn(long studyId, LocalDate studyDay) {
		StudyRule rule = StudyTimeline.ruleOn(this.ruleRepository.findByStudyIdOrderByEffectiveFromAsc(studyId), studyDay);
		if (!rule.isShowFineAmount() || rule.getPenaltyType() == PenaltyType.NONE || rule.getFineAmount() <= 0) {
			return OptionalInt.empty();
		}
		return OptionalInt.of(rule.getFineAmount());
	}

	/**
	 * 지금 보내는 주간 정산 카드에 금액을 넣는지. 카드가 여러 날을 덮어서, 카드를 보내는 스터디 일의 규칙으로 본다 (사람이 정함 2026-12-22 S21 세션
	 * "카드를 보내는 날").
	 */
	@Transactional(readOnly = true)
	public boolean shownNow(long studyId) {
		Study study = this.studyRepository.findById(studyId)
			.orElseThrow(() -> new NotFoundException(StudyAccess.NOT_FOUND_DETAIL));
		List<StudyRule> rules = this.ruleRepository.findByStudyIdOrderByEffectiveFromAsc(studyId);
		LocalDate today = StudyTimeline.calendar(rules, study.zoneId()).studyDayOf(this.clock.instant());
		return StudyTimeline.ruleOn(rules, today).isShowFineAmount();
	}

}
