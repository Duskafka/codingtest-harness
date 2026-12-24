package com.duskafka.studybot.study;

import com.duskafka.studybot.common.error.NotFoundException;
import com.duskafka.studybot.common.time.RuleVersionCalendar;
import com.duskafka.studybot.study.persistence.Membership;
import com.duskafka.studybot.study.persistence.MembershipRepository;
import com.duskafka.studybot.study.persistence.Season;
import com.duskafka.studybot.study.persistence.SeasonRepository;
import com.duskafka.studybot.study.persistence.Study;
import com.duskafka.studybot.study.persistence.StudyRepository;
import com.duskafka.studybot.study.persistence.StudyRuleRepository;
import com.duskafka.studybot.study.service.SeasonCompletions;
import com.duskafka.studybot.study.service.SeasonCompletions.SeasonCompletion;
import com.duskafka.studybot.study.service.StudyTimeline;
import java.time.Clock;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 정산이 확정된 기수와 그 기수를 함께한 사람 (기수 요약, S27 만들 것 4, 5.13). notification이 부른다 (notification → study, architecture.md
 * 4.2). 권한 검사는 하지 않는다. 부르는 쪽이 먼저 한다.
 */
@Component
@RequiredArgsConstructor
public class SettledSeasons {

	private final StudyRepository studyRepository;

	private final StudyRuleRepository ruleRepository;

	private final SeasonRepository seasonRepository;

	private final MembershipRepository membershipRepository;

	private final SeasonCompletions completions;

	private final Clock clock;

	/** 정산이 확정된 기수, 번호 순서. 확정은 판정 배치가 한다 ({@link StudySeasons#prepare}). */
	@Transactional(readOnly = true)
	public List<SettledSeason> of(long studyId) {
		return this.seasonRepository.findByStudyIdOrderBySeqAsc(studyId)
			.stream()
			.filter(season -> season.getStatus() == SeasonStatus.CLOSED)
			.map(season -> new SettledSeason(season.getId(), season.getSeq(), season.getStartDay(), season.getEndDay()))
			.toList();
	}

	/** 그 기수의 완주와, 판정받은 날이 하루라도 있는 사람. */
	@Transactional(readOnly = true)
	public SeasonTurnout turnoutOf(long studyId, SettledSeason settled) {
		Study study = this.studyRepository.findById(studyId)
			.orElseThrow(() -> new NotFoundException(StudyAccess.NOT_FOUND_DETAIL));
		Season season = this.seasonRepository.findById(settled.seasonId())
			.filter(found -> found.getStudyId() == studyId)
			.orElseThrow(() -> new IllegalStateException("이 스터디의 기수가 아니에요: " + settled.seasonId()));
		RuleVersionCalendar calendar = StudyTimeline
			.calendar(this.ruleRepository.findByStudyIdOrderByEffectiveFromAsc(studyId), study.zoneId());
		SeasonCompletion completion = this.completions.of(season, calendar);
		return new SeasonTurnout(completion.starters(), completion.completers().size(), judgedIn(season, calendar));
	}

	/** 기수 안에서 여러 번 가입했으면 마지막 멤버십 하나만이다. 스트릭을 그때부터 다시 세기 때문이다 (3.1). */
	private List<SeasonMember> judgedIn(Season season, RuleVersionCalendar calendar) {
		Set<Long> active = Set
			.copyOf(this.membershipRepository.findActiveUserIds(season.getStudyId(), this.clock.instant()));
		Map<Long, SeasonMember> members = new LinkedHashMap<>();
		for (Membership membership : this.membershipRepository.findMembersDuring(season.getStudyId(),
				calendar.startOf(season.getStartDay()), calendar.startOf(season.getEndDay().plusDays(1)))) {
			LocalDate judgedFrom = membership.getJudgedFrom().isBefore(season.getStartDay()) ? season.getStartDay()
					: membership.getJudgedFrom();
			// 판정을 시작하기 전에 나갔거나 다음 기수부터 판정받는 멤버십은 이 기수에 판정받은 날이 없다
			if (!judgedFrom.isAfter(season.getEndDay()) && membership.isMemberDuring(calendar.startOf(judgedFrom),
					calendar.startOf(judgedFrom.plusDays(1)))) {
				members.put(membership.getUserId(), new SeasonMember(membership.getUserId(), judgedFrom,
						active.contains(membership.getUserId())));
			}
		}
		return List.copyOf(members.values());
	}

	/**
	 * 정산이 확정된 기수.
	 *
	 * @param seasonId 기수 행 ID
	 * @param seq 기수 번호
	 * @param startDay 첫 스터디 일
	 * @param endDay 마지막 스터디 일 (포함)
	 */
	public record SettledSeason(long seasonId, int seq, LocalDate startDay, LocalDate endDay) {

		public SettledSeason {
			Objects.requireNonNull(startDay, "startDay");
			Objects.requireNonNull(endDay, "endDay");
		}

	}

	/**
	 * 기수를 함께한 사람.
	 *
	 * @param starters 첫날에 멤버였던 사람 수
	 * @param completers 그중 완주한 사람 수. 이어가기에서 그만한 멤버도 완주다 (metrics.md 10.1)
	 * @param members 판정받은 날이 하루라도 있는 사람, 처음 가입한 순서
	 */
	public record SeasonTurnout(int starters, int completers, List<SeasonMember> members) {

		public SeasonTurnout {
			members = List.copyOf(members);
		}

	}

	/**
	 * 기수에 판정받은 날이 있는 사람.
	 *
	 * @param userId 사용자 ID
	 * @param judgedFrom 이 기수에서 판정을 시작한 날. 기수 안에서 다시 가입했으면 다시 가입한 뒤의 날이다
	 * @param active 지금도 이 스터디의 멤버인지
	 */
	public record SeasonMember(long userId, LocalDate judgedFrom, boolean active) {

		public SeasonMember {
			Objects.requireNonNull(judgedFrom, "judgedFrom");
		}

	}

}
