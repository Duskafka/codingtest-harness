package com.duskafka.studybot.study;

import com.duskafka.studybot.common.error.NotFoundException;
import com.duskafka.studybot.study.persistence.Season;
import com.duskafka.studybot.study.persistence.SeasonRepository;
import com.duskafka.studybot.study.persistence.Study;
import com.duskafka.studybot.study.persistence.StudyRepository;
import com.duskafka.studybot.study.persistence.StudyRule;
import com.duskafka.studybot.study.persistence.StudyRuleRepository;
import com.duskafka.studybot.study.service.StudyTimeline;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 원장이 쓰는 벌금 규칙 (S20). 기수마다의 벌금 방식(원장 API와 잔액, ledger → study)과 판정에 쓴 규칙 버전의 벌금(P1 백필,
 * judgment → study)을 돌려준다 (architecture.md 4.2).
 */
@Component
@RequiredArgsConstructor
public class StudyPenalties {

	private final StudyRepository studyRepository;

	private final StudyRuleRepository ruleRepository;

	private final SeasonRepository seasonRepository;

	private final Clock clock;

	/** 스터디의 기수와 벌금 방식, 번호 순서. 1기는 스터디와 함께 만들어지니 비어 있지 않다. 방식은 기수 시작일에 적용되는 규칙 버전의 것이다 (R2). */
	@Transactional(readOnly = true)
	public List<SeasonPenalty> seasonsOf(long studyId) {
		Study study = this.studyRepository.findById(studyId)
			.orElseThrow(() -> new NotFoundException(StudyAccess.NOT_FOUND_DETAIL));
		List<Season> seasons = this.seasonRepository.findByStudyIdOrderBySeqAsc(studyId);
		List<StudyRule> rules = this.ruleRepository.findByStudyIdOrderByEffectiveFromAsc(studyId);
		LocalDate today = StudyTimeline.calendar(rules, study.zoneId()).studyDayOf(this.clock.instant());
		Season current = StudyTimeline.seasonOn(seasons, today);
		return seasons.stream()
			.map(season -> new SeasonPenalty(season.getId(), season.getSeq(), season.getStartDay(), season.getEndDay(),
					season.getStatus(), StudyTimeline.ruleOn(rules, season.getStartDay()).getPenaltyType(),
					!season.getStartDay().isAfter(today), season == current))
			.toList();
	}

	/** 규칙 버전들의 벌금. 쿼리 한 번으로 가져온다. 없는 ID는 빠진다. */
	@Transactional(readOnly = true)
	public Map<Long, RulePenalty> penaltiesOf(Collection<Long> ruleIds) {
		return this.ruleRepository.findAllById(ruleIds)
			.stream()
			.collect(Collectors.toMap(StudyRule::getId,
					rule -> new RulePenalty(rule.getPenaltyType(), rule.getFineAmount()), (first, second) -> first));
	}

}
