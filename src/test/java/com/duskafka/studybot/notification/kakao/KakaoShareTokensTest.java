package com.duskafka.studybot.notification.kakao;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.Objects;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** S29: 공유 카드에 넣는 서명한 토큰 (결정 제안서 022 '토큰', T19). 키는 실제 카카오 앱과 관계없는 값이다. */
class KakaoShareTokensTest {

	private static final LocalDate DAY = LocalDate.of(2026, 12, 24);

	private final KakaoShareTokens tokens = tokensWithKey("test-key");

	@Test
	@DisplayName("S29: 준 토큰을 확인하면 스터디와 날이 나온다. 토큰에는 그 둘과 서명만 있다")
	void issuedTokenIsVerified() {
		String token = issue(this.tokens);

		assertThat(token).matches("v1\\.7\\.2026-12-24\\.[A-Za-z0-9_-]{43}");
		assertThat(this.tokens.verify(token)).contains(new SharedDay(7, DAY));
	}

	@ParameterizedTest
	@ValueSource(strings = { "v1.8.2026-12-24.", "v1.7.2026-12-25.", "v2.7.2026-12-24.", "v1.7.2026-12-24.1.",
			"v1.07.2026-12-24.", "" })
	@DisplayName("T19: 서명은 그대로 두고 스터디 ID나 날짜 같은 앞부분을 바꾸면 맞지 않는다")
	void t19AlteredContentIsRejected(String altered) {
		String token = issue(this.tokens);
		String signature = token.substring(token.lastIndexOf('.') + 1);

		assertThat(this.tokens.verify(altered + signature)).isEmpty();
	}

	@Test
	@DisplayName("T19: 서명을 한 글자라도 바꾸거나 자르거나 덧붙이면 맞지 않는다")
	void t19AlteredSignatureIsRejected() {
		String token = issue(this.tokens);
		int first = token.lastIndexOf('.') + 1;
		char other = token.charAt(first) == 'A' ? 'B' : 'A';

		assertThat(this.tokens.verify(token.substring(0, first) + other + token.substring(first + 1))).isEmpty();
		assertThat(this.tokens.verify(token.substring(0, token.length() - 1))).isEmpty();
		assertThat(this.tokens.verify(token.substring(0, first))).isEmpty();
		assertThat(this.tokens.verify(token + "=")).isEmpty();
	}

	@Test
	@DisplayName("S29: 키를 바꾸면 옛 키로 서명한 토큰은 맞지 않는다 (결정 022 '대표 어드민 키를 바꿀 때')")
	void tokenOfAnotherKeyIsRejected() {
		assertThat(tokensWithKey("new-key").verify(issue(this.tokens))).isEmpty();
	}

	@ParameterizedTest
	@ValueSource(strings = { "", ".", "...", "v1", "토큰이 아닌 글자", "v1.7.2026-12-24" })
	@DisplayName("S29: 토큰이 아닌 값은 맞지 않는다")
	void malformedTokenIsRejected(String value) {
		assertThat(this.tokens.verify(value)).isEmpty();
	}

	@Test
	@DisplayName("S29: 서버에 키가 없으면 토큰을 주지 않고, 돌아온 토큰도 모두 맞지 않는다")
	void withoutKeyNothingIsIssuedOrVerified() {
		KakaoShareTokens disabled = new KakaoShareTokens(new KakaoShareProperties(null));

		assertThat(disabled.issue(7, DAY)).isNull();
		assertThat(disabled.verify(issue(this.tokens))).isEmpty();
	}

	private static String issue(KakaoShareTokens tokens) {
		return Objects.requireNonNull(tokens.issue(7, DAY));
	}

	private static KakaoShareTokens tokensWithKey(String key) {
		return new KakaoShareTokens(new KakaoShareProperties(key));
	}

}
