package com.duskafka.studybot.study.ops;

import com.duskafka.studybot.common.ops.FunnelFact;
import com.duskafka.studybot.common.ops.FunnelSource;
import com.duskafka.studybot.common.ops.OpsMetric;
import com.duskafka.studybot.common.ops.OpsMetricKey;
import com.duskafka.studybot.common.ops.OpsMetricSource;
import com.duskafka.studybot.common.time.OpsWeek;
import com.duskafka.studybot.common.time.RuleVersionCalendar;
import com.duskafka.studybot.study.SeasonStatus;
import com.duskafka.studybot.study.StudyMode;
import com.duskafka.studybot.study.persistence.Membership;
import com.duskafka.studybot.study.persistence.Season;
import com.duskafka.studybot.study.persistence.SeasonRepository;
import com.duskafka.studybot.study.persistence.Study;
import com.duskafka.studybot.study.persistence.StudyRepository;
import com.duskafka.studybot.study.persistence.StudyRuleRepository;
import com.duskafka.studybot.study.service.SeasonCompletions;
import com.duskafka.studybot.study.service.SeasonCompletions.SeasonCompletion;
import com.duskafka.studybot.study.service.StudyTimeline;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** study가 아는 주간 지표와 깔때기 시각 (S24): 기수 완주율, 다음 기수 이어가기율(S27), 스터디에 처음 가입한 시각. */
@Component
@RequiredArgsConstructor
class StudyOpsMetrics implements OpsMetricSource, FunnelSource {

	private final SeasonRepository seasons;

	private final StudyRepository studies;

	private final StudyRuleRepository rules;

	private final SeasonCompletions completions;

	private final JdbcClient jdbc;

	private final Clock clock;

	/**
	 * 둘 다 그 주에 끝난 기수로 센다. 닫아서 시작하지 않은 기수(CANCELLED)와 아직 끝나지 않은 기수는 뺀다.
	 *
	 * <ul>
	 * <li>기수 완주율 (10.1 '기수 끝까지 남은 멤버 ÷ 기수 시작 멤버'): {@link SeasonCompletions}.</li>
	 * <li>다음 기수 이어가기율 (10.1 '이어간 멤버 ÷ 기수 완주 멤버', S27): 완주한 사람 가운데 이어갈지 질문받는 멤버만 센다. 묻지 않아 늘 이어가는
	 * 방장, 혼자 쓰기 스터디, 다음 기수가 없는 기수는 뺀다 (사람이 정함 2026-12-24 S27 세션 "질문 대상만"). 이어가기에서 그만하지 않았으면 이어간 것이다.
	 * 다음 기수에 스스로 나간 사람도 이어간 것이다. 방장인지는 지금의 역할로 본다. 기수가 끝난 뒤 위임했으면 그때의 방장과 다르다.</li>
	 * </ul>
	 */
	@Override
	@Transactional(readOnly = true)
	public List<OpsMetric> metrics(OpsWeek week) {
		Instant now = this.clock.instant();
		long started = 0;
		long completed = 0;
		long asked = 0;
		long continued = 0;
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
			SeasonCompletion completion = this.completions.of(season, calendar);
			started += completion.starters();
			completed += completion.completers().size();
			if (study.getMode() == StudyMode.GROUP && study.hadSeasonAfter(season.getEndDay())) {
				List<Membership> questioned = completion.completers()
					.stream()
					.filter(membership -> !membership.isOwner())
					.toList();
				asked += questioned.size();
				continued += questioned.stream()
					.filter(membership -> !season.getEndDay().equals(membership.getLastDay()))
					.count();
			}
		}
		return List.of(OpsMetric.ratio(OpsMetricKey.SEASON_COMPLETION, completed, started),
				OpsMetric.ratio(OpsMetricKey.SEASON_CONTINUATION, continued, asked));
	}

	@Override
	public Map<FunnelFact, Map<Long, Instant>> facts(Instant before) {
		return Map.of(FunnelFact.JOINED, FunnelSource.instantByUser(this.jdbc, """
				select user_id, min(joined_at) as at from studybot.memberships where joined_at < :before group by user_id
				""", before));
	}

}
