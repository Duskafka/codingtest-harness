package com.duskafka.studybot.study.service;

import com.duskafka.studybot.common.time.RuleVersionCalendar;
import com.duskafka.studybot.study.persistence.Membership;
import com.duskafka.studybot.study.persistence.MembershipRepository;
import com.duskafka.studybot.study.persistence.Season;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 기수의 완주를 센다 (metrics.md 10.1 '기수 끝까지 남은 멤버 ÷ 기수 시작 멤버'). 운영 지표(S24)와 기수 요약(S27)이 같은 계산을 쓴다.
 */
@Component
@RequiredArgsConstructor
public class SeasonCompletions {

	private final MembershipRepository memberships;

	/**
	 * 첫날의 멤버를 세고, 그중 마지막 날이 끝날 때 멤버인 사람을 고른다. 도중에 나갔다가 돌아온 사람은 남은 것이다. 이어가기에서 그만한 멤버는 바로 그 시각에
	 * 탈퇴하니 남은 것이다 (R14, S27).
	 */
	@Transactional(readOnly = true)
	public SeasonCompletion of(Season season, RuleVersionCalendar calendar) {
		LocalDate firstDay = season.getStartDay();
		Set<Long> starters = this.memberships
			.findMembersDuring(season.getStudyId(), calendar.startOf(firstDay), calendar.startOf(firstDay.plusDays(1)))
			.stream()
			.map(Membership::getUserId)
			.collect(Collectors.toSet());
		List<Membership> completers = this.memberships
			.findRemainingUntil(season.getStudyId(), calendar.startOf(season.getEndDay().plusDays(1)))
			.stream()
			.filter(membership -> starters.contains(membership.getUserId()))
			.toList();
		return new SeasonCompletion(starters.size(), completers);
	}

	/**
	 * 기수 하나의 완주.
	 *
	 * @param starters 첫날에 멤버였던 사람 수
	 * @param completers 그중 완주한 사람이 마지막 날에 가지고 있던 멤버십. 한 사람에 하나다
	 */
	public record SeasonCompletion(int starters, List<Membership> completers) {

		public SeasonCompletion {
			completers = List.copyOf(completers);
		}

	}

}
