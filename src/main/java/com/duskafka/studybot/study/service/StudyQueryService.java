package com.duskafka.studybot.study.service;

import com.duskafka.studybot.common.error.NotFoundException;
import com.duskafka.studybot.common.time.RuleVersionCalendar;
import com.duskafka.studybot.study.StudyAccess;
import com.duskafka.studybot.study.StudyMember;
import com.duskafka.studybot.study.persistence.MembershipRepository;
import com.duskafka.studybot.study.persistence.Season;
import com.duskafka.studybot.study.persistence.SeasonRepository;
import com.duskafka.studybot.study.persistence.Study;
import com.duskafka.studybot.study.persistence.StudyRepository;
import com.duskafka.studybot.study.persistence.StudyRule;
import com.duskafka.studybot.study.persistence.StudyRuleRepository;
import com.duskafka.studybot.study.persistence.StudyStatus;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 내 스터디 목록과 스터디 상세 (S05 만들 것 2, api.md 4.4). */
@Service
@RequiredArgsConstructor
public class StudyQueryService {

	private final StudyAccess studyAccess;

	private final StudyRepository studyRepository;

	private final StudyRuleRepository ruleRepository;

	private final SeasonRepository seasonRepository;

	private final MembershipRepository membershipRepository;

	private final Clock clock;

	/**
	 * 스터디 상세. 멤버가 아니면 404 ({@link StudyAccess}).
	 *
	 * <p>닫히는 날이 끝나면 판정 전이라 저장된 상태가 아직 {@code ACTIVE}여도 상세의 상태는 {@code CLOSED}다. 그때부터 닫힌 것으로 다루니
	 * (취소·초대·내보내기 409) 화면도 같게 보여 준다. 닫힌 스터디는 닫히는 날의 규칙과 기수를 계속 보여 준다. 닫기를 예약했으면
	 * 그 뒤에 적용될 변경은 쓰이지 않으니 보여 주지 않는다 (S23).
	 */
	@Transactional(readOnly = true)
	public StudyDetail detail(long studyId, long userId) {
		StudyMember me = this.studyAccess.requireMember(studyId, userId);
		Study study = this.studyRepository.findById(studyId)
			.orElseThrow(() -> new NotFoundException("스터디를 찾을 수 없어요."));
		Instant now = this.clock.instant();
		List<StudyRule> rules = this.ruleRepository.findByStudyIdOrderByEffectiveFromAsc(studyId);
		RuleVersionCalendar calendar = StudyTimeline.calendar(rules, study.zoneId());
		LocalDate today = calendar.studyDayOf(now);
		LocalDate closingDay = study.getClosingDay();
		LocalDate shownDay = closingDay != null && today.isAfter(closingDay) ? closingDay : today;
		StudyRule rule = StudyTimeline.ruleOn(rules, shownDay);
		List<StudyRule> upcoming = closingDay == null ? StudyTimeline.upcoming(rules, rule) : List.of();
		Season season = StudyTimeline.seasonOn(this.seasonRepository.findByStudyIdOrderBySeqAsc(studyId), shownDay);
		long memberCount = this.membershipRepository.countByStudyIdAndLeftAtIsNull(studyId);
		// 그날 상세(StudyDays)가 이날 전을 400으로 막는 하한과 같은 계산이다 (api.md 4.4 스터디 상세 firstStudyDay)
		LocalDate firstStudyDay = calendar.studyDayOf(study.getCreatedAt());
		StudyStatus status = study.isOverOn(today) ? StudyStatus.CLOSED : study.getStatus();
		return new StudyDetail(study, status, me.role(), memberCount, rule, upcoming, season, firstStudyDay);
	}

}
