package com.duskafka.studybot.ledger.service;

import com.duskafka.studybot.auth.AccountDeletionFollowUp;
import com.duskafka.studybot.auth.AccountDeletionParticipant;
import com.duskafka.studybot.auth.AccountDeletionPhase;
import com.duskafka.studybot.auth.AccountToDelete;
import com.duskafka.studybot.ledger.persistence.LedgerEntryRepository;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 계정 삭제의 ledger 단계 (5.16, 결정 제안서 011). 당사자의 원장 줄에 방장이 쓴 메모를 지운다. 메모는 자유 글이라 이름 같은 개인정보가 들어 있을 수
 * 있다 (사람이 정함 2026-12-22 S20 세션 "메모 칸만 지우기"). 줄과 금액은 다른 멤버의 정산에 필요해서 익명으로 남긴다 (R14, 9.8).
 *
 * <p>이 사용자가 방장으로서 남의 줄에 쓴 메모와, 남의 줄 메모에 적힌 이 사용자의 이름은 지우지 않는다. 앞의 것은 그 줄의 정산 근거이고, 뒤의 것은
 * 자유 글이라 찾을 수 없다 (결정 제안서 016).
 */
@Component
@RequiredArgsConstructor
class LedgerAccountDeletion implements AccountDeletionParticipant {

	/** 음수 정정은 메모가 있어야 해서(V15 CHECK) 비우는 대신 이 문구로 바꾼다. */
	static final String ERASED_MEMO = "계정 삭제로 지운 메모";

	private final LedgerEntryRepository entries;

	@Override
	public AccountDeletionPhase phase() {
		return AccountDeletionPhase.LEDGER;
	}

	@Override
	@Transactional(propagation = Propagation.MANDATORY)
	public Optional<AccountDeletionFollowUp> erase(AccountToDelete account) {
		this.entries.eraseMemosAbout(account.userId(), ERASED_MEMO);
		return Optional.empty();
	}

}
