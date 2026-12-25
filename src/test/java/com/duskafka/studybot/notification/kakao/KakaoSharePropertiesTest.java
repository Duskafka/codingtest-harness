package com.duskafka.studybot.notification.kakao;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

/** S29: 카카오톡 공유 결과 설정 (infra.md 9.6). 키는 실제 카카오 앱과 관계없는 값이다. */
class KakaoSharePropertiesTest {

	@ParameterizedTest
	@NullSource
	@ValueSource(strings = { "", "  " })
	@DisplayName("S29: 키가 없거나 비어 있으면 기능이 꺼진 서버다")
	void blankKeyDisablesTheFeature(String key) {
		assertThat(new KakaoShareProperties(key).enabled()).isFalse();
	}

	@Test
	@DisplayName("S29: 키가 있으면 켜지고, 문자열로 바꿔도 키가 드러나지 않는다")
	void keyIsMasked() {
		KakaoShareProperties properties = new KakaoShareProperties("test-key");

		assertThat(properties.enabled()).isTrue();
		assertThat(properties.toString()).doesNotContain("test-key").contains("***");
	}

}
