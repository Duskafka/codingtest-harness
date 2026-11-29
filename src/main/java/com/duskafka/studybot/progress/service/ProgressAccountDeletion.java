package com.duskafka.studybot.progress.service;

import com.duskafka.studybot.auth.AccountDeletionFollowUp;
import com.duskafka.studybot.auth.AccountDeletionParticipant;
import com.duskafka.studybot.auth.AccountDeletionPhase;
import com.duskafka.studybot.auth.AccountToDelete;
import com.duskafka.studybot.progress.persistence.StudyDaySolveRepository;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 계정 삭제의 progress 단계 (5.16, 결정 제안서 011). 센 풀이({@code study_day_solves})는 풀이 기록을 가리키므로(FK) 풀이 기록보다 먼저
 * 지운다. 멤버 일(판정 결과, 센 수, 면제권)은 남긴다. 다른 멤버의 정산과 탈퇴한 날의 판정(R14)이 그 행을 쓴다. 판정은 저장된 센 수를 보므로
 * 센 풀이를 지워도 결과가 바뀌지 않는다.
 */
@Component
@RequiredArgsConstructor
class ProgressAccountDeletion implements AccountDeletionParticipant {

	private final StudyDaySolveRepository studyDaySolves;

	@Override
	public AccountDeletionPhase phase() {
		return AccountDeletionPhase.STUDY_DAYS;
	}

	@Override
	@Transactional(propagation = Propagation.MANDATORY)
	public Optional<AccountDeletionFollowUp> erase(AccountToDelete account) {
		long userId = account.userId();
		this.studyDaySolves.deleteByUserId(userId);
		return Optional.empty();
	}

}
