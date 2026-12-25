package com.duskafka.studybot.notification.kakao;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.Base64;
import java.util.Optional;
import javax.crypto.KDF;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.HKDFParameterSpec;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * 공유 카드에 넣는 서명한 토큰 (5.9 '공유 결과 웹훅', 결정 제안서 022 '토큰'). 화면이 카카오톡으로 공유할 때 콜백 인자로 함께 보내고,
 * 카카오의 웹훅으로 돌아온다. 콜백 인자는 브라우저가 보내는 값이라 카카오가 보낸 웹훅이어도 믿을 수 없다. 이 서버가 그 스터디의 방장에게
 * 준 토큰이 맞을 때만 센다 (T19).
 *
 * <p>모양은 {@code v1.(스터디 ID).(스터디 일).(서명)}이다. 서명은 앞부분의 HMAC-SHA256(base64url)이고, 서명 키는 대표 어드민 키에서
 * HKDF로 뽑는다 (<a href="https://openjdk.org/jeps/510">JEP 510</a>). 그래서 키를 바꾸면 전에 준 토큰은 맞지 않는다. 이름과 로그인명은
 * 넣지 않는다 (9.8).
 */
@Component
public class KakaoShareTokens {

	private static final String VERSION = "v1";

	private static final String MAC_ALGORITHM = "HmacSHA256";

	/** 대표 어드민 키를 다른 일에 쓰는 키와 섞이지 않게 하는 이름표 (HKDF의 info). */
	private static final byte[] KEY_INFO = "studybot kakao share callback v1".getBytes(StandardCharsets.US_ASCII);

	private static final int KEY_BYTES = 32;

	private final @Nullable SecretKey signingKey;

	KakaoShareTokens(KakaoShareProperties properties) {
		String adminKey = properties.primaryAdminKey();
		this.signingKey = adminKey != null && properties.enabled() ? deriveSigningKey(adminKey) : null;
	}

	/**
	 * 이 스터디와 날의 토큰. 서버에 키가 없으면 {@code null}이다. 그 스터디의 방장에게만 준다. 방장인지는 부르는 쪽이 확인한다.
	 */
	public @Nullable String issue(long studyId, LocalDate studyDay) {
		if (this.signingKey == null) {
			return null;
		}
		String content = VERSION + "." + studyId + "." + studyDay;
		return content + "." + sign(this.signingKey, content);
	}

	/** 이 서버가 준 토큰이면 공유한 스터디와 날. 고쳤거나 다른 키로 서명했으면 빈 값이다. */
	Optional<SharedDay> verify(String token) {
		int signatureDot = token.lastIndexOf('.');
		if (this.signingKey == null || signatureDot < 0) {
			return Optional.empty();
		}
		String content = token.substring(0, signatureDot);
		byte[] expected = sign(this.signingKey, content).getBytes(StandardCharsets.US_ASCII);
		byte[] actual = token.substring(signatureDot + 1).getBytes(StandardCharsets.UTF_8);
		if (!MessageDigest.isEqual(expected, actual)) {
			return Optional.empty();
		}
		// 서명이 맞으면 issue가 만든 글자 그대로라 나눠도 된다
		String[] parts = content.split("\\.");
		return Optional.of(new SharedDay(Long.parseLong(parts[1]), LocalDate.parse(parts[2])));
	}

	private static SecretKey deriveSigningKey(String adminKey) {
		try {
			return KDF.getInstance("HKDF-SHA256")
				.deriveKey(MAC_ALGORITHM, HKDFParameterSpec.ofExtract()
					.addIKM(adminKey.getBytes(StandardCharsets.UTF_8))
					.thenExpand(KEY_INFO, KEY_BYTES));
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("공유 카드 토큰의 서명 키를 만들 수 없어요", ex);
		}
	}

	private static String sign(SecretKey key, String content) {
		try {
			Mac mac = Mac.getInstance(MAC_ALGORITHM);
			mac.init(key);
			byte[] signature = mac.doFinal(content.getBytes(StandardCharsets.UTF_8));
			return Base64.getUrlEncoder().withoutPadding().encodeToString(signature);
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("공유 카드 토큰에 서명할 수 없어요", ex);
		}
	}

}
