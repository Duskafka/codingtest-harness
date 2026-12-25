package com.duskafka.studybot.notification.kakao;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 카카오톡 공유 결과 설정 (S29, infra.md 9.6 '카카오 앱 대표 어드민 키', 결정 제안서 022).
 *
 * @param primaryAdminKey 카카오 앱의 대표 어드민 키. 카카오가 보낸 웹훅인지 확인하고 공유 카드 토큰의 서명 키를 뽑는 데만 쓴다. 앱 전체
 * 권한을 가진 비밀이라 환경 변수로만 받는다 ({@code KAKAO_PRIMARY_ADMIN_KEY}). 비어 있으면 앱은 뜨고 이 기능만 꺼진다
 */
@ConfigurationProperties("studybot.kakao")
public record KakaoShareProperties(@Nullable String primaryAdminKey) {

	/** 키가 있어서 공유 결과를 재는 서버인지. */
	public boolean enabled() {
		return this.primaryAdminKey != null && !this.primaryAdminKey.isBlank();
	}

	/** 비밀값이라 가린다. */
	@Override
	public String toString() {
		return "KakaoShareProperties[primaryAdminKey=" + (enabled() ? "***" : "(없음)") + "]";
	}

}
