package com.duskafka.studybot.study.service;

import com.duskafka.studybot.auth.AccountDeletionFollowUp;
import com.duskafka.studybot.auth.AccountDeletionParticipant;
import com.duskafka.studybot.auth.AccountDeletionPhase;
import com.duskafka.studybot.auth.AccountToDelete;
import com.duskafka.studybot.common.error.ConflictException;
import com.duskafka.studybot.study.persistence.Membership;
import com.duskafka.studybot.study.persistence.MembershipRepository;
import com.duskafka.studybot.study.persistence.StudyRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 계정 삭제의 study 단계 (5.16 '모든 스터디 탈퇴 처리', 결정 제안서 011). 탈퇴하지 않은 모든 스터디에서 탈퇴한다. 방장인 스터디가 하나라도
 * 있으면 409로 거절해 계정 삭제 전체를 되돌린다 (R14 '방장은 위임한 뒤에만 탈퇴', S15 만들 것 1).
 *
 * <p>멤버십을 바꾸므로 스터디 행을 먼저 잠근다 (결정 제안서 006). 여러 스터디를 스터디 ID 순서로 잠가, 계정 삭제끼리 서로 기다리다 멈추지
 * 않는다. 방장인지는 잠근 뒤에 본다. 그래서 그사이 누가 이 사용자에게 방장을 넘겨도 놓치지 않는다.
 *
 * <p>탈퇴한 날은 R14대로 그날까지 판정한다. 멤버십 행과 멤버 일은 지우지 않는다(익명으로 남음).
 */
@Component
@RequiredArgsConstructor
class StudyAccountDeletion implements AccountDeletionParticipant {

	/** 방장인 스터디가 있어 탈퇴할 수 없음 (409 {@code code}). 응답의 {@code studyIds}에 그 스터디들을 담는다. */
	static final String OWNS_STUDY = "OWNS_STUDY";

	private final StudyRepository studyRepository;

	private final MembershipRepository membershipRepository;

	private final Clock clock;

	@Override
	public AccountDeletionPhase phase() {
		return AccountDeletionPhase.MEMBERSHIPS;
	}

	@Override
	@Transactional(propagation = Propagation.MANDATORY)
	public Optional<AccountDeletionFollowUp> erase(AccountToDelete account) {
		long userId = account.userId();
		List<Membership> memberships = new ArrayList<>();
		List<Long> ownedStudyIds = new ArrayList<>();
		for (long studyId : this.membershipRepository.findActiveStudyIds(userId)) {
			this.studyRepository.findByIdForUpdate(studyId);
			if (this.membershipRepository.lockActive(studyId, userId).isEmpty()) {
				continue;
			}
			Membership membership = this.membershipRepository.findByStudyIdAndUserIdAndLeftAtIsNull(studyId, userId)
				.orElseThrow(() -> new IllegalStateException("잠근 멤버십을 찾지 못했어요: study=" + studyId));
			if (membership.isOwner()) {
				ownedStudyIds.add(studyId);
			}
			memberships.add(membership);
		}
		if (!ownedStudyIds.isEmpty()) {
			ConflictException conflict = new ConflictException(OWNS_STUDY,
					"방장인 스터디가 있어요. 다른 멤버에게 방장을 넘긴 뒤 계정을 삭제할 수 있어요.");
			conflict.getBody().setProperty("studyIds", List.copyOf(ownedStudyIds));
			throw conflict;
		}
		Instant now = this.clock.instant();
		memberships.forEach(membership -> membership.leave(now));
		return Optional.empty();
	}

}
