package com.duskafka.studybot.study.service;

import com.duskafka.studybot.auth.UserDirectory;
import com.duskafka.studybot.common.error.ConflictException;
import com.duskafka.studybot.common.error.GoneException;
import com.duskafka.studybot.common.error.NotFoundException;
import com.duskafka.studybot.study.MembershipRole;
import com.duskafka.studybot.study.StudyAccess;
import com.duskafka.studybot.study.StudyClosingErrors;
import com.duskafka.studybot.study.StudyMode;
import com.duskafka.studybot.study.persistence.Invitation;
import com.duskafka.studybot.study.persistence.InvitationRepository;
import com.duskafka.studybot.study.persistence.Membership;
import com.duskafka.studybot.study.persistence.MembershipRepository;
import com.duskafka.studybot.study.persistence.Season;
import com.duskafka.studybot.study.persistence.SeasonRepository;
import com.duskafka.studybot.study.persistence.Study;
import com.duskafka.studybot.study.persistence.StudyRepository;
import com.duskafka.studybot.study.persistence.StudyRule;
import com.duskafka.studybot.study.persistence.StudyRuleRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 초대 만들기·철회·미리보기·수락 (S05 만들 것 5·6·8, 5.1).
 *
 * <p>없는 토큰은 404, 있지만 쓸 수 없는 토큰(만료·철회·사용 횟수 소진, 닫힌 스터디)은 410이다 (S05 PR 판단 기록, 닫힌 스터디는 S15 후속).
 * 미리보기는 닫힌 스터디도 막지 않는다 (수락만 막음).
 * 철회 엔드포인트는 사람이 만들기로 정했다 (2026-11-23, S05 세션 "DELETE 엔드포인트 추가").
 */
@Service
@RequiredArgsConstructor
public class InvitationService {

	static final String NOT_FOUND_DETAIL = "초대를 찾을 수 없어요.";

	/** 방장이 내보낸 사람의 수락 (409 {@code code}, R14, S23). */
	public static final String REMOVED_FROM_STUDY = "REMOVED_FROM_STUDY";

	/** 쓸 수 있는 초대가 한도만큼 있어 더 만들 수 없음 (409 {@code code}, {@link StudyLimits#USABLE_INVITATIONS_PER_STUDY}). */
	static final String INVITATION_LIMIT_REACHED = "INVITATION_LIMIT_REACHED";

	private final StudyAccess studyAccess;

	private final StudyRepository studyRepository;

	private final StudyRuleRepository ruleRepository;

	private final SeasonRepository seasonRepository;

	private final MembershipRepository membershipRepository;

	private final ClosingState closingState;

	private final InvitationRepository invitationRepository;

	private final InvitationTokens tokens;

	private final Clock clock;

	private final UserDirectory userDirectory;

	private final StudyCountLimit studyCountLimit;

	/**
	 * 초대를 만든다 (권한: 방장). 혼자 쓰기 스터디는 초대할 수 없다 (R15, 409). 닫기를 예약했거나 닫힌 스터디도 초대할 수 없다 (409, 사람이 정함
	 * 2026-12-23 S23 세션). 쓸 수 있는 초대가 이미 한도만큼 있으면 409다. 토큰 원문은 돌려주는 값에만 있다.
	 *
	 * <p>스터디 행을 잠근 뒤 권한을 본다 (결정 제안서 006과 같은 방식). 위임과 겹쳐도 옛 방장의 링크가 남지 않고, {@link #revokeAll}과 겹쳐도
	 * 먼저 만든 링크는 함께 꺼진다.
	 * @param maxUses 사용 횟수 (1~{@value StudyLimits#MAX_INVITATION_USES})
	 */
	@Transactional
	public CreatedInvitation create(long studyId, long actorUserId, int maxUses) {
		// 초대가 만든 사람을 가리켜서 사용자 행도 잡는다. 계정 삭제(사용자 행 → 스터디 행)와 순서를 맞춰 스터디 행보다 먼저 잡는다 (결정 제안서 011 '잠금').
		this.userDirectory.requireActive(actorUserId);
		Study study = this.studyRepository.findByIdForUpdate(studyId)
			.orElseThrow(() -> new NotFoundException("스터디를 찾을 수 없어요."));
		this.studyAccess.requireOwner(studyId, actorUserId);
		if (study.getMode() == StudyMode.SOLO) {
			throw new ConflictException("혼자 쓰기 스터디에서는 초대할 수 없어요.");
		}
		Instant now = this.clock.instant();
		this.closingState.requireNotClosing(study, now);
		if (this.invitationRepository.countUsable(studyId, now) >= StudyLimits.USABLE_INVITATIONS_PER_STUDY) {
			throw new ConflictException(INVITATION_LIMIT_REACHED, "쓸 수 있는 초대 링크가 이미 " + StudyLimits.USABLE_INVITATIONS_PER_STUDY
					+ "개 있어요. 전에 만든 링크를 쓰거나, 스터디 설정에서 초대 링크를 모두 끈 뒤 새로 만들어 주세요.");
		}
		String token = this.tokens.newToken();
		Invitation invitation = this.invitationRepository.save(new Invitation(studyId, this.tokens.hash(token),
				now.plus(StudyLimits.INVITATION_TTL), maxUses, actorUserId, now));
		return new CreatedInvitation(invitation.getId(), token, invitation.getExpiresAt(), invitation.getMaxUses());
	}

	/** 초대를 철회한다 (권한: 방장). 다른 스터디의 초대 ID면 404. 이미 철회했으면 그대로 둔다. */
	@Transactional
	public void revoke(long studyId, long actorUserId, long invitationId) {
		this.studyAccess.requireOwner(studyId, actorUserId);
		Invitation invitation = this.invitationRepository.findByIdAndStudyIdForUpdate(invitationId, studyId)
			.orElseThrow(() -> new NotFoundException(NOT_FOUND_DETAIL));
		invitation.revoke(this.clock.instant());
	}

	/**
	 * 이 스터디의 초대를 모두 철회한다 (권한: 방장, 사람이 정함 2026-12-26). 토큰 원문을 저장하지 않아 어떤 링크를 나눴는지 보여 줄 수 없으니, 하나를 고르지
	 * 않고 모두 끈다. 끌 초대가 없어도 성공이다. 닫기를 예약했거나 닫힌 스터디에서도 된다.
	 */
	@Transactional
	public void revokeAll(long studyId, long actorUserId) {
		this.studyRepository.findByIdForUpdate(studyId)
			.orElseThrow(() -> new NotFoundException("스터디를 찾을 수 없어요."));
		this.studyAccess.requireOwner(studyId, actorUserId);
		this.invitationRepository.revokeAll(studyId, this.clock.instant());
	}

	/** 초대 미리보기 (권한: 공개). 가입 전에 규칙 요약을 보여 준다 (5.1 '주의할 것'). */
	@Transactional(readOnly = true)
	public InvitationPreview preview(String token) {
		Invitation invitation = find(token);
		Instant now = this.clock.instant();
		requireUsable(invitation, now);
		if (invitation.isUsedUp()) {
			throw new GoneException("사용 횟수를 다 쓴 초대예요.");
		}
		Study study = this.studyRepository.findById(invitation.getStudyId())
			.orElseThrow(() -> new NotFoundException(NOT_FOUND_DETAIL));
		List<StudyRule> rules = this.ruleRepository.findByStudyIdOrderByEffectiveFromAsc(study.getId());
		LocalDate today = StudyTimeline.calendar(rules, study.zoneId()).studyDayOf(now);
		// 가입하면 다음 스터디 일부터 판정하는데, 그날부터 예정된 변경이 적용될 수 있어 예정된 변경도 보여 준다
		// (5.1 '가입 전에 규칙을 보여줘야', 사람이 정함 2026-11-24 "예정 변경도 보여 줌").
		StudyRule rule = StudyTimeline.ruleOn(rules, today);
		Season season = StudyTimeline.seasonOn(this.seasonRepository.findByStudyIdOrderBySeqAsc(study.getId()), today);
		return new InvitationPreview(invitation.getId(), study, rule, StudyTimeline.upcoming(rules, rule), season,
				invitation.getExpiresAt());
	}

	/**
	 * 초대를 수락한다 (권한: 로그인, 5.1 처리 순서 3).
	 *
	 * <ol>
	 * <li>스터디 행을 쓰기 잠금으로 읽는다 (결정 제안서 006). 같은 스터디의 수락이 차례로 실행돼서 초대가 여러 개여도 정원을
	 * 넘지 않고, 같은 사람이 동시에 두 번 눌러도 멤버십이 하나다.</li>
	 * <li>이미 멤버면 그대로 성공이다. 사용 횟수를 쓰지 않는다 (5.1 '이미 멤버면 그대로 성공').</li>
	 * <li>만료·철회면 410. 잠금 뒤 최신 사용 횟수로 소진이면 410. 그다음 방장이 내보낸 사람이면 409 {@value #REMOVED_FROM_STUDY}, 닫기를 예약한
	 * 스터디면 409 {@value StudyClosingErrors#STUDY_CLOSING} (R14, S23), 정원이 찼으면 409. 링크 자체를 쓸 수 없는 경우를
	 * 정원보다 먼저 알린다 (CodeRabbit PR #11 리뷰). 마지막으로 이 사람이 하는 스터디가 이미 한도만큼 있으면 409다 ({@link StudyCountLimit}).</li>
	 * <li>사용 횟수는 {@code used_count < max_uses} 조건부 UPDATE로 늘린다 (5.1 '정원 동시성'). 같은 UPDATE가 철회·만료도
	 * 다시 봐서, 초대를 읽은 뒤 철회가 커밋돼도 그 초대로는 가입하지 못한다. 바뀐 행이 없으면 410.</li>
	 * <li>판정은 가입 다음 스터디 일부터다 (R14).</li>
	 * </ol>
	 */
	@Transactional
	public AcceptedInvitation accept(String token, long userId) {
		// 탈퇴한 사용자의 행을 새로 남기지 않는다. 계정 삭제와 겹치면 삭제가 끝날 때까지 기다렸다가 401 (S15 후속, PR #39 열린 질문 6).
		this.userDirectory.requireActiveInTurn(userId);
		Invitation invitation = find(token);
		long studyId = invitation.getStudyId();
		Study study = this.studyRepository.findByIdForUpdate(studyId)
			.orElseThrow(() -> new NotFoundException(NOT_FOUND_DETAIL));
		Instant now = this.clock.instant();
		// 닫힌 스터디의 초대는 쓸 수 없는 초대다 (5.16, 사람이 정함 2026-11-29 "닫는 상태 CLOSED 추가"). 닫히는 날이 끝났으면 판정 전이어도 닫힌
		// 것으로 본다 (S23). 스터디 행을 잠근 뒤에 봐서, 마지막 멤버의 계정 삭제와 겹쳐도 삭제가 먼저면 410, 수락이 먼저면 삭제가 409다.
		if (this.closingState.isOver(study, now)) {
			throw new GoneException("닫힌 스터디의 초대예요.");
		}
		Optional<Membership> existing = this.membershipRepository.findActive(studyId, userId, now);
		if (existing.isPresent()) {
			return AcceptedInvitation.of(existing.get());
		}
		requireUsable(invitation, now);
		if (this.invitationRepository.findCurrentUsedCount(invitation.getId()) >= invitation.getMaxUses()) {
			throw new GoneException("사용 횟수를 다 쓴 초대예요.");
		}
		if (this.membershipRepository.existsByStudyIdAndUserIdAndRemovedTrue(studyId, userId)) {
			throw new ConflictException(REMOVED_FROM_STUDY, "방장이 내보낸 스터디라 다시 가입할 수 없어요.");
		}
		if (study.getClosingDay() != null) {
			throw StudyClosingErrors.closing();
		}
		if (this.membershipRepository.countActive(studyId, now) >= StudyLimits.CAPACITY) {
			throw new ConflictException("정원(" + StudyLimits.CAPACITY + "명)이 찼어요.");
		}
		this.studyCountLimit.requireRoom(userId, now);
		if (this.invitationRepository.incrementUsedCount(invitation.getId(), now) == 0) {
			// 다 썼거나, 앞에서 읽은 뒤에 철회·만료됐다 (조건부 UPDATE가 최신 행으로 다시 본다).
			throw new GoneException("더는 쓸 수 없는 초대예요.");
		}
		Membership membership = this.membershipRepository
			.save(new Membership(studyId, userId, MembershipRole.MEMBER, now, judgedFrom(study, now)));
		return AcceptedInvitation.of(membership);
	}

	/**
	 * 가입 다음 스터디 일 (R14, 5.1 처리 순서 3). 규칙 버전에 걸친 달력으로 센다 (기준 시각이 바뀌는 새 기수 첫날 포함, R2).
	 * 스터디가 시작하기 전에 가입해도 그대로다. 시작 전 날은 기수 밖이라 판정 대상이 아니다 (R9, OD-07). 판정하는 쪽(S09·S12)이
	 * 기수도 함께 본다.
	 */
	private LocalDate judgedFrom(Study study, Instant joinedAt) {
		return StudyTimeline
			.calendar(this.ruleRepository.findByStudyIdOrderByEffectiveFromAsc(study.getId()), study.zoneId())
			.nextStudyDayOf(joinedAt);
	}

	private Invitation find(String token) {
		return this.tokens.hashIfWellFormed(token)
			.flatMap(this.invitationRepository::findByTokenHash)
			.orElseThrow(() -> new NotFoundException(NOT_FOUND_DETAIL));
	}

	private static void requireUsable(Invitation invitation, Instant now) {
		if (invitation.isRevoked()) {
			throw new GoneException("철회된 초대예요.");
		}
		if (invitation.isExpiredAt(now)) {
			throw new GoneException("만료된 초대예요.");
		}
	}

	/**
	 * 만든 초대.
	 * @param id 초대 ID (철회할 때 쓴다)
	 * @param token 토큰 원문. 이때만 보여 준다
	 * @param expiresAt 만료 시각
	 * @param maxUses 사용 횟수
	 */
	public record CreatedInvitation(long id, String token, Instant expiresAt, int maxUses) {
	}

	/**
	 * 초대 미리보기.
	 * @param study 스터디
	 * @param currentRule 지금 적용되는 규칙 버전
	 * @param upcomingRules 아직 적용되지 않은 예정 버전 (적용 시작일 순서)
	 * @param currentSeason 지금 기수
	 * @param expiresAt 초대 만료 시각
	 */
	public record InvitationPreview(long invitationId, Study study, StudyRule currentRule, List<StudyRule> upcomingRules,
			Season currentSeason, Instant expiresAt) {

		public InvitationPreview {
			upcomingRules = List.copyOf(upcomingRules);
		}

	}

	/**
	 * 수락 결과. 이미 멤버였어도 같은 모양이다.
	 * @param studyId 스터디 ID
	 * @param role 역할
	 * @param judgedFrom 판정을 시작하는 스터디 일
	 */
	public record AcceptedInvitation(long studyId, MembershipRole role, LocalDate judgedFrom) {

		static AcceptedInvitation of(Membership membership) {
			return new AcceptedInvitation(membership.getStudyId(), membership.getRole(), membership.getJudgedFrom());
		}

	}

}
