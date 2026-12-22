package com.duskafka.studybot.appeal.service;

import com.duskafka.studybot.appeal.persistence.AppealRepository;
import com.duskafka.studybot.appeal.persistence.AppealRow;
import com.duskafka.studybot.auth.AccountDeletionFollowUp;
import com.duskafka.studybot.auth.AccountDeletionParticipant;
import com.duskafka.studybot.auth.AccountDeletionPhase;
import com.duskafka.studybot.auth.AccountToDelete;
import com.duskafka.studybot.auth.UserDirectory;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 계정 삭제의 appeal 단계 (S22 만들 것 8, 5.16, 9.8, 결정 제안서 011).
 *
 * <ol>
 * <li>이 사용자가 신청자나 대상인 이의를 ID 순서로 모두 잠근다.</li>
 * <li>그 가운데 열린 이의를 {@code EXPIRED}로 닫으며 아래 두 값도 함께 비운다 (사람이 정함 2026-12-22 S22 세션 "바로
 * 닫기"). 신청자가 다른 사람이면 그 사람에게 알린다. 그 사람도 지금 계정을 삭제하고 있으면 알리지 않는다. 기다리면 두 삭제가 서로 막는다.</li>
 * <li>이 사용자가 낸 나머지 이의에서 사유와 증거 링크를 지운다.</li>
 * <li>나머지 이의에서 곧 지워질 이 사용자의 수동 인증과의 연결을 비운다.</li>
 * </ol>
 *
 * <p>행과 결정 시각, 정정된 판정과 원장은 남긴다. 신청자·대상·결정자 이름은 사용자 행이 익명이 되면서 함께 익명이 된다.
 */
@Component
@RequiredArgsConstructor
class AppealAccountDeletion implements AccountDeletionParticipant {

	private final AppealRepository appeals;

	private final UserDirectory userDirectory;

	private final AppealCloser closer;

	private final Clock clock;

	@Override
	public AccountDeletionPhase phase() {
		return AccountDeletionPhase.APPEALS;
	}

	@Override
	@Transactional(propagation = Propagation.MANDATORY)
	public Optional<AccountDeletionFollowUp> erase(AccountToDelete account) {
		long userId = account.userId();
		List<Long> locked = this.appeals.lockAllAbout(userId);
		if (locked.isEmpty()) {
			return Optional.empty();
		}
		Instant now = this.clock.instant();
		for (AppealRow appeal : this.appeals.findOpenRows(locked)) {
			boolean notifyApplicant = appeal.requestedBy() != userId
					&& this.userDirectory.tryHoldActive(appeal.requestedBy());
			this.closer.expireForDeletedUser(appeal, userId, now, notifyApplicant);
		}
		this.appeals.eraseReasonsOf(userId);
		this.appeals.unlinkSelfReportsOf(userId);
		return Optional.empty();
	}

}
