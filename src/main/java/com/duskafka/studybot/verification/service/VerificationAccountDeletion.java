package com.duskafka.studybot.verification.service;

import com.duskafka.studybot.auth.AccountDeletionFollowUp;
import com.duskafka.studybot.auth.AccountDeletionParticipant;
import com.duskafka.studybot.auth.AccountDeletionPhase;
import com.duskafka.studybot.auth.AccountToDelete;
import com.duskafka.studybot.verification.persistence.SelfReportRepository;
import com.duskafka.studybot.verification.persistence.SolveRecordRepository;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 계정 삭제의 verification 단계 (5.16 '풀이 기록 삭제', security.md 9.8, 결정 제안서 011). 수동 인증(증거 링크·메모)은 풀이 기록을
 * 가리키므로 먼저 지우고, 그다음 풀이 기록을 지운다. 센 풀이는 앞 단계(progress)가 이미 지웠다.
 */
@Component
@RequiredArgsConstructor
class VerificationAccountDeletion implements AccountDeletionParticipant {

	private final SelfReportRepository selfReports;

	private final SolveRecordRepository solveRecords;

	@Override
	public AccountDeletionPhase phase() {
		return AccountDeletionPhase.SOLVES;
	}

	@Override
	@Transactional(propagation = Propagation.MANDATORY)
	public Optional<AccountDeletionFollowUp> erase(AccountToDelete account) {
		long userId = account.userId();
		this.selfReports.deleteByUserId(userId);
		this.solveRecords.deleteByUserId(userId);
		return Optional.empty();
	}

}
