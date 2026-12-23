package com.duskafka.studybot.common.error;

import java.time.Duration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * 짧은 시간에 같은 요청을 너무 많이 보냄 → 429 problem+json, {@code code} {@value #CODE} (S25, security.md 9.7 '남용 방지').
 * 언제 다시 보낼 수 있는지는 {@code Retry-After}(초)로 알린다.
 */
public class TooManyRequestsException extends ErrorResponseException {

	public static final String CODE = "TOO_MANY_REQUESTS";

	static final String DETAIL = "요청이 너무 많아요. 잠시 뒤 다시 시도해 주세요.";

	/**
	 * @param retryAfter 한 번 더 보낼 수 있을 때까지 남은 시간. 헤더는 초 단위라 올림한다 (그동안 다른 요청을 보내지 않으면
	 * 그 뒤에 받는다)
	 */
	public TooManyRequestsException(Duration retryAfter) {
		super(HttpStatus.TOO_MANY_REQUESTS, ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, DETAIL), null);
		getBody().setProperty(ConflictException.CODE_PROPERTY, CODE);
		long seconds = retryAfter.plusSeconds(1).minusNanos(1).toSeconds();
		getHeaders().set(HttpHeaders.RETRY_AFTER, Long.toString(seconds));
	}

}
