package com.duskafka.studybot;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.function.Supplier;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 요청 수 제한(S25, security.md 9.7 '남용 방지')을 보는 통합 테스트의 도우미. 값은 운영과 같다. 테스트용 제한은 따로 두지 않는다.
 */
public final class RateLimitedRequests {

	/** 한 사람이 한꺼번에 보낼 수 있는 수 (사람이 정함 2026-12-23 S25 세션 "셋 다 1분에 20번"). */
	private static final int LIMIT = 20;

	/** 다 쓴 뒤 한 번이 돌아오는 시간(초). 1분에 20번이라 3초다. */
	public static final int SECONDS_PER_REQUEST = 3;

	private RateLimitedRequests() {
	}

	/** 없는 대상에 보내 404로 거절되는 요청으로 제한까지 다 쓴다. 거절된 요청도 센다. */
	public static void useUp(Supplier<MvcTestResult> requestToMissingTarget) {
		useUp(HttpStatus.NOT_FOUND, requestToMissingTarget);
	}

	/** 이 상태로 끝나는 요청으로 제한까지 다 쓴다. */
	public static void useUp(HttpStatus expected, Supplier<MvcTestResult> request) {
		for (int i = 1; i <= LIMIT; i++) {
			assertThat(request.get()).as("%d번째 요청", i).hasStatus(expected);
		}
	}

	/** 제한을 넘어 거절됐다: 429 problem+json, {@code code}, 다시 보낼 수 있는 때({@code Retry-After}). */
	public static void assertRejected(MvcTestResult result) {
		assertThat(result).hasStatus(HttpStatus.TOO_MANY_REQUESTS)
			.hasContentType(MediaType.APPLICATION_PROBLEM_JSON)
			.hasHeader(HttpHeaders.RETRY_AFTER, Integer.toString(SECONDS_PER_REQUEST));
		assertThat(TestApi.json(result).path("code").asString("(없음)")).isEqualTo("TOO_MANY_REQUESTS");
	}

}
