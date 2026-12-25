package com.duskafka.studybot.discord.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** S30: 디스코드 계정을 잇는 1회용 코드의 모양 (만들 것 3). */
class LinkCodesTest {

	private final LinkCodes codes = new LinkCodes();

	@Test
	@DisplayName("S30: 코드는 헷갈리는 글자(0·O, 1·I·L, U)를 뺀 8자이고 네 글자씩 끊어 보여 준다")
	void codesAreReadable() {
		for (int i = 0; i < 200; i++) {
			assertThat(this.codes.newCode()).matches("[2-9A-HJKMNP-TV-Z]{4}-[2-9A-HJKMNP-TV-Z]{4}");
		}
	}

	@Test
	@DisplayName("S30: 코드는 매번 다르다")
	void codesDiffer() {
		Set<String> seen = new HashSet<>();
		for (int i = 0; i < 1000; i++) {
			seen.add(this.codes.newCode());
		}
		assertThat(seen).hasSize(1000);
	}

	@ParameterizedTest
	@ValueSource(strings = { "ABCD-2345", "abcd-2345", "ABCD2345", "abcd2345", " ABCD-2345 ", "ABCD 2345", "AB-CD-23-45" })
	@DisplayName("S30: 소문자로 치거나 줄표를 빼거나 빈칸이 섞여도 같은 코드다")
	void typedCodesAreNormalized(String typed) {
		assertThat(this.codes.hashOf(typed)).contains(this.codes.hashOf("ABCD-2345").orElseThrow());
	}

	@ParameterizedTest
	@ValueSource(strings = { "", " ", "-", "ABCD-234", "ABCD-23456", "ABCD-234O", "ABCD-2341", "ABCD-234I", "가나다라-2345",
			"ABCD_2345" })
	@DisplayName("S30: 코드가 될 수 없는 글자면 찾아보지 않는다")
	void impossibleCodesAreRejected(String typed) {
		assertThat(this.codes.hashOf(typed)).isEmpty();
	}

	@ParameterizedTest
	@CsvSource({ "ABCD-2345, ABCD-2346", "ABCD-2345, BACD-2345" })
	@DisplayName("S30: 다른 코드는 해시가 다르다")
	void differentCodesHaveDifferentHashes(String one, String other) {
		assertThat(this.codes.hashOf(one).orElseThrow()).hasSize(32).isNotEqualTo(this.codes.hashOf(other).orElseThrow());
	}

}
