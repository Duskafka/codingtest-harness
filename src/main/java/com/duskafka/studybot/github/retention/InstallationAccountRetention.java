package com.duskafka.studybot.github.retention;

import com.duskafka.studybot.github.persistence.GithubInstallationRepository;
import java.time.Clock;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 삭제된 GitHub App 설치의 계정 값 보관 기간 (security.md 9.8 '설치 삭제 뒤 30일', data-model 4.3 'GitHub 연결 테이블', S15 만들 것 6).
 * 삭제 시각({@code deleted_at}) 기준 30일이 지난 설치의 계정 값 네 개와 {@code user_id}를 비운다. 가입하지 않은 사람의 값일 수 있다.
 * 행(설치 ID·상태·시각)과 그 설치를 가리키는 연결 행은 남긴다. 남는 값은 개인정보가 아니고, 연결 행의 FK가 그대로여야 한다.
 */
@Component
@RequiredArgsConstructor
class InstallationAccountRetention {

	static final Duration RETENTION = Duration.ofDays(30);

	private final GithubInstallationRepository installations;

	private final Clock clock;

	/** @return 이번에 비운 행 수 */
	@Transactional
	int clearExpired() {
		return this.installations.clearAccountsDeletedBefore(this.clock.instant().minus(RETENTION));
	}

}
