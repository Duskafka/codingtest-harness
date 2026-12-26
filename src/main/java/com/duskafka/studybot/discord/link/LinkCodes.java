package com.duskafka.studybot.discord.link;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * 디스코드 계정을 잇는 1회용 코드 (S30 만들 것 3, 5.15). 사람이 웹에서 보고 디스코드에 옮겨 치니 짧고 헷갈리는 글자가 없다. 30자 가운데 8자라
 * 6천억 가지가 넘고, {@code /연결}은 한 사람이 1분에 20번까지라 10분 안에 맞혀 볼 수 없다.
 *
 * <p>DB에는 SHA-256 해시만 둔다. 코드는 로그에 남기지 않는다.
 */
@Component
class LinkCodes {

	/** 0·O, 1·I·L, U(V와 비슷함)를 뺀 숫자와 대문자. */
	private static final String ALPHABET = "23456789ABCDEFGHJKMNPQRSTVWXYZ";

	private static final int LENGTH = 8;

	private static final Pattern FORMAT = Pattern.compile("[" + ALPHABET + "]{" + LENGTH + "}");

	/** 사람이 섞어 칠 수 있는 빈칸과 줄표. */
	private static final Pattern IGNORED = Pattern.compile("[\\s-]");

	private final SecureRandom random = new SecureRandom();

	/** 새 코드. 보여 줄 모양({@code ABCD-2345})이다. */
	String newCode() {
		StringBuilder code = new StringBuilder(LENGTH + 1);
		for (int i = 0; i < LENGTH; i++) {
			if (i == LENGTH / 2) {
				code.append('-');
			}
			code.append(ALPHABET.charAt(this.random.nextInt(ALPHABET.length())));
		}
		return code.toString();
	}

	/** 저장하고 찾을 때 쓰는 해시 (32바이트). 대소문자, 빈칸, 줄표는 가리지 않는다. 코드가 될 수 없는 글자면 빈 값이다. */
	Optional<byte[]> hashOf(String typed) {
		String code = IGNORED.matcher(typed).replaceAll("").toUpperCase(Locale.ROOT);
		if (!FORMAT.matcher(code).matches()) {
			return Optional.empty();
		}
		try {
			return Optional.of(MessageDigest.getInstance("SHA-256").digest(code.getBytes(StandardCharsets.US_ASCII)));
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("SHA-256을 쓸 수 없어요", ex);
		}
	}

}
