package com.duskafka.studybot.discord.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.duskafka.studybot.discord.DiscordInteractions;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Locale;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

/** T24: 디스코드 상호작용의 Ed25519 서명 확인 (S30, 5.15). 키는 테스트 안에서 만든 것이고 실제 디스코드 앱과 관계없다. */
class DiscordSignatureVerifierTest {

	private static final Instant NOW = Instant.parse("2026-12-25T08:00:00Z");

	private static final String TIMESTAMP = "1798185600";

	private static final String BODY = "{\"type\":1,\"data\":\"현황\"}";

	private static final KeyPair KEYS = DiscordInteractions.newKeyPair();

	private final DiscordSignatureVerifier verifier = verifierOf(DiscordInteractions.rawPublicKeyHex(KEYS), NOW);

	@Test
	@DisplayName("T24: 타임스탬프와 본문을 이은 것에 디스코드 앱의 키로 서명한 요청은 통과한다")
	void t24ValidSignaturePasses() {
		assertThat(verify(sign(TIMESTAMP, BODY), TIMESTAMP, BODY)).isTrue();
	}

	@Test
	@DisplayName("T24: Java가 아닌 구현(OpenSSL)이 만든 서명도 통과한다. 32바이트 공개키를 X.509로 바르게 감쌌는지 본다")
	void t24SignatureMadeByOpensslPasses() {
		// OpenSSL 3.0.13으로 한 번 만든 값. 개인키는 만든 뒤 지웠다
		String publicKey = "6544a41842a1ac44708ffce6b7bc0c322168f9751906a85d8e6ba4bd5be5b9bf";
		String signature = "3fb2dceb53180bce0b2b7fdd035cbd8456d7e7a527bc3bc78a2a742f279bf5d9"
				+ "820819e6390756de0e28c21e3f83ce0003e1a93a9afee126f9bf9f99567fd00c";

		assertThat(verifierOf(publicKey, NOW).verify(signature, TIMESTAMP, bytes("{\"type\":1}"))).isTrue();
		assertThat(verifierOf(publicKey, NOW).verify(signature, TIMESTAMP, bytes("{\"type\":2}"))).isFalse();
	}

	@Test
	@DisplayName("T24: 본문이나 타임스탬프를 바꾸거나 다른 키로 서명하면 거절한다")
	void t24AlteredRequestsAreRejected() {
		String signature = sign(TIMESTAMP, BODY);

		assertThat(verify(signature, TIMESTAMP, BODY + " ")).isFalse();
		assertThat(verify(signature, TIMESTAMP, BODY.replace("현황", "면제"))).isFalse();
		assertThat(verify(signature, "1798185601", BODY)).isFalse();
		assertThat(verify(DiscordInteractions.sign(DiscordInteractions.newKeyPair().getPrivate(), TIMESTAMP, BODY), TIMESTAMP,
				BODY)).isFalse();
	}

	@ParameterizedTest
	@ValueSource(longs = { -300, -1, 0, 1, 300 })
	@DisplayName("T24: 타임스탬프가 지금과 5분 안이면 통과한다")
	void t24RecentTimestampPasses(long secondsFromNow) {
		String timestamp = secondsFromNow(secondsFromNow);

		assertThat(verify(sign(timestamp, BODY), timestamp, BODY)).isTrue();
	}

	@ParameterizedTest
	@ValueSource(longs = { -301, 301, -86_400, 86_400 })
	@DisplayName("T24: 서명이 맞아도 타임스탬프가 5분보다 오래됐거나 앞서면 거절한다")
	void t24OldTimestampIsRejected(long secondsFromNow) {
		String timestamp = secondsFromNow(secondsFromNow);

		assertThat(verify(sign(timestamp, BODY), timestamp, BODY)).isFalse();
	}

	@ParameterizedTest
	@NullSource
	@ValueSource(strings = { "", " ", "모름", "00", "zz" })
	@DisplayName("T24: 서명이 없거나 hex 64바이트가 아니면 거절한다")
	void t24MalformedSignatureIsRejected(@Nullable String signature) {
		assertThat(verify(signature, TIMESTAMP, BODY)).isFalse();
	}

	@Test
	@DisplayName("T24: 서명의 길이가 다르면 거절한다")
	void t24SignatureOfAnotherLengthIsRejected() {
		String signature = sign(TIMESTAMP, BODY);

		assertThat(verify(signature.substring(2), TIMESTAMP, BODY)).isFalse();
		assertThat(verify(signature + "00", TIMESTAMP, BODY)).isFalse();
		assertThat(verify(signature.substring(1), TIMESTAMP, BODY)).isFalse();
	}

	@ParameterizedTest
	@NullSource
	@ValueSource(strings = { "", " ", "모름", "-1", "+1798185600", " 1798185600", "1798185600.0", "0x6B2D2F00",
			"99999999999999999999", "1798185600000" })
	@DisplayName("T24: 타임스탬프가 없거나 초 단위 숫자가 아니면 서명이 맞아도 거절한다")
	void t24MalformedTimestampIsRejected(@Nullable String timestamp) {
		assertThat(verify(sign(String.valueOf(timestamp), BODY), timestamp, BODY)).isFalse();
	}

	@Test
	@DisplayName("S30: 공개키는 대문자 hex여도 받는다")
	void upperCaseKeyIsAccepted() {
		String key = DiscordInteractions.rawPublicKeyHex(KEYS).toUpperCase(Locale.ROOT);

		assertThat(verifierOf(key, NOW).verify(sign(TIMESTAMP, BODY), TIMESTAMP, bytes(BODY))).isTrue();
	}

	@ParameterizedTest
	@ValueSource(strings = { "공개키", "00", "6544a41842a1ac44708ffce6b7bc0c322168f9751906a85d8e6ba4bd5be5b9",
			"6544a41842a1ac44708ffce6b7bc0c322168f9751906a85d8e6ba4bd5be5b9bf00",
			"zz44a41842a1ac44708ffce6b7bc0c322168f9751906a85d8e6ba4bd5be5b9bf",
			// 길이는 맞지만 Ed25519 곡선 위의 점이 아니다
			"0200000000000000000000000000000000000000000000000000000000000000" })
	@DisplayName("S30: 공개키가 틀리면 앱이 뜨지 않게 만들 때 실패한다. 모든 명령이 401로 거절되는 상태로 뜨지 않는다")
	void malformedKeyFailsAtStartup(String key) {
		assertThatThrownBy(() -> verifierOf(key, NOW)).isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("DISCORD_PUBLIC_KEY");
	}

	private boolean verify(@Nullable String signature, @Nullable String timestamp, String body) {
		return this.verifier.verify(signature, timestamp, bytes(body));
	}

	private static DiscordSignatureVerifier verifierOf(String publicKeyHex, Instant now) {
		return new DiscordSignatureVerifier(publicKeyHex, Clock.fixed(now, ZoneOffset.UTC));
	}

	private static String sign(String timestamp, String body) {
		return DiscordInteractions.sign(KEYS.getPrivate(), timestamp, body);
	}

	private static String secondsFromNow(long seconds) {
		return Long.toString(NOW.plus(Duration.ofSeconds(seconds)).getEpochSecond());
	}

	private static byte[] bytes(String text) {
		return text.getBytes(StandardCharsets.UTF_8);
	}

}
