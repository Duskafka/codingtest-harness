package com.duskafka.studybot.notification.ops;

import com.duskafka.studybot.common.ops.FunnelFact;
import com.duskafka.studybot.common.ops.FunnelSource;
import com.duskafka.studybot.common.time.OpsWeek;
import com.duskafka.studybot.study.InvitationOpens;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * 전환 깔때기 (product 2.5, S24 만들 것 1). 고른 주 끝까지 누적한 수다 (사람이 정함 2026-12-23 "그 주 끝까지 누적").
 *
 * <p>초대 열기 말고는 단계마다 앞 단계에 든 사람 안에서만 세서 100%를 넘지 않는다. 가입에서 갈라진다: 가입 → 연결 → 첫 자동 인증, 가입 → 알림 허용,
 * 가입 → 7일 유지. 초대 열기는 사람이 아니라 횟수라 로그인과 겹쳐 셀 수 없다 (2.5 '로그인 ÷ 링크 열기 수'). 열기를 세기 시작한 날부터 로그인한 사람과
 * 견준다.
 */
@Component
@RequiredArgsConstructor
class ConversionFunnel {

	private static final Duration RETAINED_AFTER = Duration.ofDays(7);

	private final List<FunnelSource> sources;

	private final InvitationOpens invitationOpens;

	private final Clock clock;

	Funnel until(OpsWeek week) {
		Map<FunnelFact, Map<Long, Instant>> facts = new EnumMap<>(FunnelFact.class);
		this.sources.forEach(source -> facts.putAll(source.facts(week.endsAt())));
		InvitationOpens.Total opens = this.invitationOpens.totalUntil(week.endDay());

		Map<Long, Instant> loggedIn = facts.get(FunnelFact.LOGGED_IN);
		Set<Long> joined = within(facts.get(FunnelFact.JOINED).keySet(), loggedIn.keySet());
		Set<Long> linked = within(facts.get(FunnelFact.REPO_LINKED).keySet(), joined);
		Set<Long> solved = within(facts.get(FunnelFact.FIRST_AUTO_SOLVE).keySet(), linked);
		Set<Long> allowed = within(facts.get(FunnelFact.PUSH_ALLOWED).keySet(), joined);

		Instant now = this.clock.instant();
		Instant asOf = week.endsAt().isBefore(now) ? week.endsAt() : now;
		Set<Long> joinedLongAgo = joined.stream().filter(user -> !retainedFrom(facts, user).isAfter(asOf))
			.collect(Collectors.toSet());
		long retained = joinedLongAgo.stream().filter(user -> {
			Instant last = facts.get(FunnelFact.LAST_SOLVE).get(user);
			return last != null && !last.isBefore(retainedFrom(facts, user));
		}).count();

		LocalDate since = opens.since();
		return new Funnel(since, List.of(new Step(FunnelStep.INVITATION_OPENED, opens.opens(), null),
				since == null ? new Step(FunnelStep.LOGGED_IN, loggedIn.size(), null)
						: new Step(FunnelStep.LOGGED_IN, loggedInSince(loggedIn, since), opens.opens()),
				new Step(FunnelStep.JOINED, joined.size(), (long) loggedIn.size()),
				new Step(FunnelStep.REPO_LINKED, linked.size(), (long) joined.size()),
				new Step(FunnelStep.FIRST_AUTO_SOLVE, solved.size(), (long) linked.size()),
				new Step(FunnelStep.PUSH_ALLOWED, allowed.size(), (long) joined.size()),
				new Step(FunnelStep.RETAINED_7_DAYS, retained, (long) joinedLongAgo.size())));
	}

	private static long loggedInSince(Map<Long, Instant> loggedIn, LocalDate since) {
		Instant from = OpsWeek.startOf(since);
		return loggedIn.values().stream().filter(at -> !at.isBefore(from)).count();
	}

	private static Instant retainedFrom(Map<FunnelFact, Map<Long, Instant>> facts, long user) {
		return facts.get(FunnelFact.JOINED).get(user).plus(RETAINED_AFTER);
	}

	private static Set<Long> within(Set<Long> users, Set<Long> previousStep) {
		return users.stream().filter(previousStep::contains).collect(Collectors.toSet());
	}

	/** 깔때기 단계 (product 2.5 '전환 깔때기' 표의 순서). */
	enum FunnelStep {

		INVITATION_OPENED, LOGGED_IN, JOINED, REPO_LINKED, FIRST_AUTO_SOLVE, PUSH_ALLOWED, RETAINED_7_DAYS

	}

	/**
	 * 한 단계.
	 *
	 * @param count 이 단계까지 온 수. 초대 열기는 사람이 아니라 연 횟수다
	 * @param base 견주는 앞 단계의 수. 견줄 것이 없으면 {@code null}
	 * @param ratio {@code count ÷ base}. 견줄 것이 없거나 0이면 {@code null}
	 */
	record Step(FunnelStep step, long count, @Nullable Long base, @Nullable Double ratio) {

		Step(FunnelStep step, long count, @Nullable Long base) {
			this(step, count, base, base == null || base == 0 ? null : (double) count / base);
		}

	}

	/** @param invitationOpensSince 초대 열기를 처음 센 날(서울). 아직 없으면 {@code null} */
	record Funnel(@Nullable LocalDate invitationOpensSince, List<Step> steps) {
	}

}
