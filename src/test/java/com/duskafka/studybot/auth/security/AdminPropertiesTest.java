package com.duskafka.studybot.auth.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

/**
 * 관리자 GitHub ID 허용 목록의 설정 묶기 (결정 제안서 012). 운영 설정은 {@code ${STUDYBOT_ADMIN_GITHUB_IDS:}}라 환경 변수가 없으면 빈 문자열이
 * 온다. 그때 관리자가 없어야 한다 (기본이 닫힘).
 */
class AdminPropertiesTest {

	@Test
	@DisplayName("S15: 환경 변수가 비어 있거나 설정이 없으면 관리자가 없다")
	void emptyMeansNoAdmins() {
		assertThat(bind(Map.of("studybot.admin.github-ids", "")).githubIds()).isEmpty();
		assertThat(bind(Map.of()).githubIds()).isEmpty();
	}

	@Test
	@DisplayName("S15: 쉼표로 구분한 숫자 ID를 받는다")
	void commaSeparatedIds() {
		assertThat(bind(Map.of("studybot.admin.github-ids", "101, 202")).githubIds()).containsExactly(101L, 202L);
	}

	private static AdminProperties bind(Map<String, String> properties) {
		return new Binder(new MapConfigurationPropertySource(properties)).bindOrCreate("studybot.admin",
				AdminProperties.class);
	}

}
