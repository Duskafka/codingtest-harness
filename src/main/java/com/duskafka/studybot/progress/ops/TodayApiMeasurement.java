package com.duskafka.studybot.progress.ops;

import com.duskafka.studybot.common.ops.DailyStat;
import com.duskafka.studybot.common.ops.DailyStats;
import com.duskafka.studybot.common.ops.QueryCounter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 오늘 현황 API({@code GET /api/studies/{id}/today})의 처리 시간과 SQL 수를 요청마다 잰다 (metrics.md 10.2, S24). 성공한 요청만 잰다.
 *
 * <p>맨 앞의 필터라 세션 조회와 로그인 확인도 들어간다. 사용자가 기다리는 시간에 가깝다 (네트워크와 Nginx는 빠진다). SQL 수는
 * {@link QueryCounter}가 센 Hibernate 문장 수다.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
@RequiredArgsConstructor
class TodayApiMeasurement extends OncePerRequestFilter {

	private static final Pattern TODAY = Pattern.compile("/api/studies/\\d+/today");

	private final DailyStats stats;

	private final QueryCounter queryCounter;

	@Override
	protected boolean shouldNotFilter(HttpServletRequest request) {
		return !TODAY.matcher(request.getRequestURI()).matches();
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		long startedAt = System.nanoTime();
		this.queryCounter.start();
		int queries;
		try {
			chain.doFilter(request, response);
		}
		finally {
			queries = this.queryCounter.stop();
		}
		if (response.getStatus() == HttpStatus.OK.value()) {
			this.stats.time(DailyStat.TODAY_API, Duration.ofNanos(System.nanoTime() - startedAt));
			this.stats.value(DailyStat.TODAY_API_QUERIES, queries);
		}
	}

}
