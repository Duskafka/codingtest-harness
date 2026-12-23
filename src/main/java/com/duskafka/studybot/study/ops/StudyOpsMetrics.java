package com.duskafka.studybot.study.ops;

import com.duskafka.studybot.common.ops.FunnelFact;
import com.duskafka.studybot.common.ops.FunnelSource;
import com.duskafka.studybot.common.ops.OpsMetric;
import com.duskafka.studybot.common.ops.OpsMetricKey;
import com.duskafka.studybot.common.ops.OpsMetricSource;
import com.duskafka.studybot.common.time.OpsWeek;
import com.duskafka.studybot.common.time.RuleVersionCalendar;
import com.duskafka.studybot.study.SeasonStatus;
import com.duskafka.studybot.study.persistence.Membership;
import com.duskafka.studybot.study.persistence.MembershipRepository;
import com.duskafka.studybot.study.persistence.Season;
import com.duskafka.studybot.study.persistence.SeasonRepository;
import com.duskafka.studybot.study.persistence.Study;
import com.duskafka.studybot.study.persistence.StudyRepository;
import com.duskafka.studybot.study.persistence.StudyRuleRepository;
import com.duskafka.studybot.study.service.StudyTimeline;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** study가 아는 주간 지표와 깔때기 시각 (S24): 기수 완주율, 스터디에 처음 가입한 시각. */
@Component
@RequiredArgsConstructor
class StudyOpsMetrics implements OpsMetricSource, FunnelSource {

	private final SeasonRepository seasons;

	private final StudyRepository studies;

	private final StudyRuleRepository rules;

	private final MembershipRepository memberships;

	private final JdbcClient jdbc;

	private final Clock clock;

	/**
	 * 기수 완주율 (10.1 '기수 끝까지 남은 멤버 ÷ 기수 시작 멤버'): 그 주에 끝난 기수마다 첫날의 멤버를 세고, 그중 마지막 날이 끝날 때 멤버인 사람을
	 * 센다. 도중에 나갔다가 돌아온 사람은 남은 것이다. 닫아서 시작하지 않은 기수(CANCELLED)와 아직 끝나지 않은 기수는 뺀다.
	 */
	@Override
	@Transactional(readOnly = true)
	public List<OpsMetric> metrics(OpsWeek week) {
		Instant now = this.clock.instant();
		long started = 0;
		long completed = 0;
		for (Season season : this.seasons.findByEndDayBetweenAndStatusNotOrderById(week.startDay(), week.endDay(),
				SeasonStatus.CANCELLED)) {
			long studyId = season.getStudyId();
			Study study = this.studies.findById(studyId).orElseThrow();
			RuleVersionCalendar calendar = StudyTimeline.calendar(this.rules.findByStudyIdOrderByEffectiveFromAsc(studyId),
					study.zoneId());
			Instant endsAt = calendar.startOf(season.getEndDay().plusDays(1));
			if (endsAt.isAfter(now)) {
				continue;
			}
			Set<Long> starters = usersOf(this.memberships.findMembersDuring(studyId, calendar.startOf(season.getStartDay()),
					calendar.startOf(season.getStartDay().plusDays(1))));
			Set<Long> remaining = usersOf(this.memberships.findMembersDuring(studyId, endsAt, endsAt));
			started += starters.size();
			completed += starters.stream().filter(remaining::contains).count();
		}
		return List.of(OpsMetric.ratio(OpsMetricKey.SEASON_COMPLETION, completed, started));
	}

	private static Set<Long> usersOf(List<Membership> memberships) {
		return memberships.stream().map(Membership::getUserId).collect(Collectors.toSet());
	}

	@Override
	public Map<FunnelFact, Map<Long, Instant>> facts(Instant before) {
		return Map.of(FunnelFact.JOINED, FunnelSource.instantByUser(this.jdbc, """
				select user_id, min(joined_at) as at from studybot.memberships where joined_at < :before group by user_id
				""", before));
	}

}
