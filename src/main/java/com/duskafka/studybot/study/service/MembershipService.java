package com.duskafka.studybot.study.service;

import com.duskafka.studybot.common.error.ConflictException;
import com.duskafka.studybot.common.error.NotFoundException;
import com.duskafka.studybot.study.StudyAccess;
import com.duskafka.studybot.study.StudyClosingErrors;
import com.duskafka.studybot.study.StudyMember;
import com.duskafka.studybot.study.persistence.Membership;
import com.duskafka.studybot.study.persistence.MembershipRepository;
import com.duskafka.studybot.study.persistence.Study;
import com.duskafka.studybot.study.persistence.StudyRepository;
import java.time.Clock;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 스터디 탈퇴 (S05 만들 것 7, R14, 5.16 '스터디 탈퇴')와 멤버 내보내기 (S23 만들 것 1). */
@Service
@RequiredArgsConstructor
public class MembershipService {

	/** 방장 자신을 내보내려 함 (409 {@code code}). */
	public static final String OWNER_CANNOT_BE_REMOVED = "OWNER_CANNOT_BE_REMOVED";

	private final StudyAccess studyAccess;

	private final StudyRepository studyRepository;

	private final MembershipRepository membershipRepository;

	private final ClosingState closingState;

	private final Clock clock;

	/**
	 * 탈퇴한다. {@code left_at}을 남기고 그 시각이 속한 스터디 일까지 판정한다 (R14). 원장(P2)은 지우지 않는다.
	 * 방장은 위임한 뒤에만 탈퇴할 수 있다 (409). 스터디 행을 잠가 위임과 차례로 실행한다 (결정 제안서 006).
	 */
	@Transactional
	public void leave(long studyId, long userId) {
		this.studyRepository.findByIdForUpdate(studyId)
			.orElseThrow(() -> new NotFoundException("스터디를 찾을 수 없어요."));
		StudyMember me = this.studyAccess.requireMember(studyId, userId);
		if (me.isOwner()) {
			throw new ConflictException("방장은 다른 멤버에게 방장을 넘긴 뒤에 탈퇴할 수 있어요.");
		}
		Membership membership = this.membershipRepository.findByStudyIdAndUserIdAndLeftAtIsNull(studyId, userId)
			.orElseThrow(() -> new NotFoundException("스터디를 찾을 수 없어요."));
		membership.leave(this.clock.instant());
	}

	/**
	 * 방장이 멤버를 내보낸다 (S23, R14). {@link #leave}와 같은 탈퇴 처리({@code left_at}, 그날까지 판정, 원장 보존)에 내보냈다는 표시가 더 남아 다시
	 * 가입할 수 없다. 스터디 행을 먼저 잠가 수락·위임·탈퇴와 차례로 실행한다 (결정 제안서 006).
	 *
	 * <ul>
	 * <li>멤버가 아니면 404, 방장이 아니면 403. 내보낼 사람이 지금 이 스터디의 멤버가 아니면 404 (T19).</li>
	 * <li>방장 자신은 409 {@value #OWNER_CANNOT_BE_REMOVED} (R14 '방장은 위임한 뒤에만 탈퇴').</li>
	 * <li>닫힌 스터디면 409 {@value StudyClosingErrors#STUDY_CLOSED} (사람이 정함 2026-12-23 S23 세션).</li>
	 * </ul>
	 */
	@Transactional
	public void remove(long studyId, long actorUserId, long targetUserId) {
		Study study = this.studyRepository.findByIdForUpdate(studyId)
			.orElseThrow(() -> new NotFoundException("스터디를 찾을 수 없어요."));
		this.studyAccess.requireOwner(studyId, actorUserId);
		Instant now = this.clock.instant();
		this.closingState.requireNotOver(study, now);
		if (targetUserId == actorUserId) {
			throw new ConflictException(OWNER_CANNOT_BE_REMOVED, "방장은 내보낼 수 없어요.");
		}
		Membership membership = this.membershipRepository.findByStudyIdAndUserIdAndLeftAtIsNull(studyId, targetUserId)
			.orElseThrow(() -> new NotFoundException("이 스터디의 멤버가 아니에요."));
		membership.remove(now);
	}

}
