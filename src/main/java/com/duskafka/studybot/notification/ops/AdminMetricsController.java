package com.duskafka.studybot.notification.ops;

import com.duskafka.studybot.auth.LoginUser;
import com.duskafka.studybot.common.error.BadRequestException;
import com.duskafka.studybot.common.ops.OpsMetric;
import com.duskafka.studybot.common.ops.OpsMetricSource;
import com.duskafka.studybot.common.time.OpsWeek;
import com.duskafka.studybot.common.validation.FourDigitYear;
import com.duskafka.studybot.notification.ops.ConversionFunnel.Funnel;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 관리자 도구: 운영 지표 (S24 만들 것 1, metrics.md 10장). 관리자 판별은 보안 설정이 한다 (결정 제안서 012). 사용자 ID와 이름은 주지 않는다. */
@Slf4j
@RestController
@RequiredArgsConstructor
class AdminMetricsController {

	private final List<OpsMetricSource> sources;

	private final ConversionFunnel funnel;

	private final OpsAlertQueue alerts;

	private final Clock clock;

	/**
	 * 한 주(서울 월요일~일요일)의 지표와 그 주 끝까지 누적한 전환 깔때기.
	 *
	 * @param week 그 주의 월요일. 없으면 끝난 마지막 주다. 월요일이 아니거나 아직 시작하지 않은 주면 400이다
	 */
	@GetMapping("/admin/metrics")
	OpsMetricsResponse metrics(
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) @FourDigitYear @Nullable LocalDate week,
			@AuthenticationPrincipal LoginUser admin) {
		Instant now = this.clock.instant();
		OpsWeek opsWeek = week == null ? OpsWeek.lastCompletedAt(now) : weekStarting(week, now);
		log.info("관리자가 운영 지표를 봐요: admin={}, week={}", admin.userId(), opsWeek.startDay());
		List<OpsMetric> metrics = this.sources.stream()
			.flatMap(source -> source.metrics(opsWeek).stream())
			.sorted(Comparator.comparing(OpsMetric::key))
			.toList();
		return new OpsMetricsResponse(opsWeek.startDay(), opsWeek.endDay(), !opsWeek.endsAt().isAfter(now), metrics,
				this.funnel.until(opsWeek), this.alerts.countUnsent());
	}

	private static OpsWeek weekStarting(LocalDate day, Instant now) {
		if (day.getDayOfWeek() != DayOfWeek.MONDAY) {
			throw new BadRequestException("week는 월요일 날짜여야 해요.");
		}
		OpsWeek week = new OpsWeek(day);
		if (week.startsAt().isAfter(now)) {
			throw new BadRequestException("아직 시작하지 않은 주예요.");
		}
		return week;
	}

	/**
	 * 운영 지표.
	 *
	 * @param weekStart 그 주의 월요일 (서울)
	 * @param weekEnd 그 주의 일요일 (서울)
	 * @param complete 그 주가 끝났는지. 끝나지 않았으면 지금까지의 값이다
	 * @param metrics 지표. {@link com.duskafka.studybot.common.ops.OpsMetricKey}의 순서이고 모든 지표가 있다
	 * @param unsentAlerts 운영 채널로 아직 보내지 못한 알림 수
	 */
	record OpsMetricsResponse(LocalDate weekStart, LocalDate weekEnd, boolean complete, List<OpsMetric> metrics,
			Funnel funnel, long unsentAlerts) {
	}

}
