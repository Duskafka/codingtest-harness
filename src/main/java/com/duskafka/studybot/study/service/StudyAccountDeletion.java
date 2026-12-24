package com.duskafka.studybot.study.service;

import com.duskafka.studybot.auth.AccountDeletionFollowUp;
import com.duskafka.studybot.auth.AccountDeletionParticipant;
import com.duskafka.studybot.auth.AccountDeletionPhase;
import com.duskafka.studybot.auth.AccountToDelete;
import com.duskafka.studybot.common.error.ConflictException;
import com.duskafka.studybot.study.persistence.Membership;
import com.duskafka.studybot.study.persistence.MembershipRepository;
import com.duskafka.studybot.study.persistence.Study;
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
 * 계정 삭제의 study 단계 (5.16 '모든 스터디 탈퇴 처리', 결정 제안서 011). 탈퇴하지 않은 모든 스터디에서 탈퇴한다.
 *
 * <ul>
 * <li>다른 활성 멤버가 있는 스터디의 방장이면 409로 거절해 계정 삭제 전체를 되돌린다 (R14 '방장은 위임한 뒤에만 탈퇴', S15 만들 것 1).</li>
 * <li>다른 활성 멤버가 없는 스터디(혼자 쓰기 포함)의 방장은 위임할 사람이 없으니 그 스터디에서도 탈퇴하고, 그 스터디를 닫는다({@code CLOSED}).
 * 닫힌 스터디는 판정 배치·마감 전 알림이 건너뛰어, 아직 판정하지 않은 남은 날은 판정하지 않는다 (R14 예외, 5.16, 사람이 정함 2026-11-29
 * "다른 멤버 없으면 탈퇴 허용", "닫는 상태 CLOSED 추가", "바로 닫고 남은 날은 판정 안 함"). 닫기를 예약해 둔 스터디도 바로 닫는다. 이미 예약으로 닫힌
 * 스터디면 그대로 둔다 ({@link Study#closeNow}, S23).</li>
 * </ul>
 *
 * <p>멤버십을 바꾸므로 스터디 행을 먼저 잠근다 (결정 제안서 006). 여러 스터디를 스터디 ID 순서로 잠가, 계정 삭제끼리 서로 기다리다 멈추지
 * 않는다. 방장인지와 다른 활성 멤버 수는 잠근 뒤에 본다. 수락·위임·탈퇴도 같은 스터디 행을 먼저 잠그니(5.1 '정원 동시성'), 그사이 누가 이
 * 사용자에게 방장을 넘기거나 초대를 수락해도 놓치지 않는다.
 *
 * <p>그 밖의 스터디에서 탈퇴한 날은 R14대로 그날까지 판정한다. 멤버십 행과 멤버 일은 지우지 않는다(익명으로 남음).
 */
@Component
@RequiredArgsConstructor
class StudyAccountDeletion implements AccountDeletionParticipant {

	/** 다른 활성 멤버가 있는 스터디의 방장이라 탈퇴할 수 없음 (409 {@code code}). 응답의 {@code studyIds}에 그 스터디들을 담는다. */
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
		List<Study> studiesToClose = new ArrayList<>();
		List<Long> ownedStudyIds = new ArrayList<>();
		for (long studyId : this.membershipRepository.findActiveStudyIds(userId, this.clock.instant())) {
			Study study = this.studyRepository.findByIdForUpdate(studyId)
				.orElseThrow(() -> new IllegalStateException("멤버십의 스터디를 찾지 못했어요: study=" + studyId));
			// 잠금을 기다리는 사이 다른 멤버가 나갔을 수 있어 지금 시각을 잠근 뒤에 읽는다
			Instant lockedAt = this.clock.instant();
			if (this.membershipRepository.lockActive(studyId, userId, lockedAt).isEmpty()) {
				continue;
			}
			Membership membership = this.membershipRepository.findActive(studyId, userId, lockedAt)
				.orElseThrow(() -> new IllegalStateException("잠근 멤버십을 찾지 못했어요: study=" + studyId));
			if (membership.isOwner()) {
				if (this.membershipRepository.countActive(studyId, lockedAt) > 1) {
					ownedStudyIds.add(studyId);
				}
				else {
					studiesToClose.add(study);
				}
			}
			memberships.add(membership);
		}
		if (!ownedStudyIds.isEmpty()) {
			ConflictException conflict = new ConflictException(OWNS_STUDY,
					"다른 멤버가 있는 스터디의 방장이에요. 다른 멤버에게 방장을 넘긴 뒤 계정을 삭제할 수 있어요.");
			conflict.getBody().setProperty("studyIds", List.copyOf(ownedStudyIds));
			throw conflict;
		}
		Instant now = this.clock.instant();
		// 이어가기에서 그만하기로 한 멤버십의 마지막 날이 그사이 끝났으면 이미 그때 탈퇴한 것이다 (R14, S27)
		memberships.stream().filter(membership -> membership.isActive(now)).forEach(membership -> membership.leave(now));
		studiesToClose.forEach(Study::closeNow);
		return Optional.empty();
	}

}
