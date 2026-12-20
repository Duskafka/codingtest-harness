package com.duskafka.studybot.github.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;

/**
 * S19에서 {@link GithubApiClient}에 더한 해석 규칙: 전달 목록의 다음 쪽 {@code cursor}와, 다시 해도 같은 답일 거절인지.
 *
 * @see <a href="https://docs.github.com/en/rest/apps/webhooks">GitHub 문서 (앱 웹훅 전달 목록의 cursor)</a>
 * @see <a href="https://docs.github.com/en/rest/using-the-rest-api/rate-limits-for-the-rest-api">GitHub 문서 (속도 제한
 * 403)</a>
 */
class GithubApiClientRecoveryTest {

	@Test
	@DisplayName("S19: Link 헤더의 rel=\"next\" 주소에서 cursor를 꺼낸다 (다른 rel이 함께 있어도)")
	void nextCursorIsReadFromNextLink() {
		String link = "<https://api.github.com/app/hook/deliveries?per_page=100&cursor=v1_12077215967%3D%3D>; rel=\"next\", "
				+ "<https://api.github.com/app/hook/deliveries?per_page=100>; rel=\"first\"";

		assertThat(GithubApiClient.nextCursor(link)).isEqualTo("v1_12077215967==");
	}

	@Test
	@DisplayName("S19: Link 헤더가 없거나 next가 없으면 마지막 쪽이다")
	void noNextLinkMeansLastPage() {
		assertThat(GithubApiClient.nextCursor(null)).isNull();
		assertThat(GithubApiClient.nextCursor("<https://api.github.com/app/hook/deliveries?per_page=100>; rel=\"first\""))
			.isNull();
	}

	@Test
	@DisplayName("S19: next 주소에 cursor가 없으면 목록이 온전한지 알 수 없어 실패로 본다")
	void nextLinkWithoutCursorFails() {
		assertThatThrownBy(() -> GithubApiClient
			.nextCursor("<https://api.github.com/app/hook/deliveries?per_page=100&page=2>; rel=\"next\""))
			.isInstanceOf(GithubApiUnavailableException.class);
	}

	@Test
	@DisplayName("S19: 404·410·422와 속도 제한이 아닌 403은 다시 해도 같은 거절이고, 401·429·5xx와 속도 제한 403은 일시 장애다")
	void permanentRejections() {
		assertThat(GithubApiClient.isPermanent(error(HttpStatus.NOT_FOUND, new HttpHeaders()))).isTrue();
		assertThat(GithubApiClient.isPermanent(error(HttpStatus.GONE, new HttpHeaders()))).isTrue();
		assertThat(GithubApiClient.isPermanent(error(HttpStatus.UNPROCESSABLE_CONTENT, new HttpHeaders()))).isTrue();
		assertThat(GithubApiClient.isPermanent(error(HttpStatus.FORBIDDEN, new HttpHeaders()))).isTrue();

		HttpHeaders retryAfter = new HttpHeaders();
		retryAfter.set(HttpHeaders.RETRY_AFTER, "60");
		HttpHeaders exhausted = new HttpHeaders();
		exhausted.set("x-ratelimit-remaining", "0");
		assertThat(GithubApiClient.isPermanent(error(HttpStatus.FORBIDDEN, retryAfter))).isFalse();
		assertThat(GithubApiClient.isPermanent(error(HttpStatus.FORBIDDEN, exhausted))).isFalse();
		assertThat(GithubApiClient.isPermanent(error(HttpStatus.UNAUTHORIZED, new HttpHeaders()))).isFalse();
		assertThat(GithubApiClient.isPermanent(error(HttpStatus.TOO_MANY_REQUESTS, new HttpHeaders()))).isFalse();
	}

	@Test
	@DisplayName("S19 리뷰: retry-after가 없고 x-ratelimit-remaining이 남아 있어도 secondary rate limit 403은 일시 장애다 (오류 메시지로 가린다)")
	void secondaryRateLimitIsTransient() {
		HttpHeaders remaining = new HttpHeaders();
		remaining.set("x-ratelimit-remaining", "4990");

		assertThat(GithubApiClient.isPermanent(error(HttpStatus.FORBIDDEN, remaining,
				"{\"message\": \"You have exceeded a secondary rate limit. Please wait a few minutes before you try again.\"}")))
			.isFalse();
		assertThat(GithubApiClient
			.isPermanent(error(HttpStatus.FORBIDDEN, remaining, "{\"message\": \"Resource not accessible by integration\"}")))
			.as("권한 없음은 그대로 같은 답일 거절")
			.isTrue();
	}

	private static HttpClientErrorException error(HttpStatus status, HttpHeaders headers) {
		return error(status, headers, "");
	}

	private static HttpClientErrorException error(HttpStatus status, HttpHeaders headers, String body) {
		return HttpClientErrorException.create(status, status.getReasonPhrase(), headers,
				body.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);
	}

}
