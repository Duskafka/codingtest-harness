package com.duskafka.studybot.study.persistence;

import com.duskafka.studybot.study.MembershipRole;
import com.duskafka.studybot.study.StudyMember;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * 멤버십 (data-model.md 4.3 {@code memberships}, R14). 탈퇴하면 {@code leftAt}을 채우고 행은 남긴다.
 * 다시 가입하면 새 행을 만든다 (탈퇴하지 않은 행에만 걸리는 부분 UNIQUE).
 *
 * <p>이어가기에서 그만하면 기수의 마지막 날이 끝나는 시각을 미리 {@code leftAt}에 남긴다 (S27, 결정 제안서 020). 그래서 {@code leftAt}이 있어도
 * 그 시각이 아직 오지 않았으면 멤버다. 지금 멤버인지는 {@link #isActive}로 본다.
 */
@Entity
@Table(name = "memberships")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Membership {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "study_id", nullable = false)
	private Long studyId;

	@Column(name = "user_id", nullable = false)
	private Long userId;

	@Enumerated(EnumType.STRING)
	@Column(name = "role", nullable = false)
	private MembershipRole role;

	@Column(name = "joined_at", nullable = false)
	private Instant joinedAt;

	/** 판정을 시작하는 스터디 일 (R14: 가입 다음 스터디 일). */
	@Column(name = "judged_from", nullable = false)
	private LocalDate judgedFrom;

	/**
	 * 탈퇴한 시각. 그 시각이 속한 스터디 일까지 판정한다 (R14, 5.16). {@link #lastDay}가 있으면 그날이 끝나는 시각이라 아직 오지 않았을 수 있고,
	 * 판정은 {@link #lastDay}까지다.
	 */
	@Column(name = "left_at")
	private @Nullable Instant leftAt;

	/**
	 * 이어가기에서 그만한 기수의 마지막 날 (R14 '이어가기에서 그만한 멤버', S27, V21). 그만한 멤버십에만 있다. 스스로 탈퇴했거나 내보냈으면
	 * {@code null}이다.
	 */
	@Column(name = "last_day")
	private @Nullable LocalDate lastDay;

	/** 방장이 내보냈는지 (S23, V19). 참이면 이 사람은 이 스터디에 다시 가입할 수 없다 (R14). */
	@Column(name = "removed", nullable = false)
	private boolean removed;

	public Membership(long studyId, long userId, MembershipRole role, Instant joinedAt, LocalDate judgedFrom) {
		this.studyId = studyId;
		this.userId = userId;
		this.role = Objects.requireNonNull(role, "role");
		this.joinedAt = Objects.requireNonNull(joinedAt, "joinedAt");
		this.judgedFrom = Objects.requireNonNull(judgedFrom, "judgedFrom");
	}

	public boolean isOwner() {
		return this.role == MembershipRole.OWNER;
	}

	/**
	 * 지금 멤버인지: 탈퇴하지 않았거나, 이어가기에서 그만하기로 했고 마지막 날이 아직 끝나지 않았다 (S27). 스스로 나가거나 내보낸 멤버는 {@code leftAt}이
	 * {@code now}보다 뒤여도(서버 시계가 어긋남) 이미 나간 것이다. {@code MembershipRepository#ACTIVE}와 같은 조건이다.
	 */
	public boolean isActive(Instant now) {
		return this.leftAt == null || (this.lastDay != null && this.leftAt.isAfter(now));
	}

	/** 지나간 그 시각에 멤버였는지. 가입하기 전인지는 보지 않는다. 지금 멤버인지는 {@link #isActive}다. */
	public boolean wasMemberAt(Instant at) {
		return this.leftAt == null || this.leftAt.isAfter(at);
	}

	/**
	 * 스터디 일 하루([{@code startsAt}, {@code endsAt})) 동안 멤버였는지: 그날이 끝나기 전에 가입했고 그날이 시작하기 전에 탈퇴하지 않았다. 탈퇴한
	 * 시각이 속한 스터디 일까지 판정하기 때문이다 (R14). 이어가기에서 그만한 멤버는 그 예외라, 탈퇴한 시각에 시작하는 다음 기수 첫날에는 멤버가 아니다.
	 * {@code MembershipRepository#findMembersDuring}과 같은 조건이다.
	 */
	public boolean isMemberDuring(Instant startsAt, Instant endsAt) {
		if (!this.joinedAt.isBefore(endsAt)) {
			return false;
		}
		return wasMemberAt(startsAt) || (this.lastDay == null && startsAt.equals(this.leftAt));
	}

	/**
	 * 탈퇴한다. 방장은 먼저 위임해야 한다 (R14). 그 확인은 부르는 쪽이 한다. 이어가기에서 그만해 마지막 날이 끝나면 탈퇴하기로 했더라도, 그 전에 스스로
	 * 나가면 지금 탈퇴한 것이 된다 (S27, 결정 제안서 020).
	 */
	public void leave(Instant at) {
		Objects.requireNonNull(at, "at");
		if (!isActive(at)) {
			throw new IllegalStateException("이미 탈퇴한 멤버십이에요");
		}
		this.leftAt = at;
		this.lastDay = null;
	}

	/**
	 * 이어가기에서 그만한다 (R13, R14, S27). 마지막 날이 끝나는 시각에 탈퇴한 것이 된다. 그때까지는 아직 멤버다.
	 *
	 * @param seasonLastDay 그만하는 기수의 마지막 스터디 일
	 * @param endsAt 그날이 끝나는 시각 (= 다음 기수 첫날이 시작하는 시각)
	 */
	public void stopAfter(LocalDate seasonLastDay, Instant endsAt) {
		this.lastDay = Objects.requireNonNull(seasonLastDay, "seasonLastDay");
		this.leftAt = Objects.requireNonNull(endsAt, "endsAt");
	}

	/** 이어가기에서 그만하기로 한 것을 되돌린다. 그만하기로 하지 않았으면 그대로다. 마지막 날이 끝나기 전에만 부른다 (S27). */
	public void continueOn() {
		if (this.lastDay != null) {
			this.lastDay = null;
			this.leftAt = null;
		}
	}

	/** 이어가기에서 그만하기로 했는지, 또는 그만해서 탈퇴했는지 (S27). */
	public boolean isStopped() {
		return this.lastDay != null;
	}

	/** 방장이 내보낸다. 탈퇴와 같고({@link #leave}), 다시 가입할 수 없다는 표시가 더 남는다 (R14, S23). */
	public void remove(Instant at) {
		leave(at);
		this.removed = true;
	}

	public void promoteToOwner() {
		this.role = MembershipRole.OWNER;
	}

	public void demoteToMember() {
		this.role = MembershipRole.MEMBER;
	}

	public StudyMember toStudyMember() {
		return new StudyMember(this.studyId, this.userId, this.role, this.judgedFrom);
	}

}
