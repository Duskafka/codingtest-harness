package com.duskafka.studybot.discord.webhook;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.SignatureException;
import java.security.spec.X509EncodedKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * 디스코드가 보낸 상호작용인지 Ed25519 서명으로 확인한다 (T24, 5.15). 디스코드는 타임스탬프와 본문을 이은 바이트에 서명해서
 * {@code X-Signature-Ed25519}로 보낸다
 * (<a href="https://docs.discord.com/developers/interactions/overview">디스코드 문서</a>). 타임스탬프가 지금과 {@link #TOLERANCE}보다 많이
 * 다르면 서명이 맞아도 거절한다. 엿들은 요청을 나중에 다시 보내지 못하게 하려는 것이다. 문서에는 얼마나 오래된 것을 거절하라는 말이 없어 우리가 정했다
 * (결정 제안서 023).
 */
final class DiscordSignatureVerifier {

	static final Duration TOLERANCE = Duration.ofMinutes(5);

	private static final String ALGORITHM = "Ed25519";

	private static final int KEY_BYTES = 32;

	private static final int SIGNATURE_BYTES = 64;

	/**
	 * 32바이트 공개키 앞에 붙이면 X.509(SubjectPublicKeyInfo)가 되는 바이트. 디스코드는 원본 32바이트를 hex로 주는데 {@code KeyFactory}는 X.509만
	 * 읽는다 (<a href="https://www.rfc-editor.org/rfc/rfc8410#section-4">RFC 8410 4장</a>).
	 */
	private static final byte[] X509_PREFIX = HexFormat.of().parseHex("302a300506032b6570032100");

	/** 1970년부터의 초. 2286년까지는 10자리다. */
	private static final Pattern EPOCH_SECONDS = Pattern.compile("[0-9]{1,10}");

	private final PublicKey publicKey;

	private final Clock clock;

	/**
	 * @param publicKeyHex 개발자 포털의 Public Key
	 * @throws IllegalStateException 공개키의 형식이 틀렸을 때. 앱이 뜨지 않게 해서, 모든 명령이 401로 거절되는 채로 도는 일을 막는다
	 */
	DiscordSignatureVerifier(String publicKeyHex, Clock clock) {
		this.publicKey = publicKeyOf(publicKeyHex);
		this.clock = clock;
	}

	/**
	 * @param signatureHex {@code X-Signature-Ed25519}. 없으면 {@code null}
	 * @param timestamp {@code X-Signature-Timestamp}. 없으면 {@code null}
	 * @param body 받은 그대로의 본문 바이트
	 * @return 디스코드가 방금 보낸 것이면 참
	 */
	boolean verify(@Nullable String signatureHex, @Nullable String timestamp, byte[] body) {
		if (signatureHex == null || timestamp == null || !isRecent(timestamp)) {
			return false;
		}
		byte[] signature = parseSignature(signatureHex);
		if (signature == null) {
			return false;
		}
		try {
			Signature verifier = verifierOf(this.publicKey);
			verifier.update(timestamp.getBytes(StandardCharsets.US_ASCII));
			verifier.update(body);
			return verifier.verify(signature);
		}
		catch (SignatureException ex) {
			// 길이는 맞지만 Ed25519 서명이 될 수 없는 값이다
			return false;
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("Ed25519 서명을 확인할 수 없어요", ex);
		}
	}

	private boolean isRecent(String timestamp) {
		if (!EPOCH_SECONDS.matcher(timestamp).matches()) {
			return false;
		}
		Duration age = Duration.between(Instant.ofEpochSecond(Long.parseLong(timestamp)), this.clock.instant());
		return age.abs().compareTo(TOLERANCE) <= 0;
	}

	private static byte @Nullable [] parseSignature(String hex) {
		if (hex.length() != SIGNATURE_BYTES * 2) {
			return null;
		}
		try {
			return HexFormat.of().parseHex(hex);
		}
		catch (IllegalArgumentException ex) {
			return null;
		}
	}

	private static PublicKey publicKeyOf(String hex) {
		try {
			byte[] raw = HexFormat.of().parseHex(hex.strip());
			if (raw.length != KEY_BYTES) {
				throw malformedKey(null);
			}
			byte[] x509 = new byte[X509_PREFIX.length + KEY_BYTES];
			System.arraycopy(X509_PREFIX, 0, x509, 0, X509_PREFIX.length);
			System.arraycopy(raw, 0, x509, X509_PREFIX.length, KEY_BYTES);
			PublicKey key = KeyFactory.getInstance(ALGORITHM).generatePublic(new X509EncodedKeySpec(x509));
			// KeyFactory는 곡선 위의 점인지 보지 않는다. 첫 명령이 아니라 지금 알 수 있게 한 번 써 본다
			verifierOf(key);
			return key;
		}
		catch (IllegalArgumentException | GeneralSecurityException ex) {
			throw malformedKey(ex);
		}
	}

	private static Signature verifierOf(PublicKey key) throws GeneralSecurityException {
		Signature verifier = Signature.getInstance(ALGORITHM);
		verifier.initVerify(key);
		return verifier;
	}

	private static IllegalStateException malformedKey(@Nullable Exception cause) {
		return new IllegalStateException(
				"DISCORD_PUBLIC_KEY(studybot.discord.commands.public-key)는 디스코드 개발자 포털의 Public Key(hex 64자)여야 해요. 명령을 쓰지 않으면 비워 두세요",
				cause);
	}

}
