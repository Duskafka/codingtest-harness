package com.duskafka.studybot.discord.link;

import com.duskafka.studybot.auth.AccountDeletionFollowUp;
import com.duskafka.studybot.auth.AccountDeletionParticipant;
import com.duskafka.studybot.auth.AccountDeletionPhase;
import com.duskafka.studybot.auth.AccountToDelete;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 계정 삭제의 discord 단계 (5.16, 결정 제안서 011). 디스코드 연결과 아직 쓰지 않은 연결 코드를 지운다. 9.8은 연결을 해제할 때 지우라고만 적었고, 계정을
 * 삭제할 때도 지우는 것은 사람이 정했다 (2026-12-25 S30 세션 "함께 지우기"). 5.16·9.8에는 아직 없어 S30 PR 스펙 변경 제안이다.
 *
 * <p>계정 삭제가 사용자 행을 먼저 잠그고 오므로, 그사이 {@code /연결}을 치면 삭제가 끝난 뒤 없는 코드로 거절된다.
 */
@Component
@RequiredArgsConstructor
class DiscordAccountDeletion implements AccountDeletionParticipant {

	private final DiscordLinkRepository repository;

	@Override
	public AccountDeletionPhase phase() {
		return AccountDeletionPhase.DISCORD;
	}

	@Override
	@Transactional(propagation = Propagation.MANDATORY)
	public Optional<AccountDeletionFollowUp> erase(AccountToDelete account) {
		this.repository.deleteCode(account.userId());
		this.repository.deleteLink(account.userId());
		return Optional.empty();
	}

}
