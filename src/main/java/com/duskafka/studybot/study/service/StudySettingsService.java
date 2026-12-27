package com.duskafka.studybot.study.service;

import com.duskafka.studybot.auth.UserDirectory;
import com.duskafka.studybot.common.error.BadRequestException;
import com.duskafka.studybot.common.error.ConflictException;
import com.duskafka.studybot.common.error.NotFoundException;
import com.duskafka.studybot.study.StudyAccess;
import com.duskafka.studybot.study.persistence.InvitationRepository;
import com.duskafka.studybot.study.persistence.Membership;
import com.duskafka.studybot.study.persistence.MembershipRepository;
import com.duskafka.studybot.study.persistence.Study;
import com.duskafka.studybot.study.persistence.StudyChangeHistory;
import com.duskafka.studybot.study.persistence.StudyRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 이름 변경과 방장 위임 (S05 만들 것 3, api.md 4.4 {@code PATCH /api/studies/{id}}, 권한: 방장). */
@Service
@RequiredArgsConstructor
public class StudySettingsService {

	/** 위임할 사람이 이 스터디의 (탈퇴하지 않은) 멤버가 아님. 탈퇴한 사용자도 같다. */
	private static final String NOT_A_MEMBER_DETAIL = "위임할 사람이 이 스터디의 멤버가 아니에요.";

	/** 이어가기에서 그만하기로 한 멤버에게 방장을 넘기려 함 (409 {@code code}, S27). */
	public static final String MEMBER_STOPPING = "MEMBER_STOPPING";

	private final StudyAccess studyAccess;

	private final StudyRepository studyRepository;

	private final MembershipRepository membershipRepository;

	private final StudyChangeHistory changeHistory;

	private final InvitationRepository invitationRepository;

	private final UserDirectory userDirectory;

	private final Clock clock;

	/**
	 * 이름을 바꾸거나 방장을 위임한다. 둘 다 없으면 400.
	 *
	 * <p>스터디 행을 잠근 뒤 권한을 본다 (결정 제안서 006). 같은 스터디의 수락·위임·탈퇴가 차례로 실행돼서, 위임하는 사이에 상대가 탈퇴하는 일이 없다.
	 * 위임은 옛 방장을 멤버로 내린 뒤 새 방장을 올린다 (탈퇴하지 않은 방장은 스터디마다 하나, DB 부분 UNIQUE).
	 *
	 * <p>방장은 늘 다음 기수로 이어간다 (R13). 그래서 이어가기에서 그만하기로 한 멤버에게는 넘기지 않고 409 {@value #MEMBER_STOPPING}이다 (사람이
	 * 정함 2026-12-24 S27 세션 "위임을 거절").
	 *
	 * <p>위임은 누가 누구에게 언제 넘겼는지 같은 트랜잭션에서 남긴다 ({@link StudyChangeHistory}).
	 *
	 * <p>방장이 바뀌면 전에 만든 초대를 모두 철회한다 (사람이 정함 2026-12-26). 옛 방장이 나눈 링크를 새 방장은 볼 수 없기 때문이다.
	 *
	 * @param newName 새 이름 (앞뒤 공백을 뺀 값). 바꾸지 않으면 null
	 * @param newOwnerUserId 새 방장의 사용자 ID. 위임하지 않으면 null. 나 자신이면 바꾸지 않는다
	 */
	@Transactional
	public void update(long studyId, long actorUserId, @Nullable String newName, @Nullable Long newOwnerUserId) {
		// 옛 방장(위임 기록이 가리킴)과 새 방장의 사용자 행을 스터디 행보다 먼저 잡는다(FOR KEY SHARE). 계정 삭제(사용자 행 → 스터디 행)와 잠금 순서를 맞춰
		// 교착을 막는다. 거절은 권한을 본 뒤에 한다 (T19) (S15 후속, CodeRabbit PR #39 리뷰 5).
		boolean newOwnerActive = newOwnerUserId == null || newOwnerUserId == actorUserId
				|| this.userDirectory.holdAllActive(Set.of(actorUserId, newOwnerUserId)).contains(newOwnerUserId);
		Study study = this.studyRepository.findByIdForUpdate(studyId)
			.orElseThrow(() -> new NotFoundException("스터디를 찾을 수 없어요."));
		this.studyAccess.requireOwner(studyId, actorUserId);
		// 권한을 먼저 본다. 다른 스터디 ID에 빈 본문을 보내도 400이 아니라 404다 (T19).
		if (newName == null && newOwnerUserId == null) {
			throw new BadRequestException("바꿀 값(name 또는 ownerUserId)이 없어요.");
		}
		if (newName != null) {
			study.rename(newName);
		}
		if (newOwnerUserId != null && newOwnerUserId != actorUserId) {
			if (!newOwnerActive) {
				throw new BadRequestException(NOT_A_MEMBER_DETAIL);
			}
			delegate(study, actorUserId, newOwnerUserId);
		}
	}

	private void delegate(Study study, long actorUserId, long newOwnerUserId) {
		long studyId = study.getId();
		Instant now = this.clock.instant();
		Membership target = this.membershipRepository.findActive(studyId, newOwnerUserId, now)
			.orElseThrow(() -> new BadRequestException(NOT_A_MEMBER_DETAIL));
		Membership actor = this.membershipRepository.findActive(studyId, actorUserId, now)
			.orElseThrow(() -> new NotFoundException("스터디를 찾을 수 없어요."));
		if (target.isStopped()) {
			throw new ConflictException(MEMBER_STOPPING, "이번 기수까지만 하기로 한 멤버예요. 이 멤버가 이어가기로 바꾸면 방장을 넘길 수 있어요.");
		}
		actor.demoteToMember();
		this.membershipRepository.flush();
		target.promoteToOwner();
		study.changeOwner(newOwnerUserId);
		this.changeHistory.ownerChanged(studyId, actorUserId, newOwnerUserId, now);
		this.invitationRepository.revokeAll(studyId, now);
	}

}
