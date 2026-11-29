package com.duskafka.studybot.auth.security;

import java.util.List;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 관리자 설정 ({@code studybot.admin.*}, S15 만들 것 5, 결정 제안서 012). 연결은 main {@code application.yaml}에 있다.
 *
 * @param githubIds {@code /admin/**}를 쓸 수 있는 GitHub 숫자 사용자 ID. 비어 있으면 관리자가 없다 (기본, 설정을 빠뜨려도 열리지 않음).
 * 로그인 이름이 아니라 바뀌지 않는 숫자 ID다
 */
@ConfigurationProperties("studybot.admin")
public record AdminProperties(@DefaultValue List<Long> githubIds) {

	public AdminProperties {
		githubIds = List.copyOf(githubIds);
	}

	Set<Long> githubIdSet() {
		return Set.copyOf(this.githubIds);
	}

	@Override
	public String toString() {
		return "AdminProperties[githubIds=" + this.githubIds.size() + "개]";
	}

}
