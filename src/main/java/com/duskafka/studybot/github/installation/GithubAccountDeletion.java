package com.duskafka.studybot.github.installation;

import com.duskafka.studybot.auth.AccountDeletionFollowUp;
import com.duskafka.studybot.auth.AccountDeletionFollowUpResult;
import com.duskafka.studybot.auth.AccountDeletionParticipant;
import com.duskafka.studybot.auth.AccountDeletionPhase;
import com.duskafka.studybot.github.api.GithubApiClient;
import com.duskafka.studybot.github.api.GithubAppProperties;
import com.duskafka.studybot.github.persistence.GithubInstallation;
import com.duskafka.studybot.github.persistence.GithubInstallationRepository;
import com.duskafka.studybot.github.persistence.LinkedRepositoryRepository;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * 계정 삭제의 github 단계 (5.16, S15 만들 것 3, 결정 제안서 011). 연결 레포와 이 사용자에게 이은 설치 행을 지우고, 커밋 뒤 GitHub 쪽 설치를
 * API로 지운다.
 *
 * <ul>
 * <li>설치 행을 지우기 전에 설치 ID를 읽어 둔다. 이미 삭제된 설치({@code DELETED})는 GitHub에 없으니 부르지 않는다.</li>
 * <li>GitHub API는 커밋 뒤에 부른다. DB가 되돌아가면 설치만 사라지는 일을 피한다.</li>
 * <li>API가 실패하면 같은 요청 안에서 다시 시도하지 않는다. 탈퇴는 그대로 끝내고, 사용자가 직접 지울 곳(GitHub 설정의 설치 목록)을 안내한다
 * (S15 '판단 기록이 필요한 곳', PR 판단 기록). 404는 이미 없는 것이라 지운 것으로 본다.</li>
 * <li>지운 뒤 오는 {@code installation} deleted 웹훅은 처음 보는 설치로 처리된다 (계정 값 없는 행이 남음, S07).</li>
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
class GithubAccountDeletion implements AccountDeletionParticipant {

	/** 응답의 키 ({@code DELETE /api/me}). */
	static final String TARGET = "githubApp";

	/** GitHub 쪽 설치를 모두 지웠거나 이미 없었다. */
	static final String REMOVED = "REMOVED";

	/** 지울 설치가 없었다. */
	static final String NOT_INSTALLED = "NOT_INSTALLED";

	/** 지우지 못해 사용자가 직접 지워야 한다. */
	static final String MANUAL_REMOVAL_NEEDED = "MANUAL_REMOVAL_NEEDED";

	private final GithubInstallationRepository installations;

	private final LinkedRepositoryRepository linkedRepositories;

	private final GithubApiClient githubApiClient;

	private final GithubAppProperties appProperties;

	@Override
	public AccountDeletionPhase phase() {
		return AccountDeletionPhase.GITHUB;
	}

	@Override
	@Transactional(propagation = Propagation.MANDATORY)
	public Optional<AccountDeletionFollowUp> erase(long userId) {
		List<Long> toUninstall = this.installations.findByUserIdOrderByInstallationId(userId)
			.stream()
			.filter(installation -> !installation.isDeleted())
			.map(GithubInstallation::getInstallationId)
			.toList();
		this.linkedRepositories.deleteForAccountDeletion(userId);
		this.installations.deleteByUserId(userId);
		return Optional.of(() -> uninstall(toUninstall));
	}

	private AccountDeletionFollowUpResult uninstall(List<Long> installationIds) {
		if (installationIds.isEmpty()) {
			return new AccountDeletionFollowUpResult(TARGET, NOT_INSTALLED, null);
		}
		boolean failed = false;
		for (long installationId : installationIds) {
			try {
				this.githubApiClient.deleteInstallation(installationId);
			}
			catch (RuntimeException ex) {
				// 실패 원인은 GithubApiClient가 상태 코드·예외 종류만 남긴다. 탈퇴는 이미 커밋됐으니 안내로 끝낸다.
				log.warn("탈퇴한 사용자의 GitHub App 설치를 지우지 못해 직접 지우도록 안내해요: installation={}", installationId);
				failed = true;
			}
		}
		if (failed) {
			return new AccountDeletionFollowUpResult(TARGET, MANUAL_REMOVAL_NEEDED, manualRemovalUrl());
		}
		return new AccountDeletionFollowUpResult(TARGET, REMOVED, null);
	}

	/** 개인 계정에 설치한 GitHub App 목록 화면 (설정 → Applications → Installed GitHub Apps). */
	private String manualRemovalUrl() {
		return UriComponentsBuilder.fromUri(this.appProperties.webBaseUrl())
			.path("/settings/installations")
			.toUriString();
	}

}
