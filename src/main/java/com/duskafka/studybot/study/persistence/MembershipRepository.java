package com.duskafka.studybot.study.persistence;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * 멤버십 조회. '탈퇴하지 않은 멤버십'은 {@link #ACTIVE}다. {@code now}는 부르는 쪽이 주입된 {@code Clock}으로 읽어 넘긴다. 한 스터디에 탈퇴하지
 * 않은 멤버십은 사용자마다 하나다: 초대 수락이 스터디 행을 잠그고 이미 멤버인지 본다 (결정 제안서 006).
 */
public interface MembershipRepository extends JpaRepository<Membership, Long> {

	/**
	 * 탈퇴하지 않은(지금 멤버인) 멤버십의 조건 (JPQL, 별칭 {@code m}). 이어가기에서 그만하면 마지막 날이 끝나는 시각을 미리 {@code left_at}에 남겨서, 그
	 * 전까지는 {@code left_at}이 있어도 멤버다 (S27, 결정 제안서 020). {@link Membership#isActive}와 같은 조건이다.
	 */
	String ACTIVE = " (m.leftAt is null or (m.lastDay is not null and m.leftAt > :now)) ";

	/** {@link #ACTIVE}와 같은 조건 (SQL). */
	String ACTIVE_SQL = " (left_at is null or (last_day is not null and left_at > :now)) ";

	/** 스터디의 탈퇴하지 않은 멤버십. 없으면 그 사람은 멤버가 아니다. */
	@Query("select m from Membership m where m.studyId = :studyId and m.userId = :userId and" + ACTIVE)
	Optional<Membership> findActive(@Param("studyId") long studyId, @Param("userId") long userId,
			@Param("now") Instant now);

	/**
	 * 스터디의 탈퇴하지 않은 멤버십 행을 잠그고 ID를 돌려준다 ({@code SELECT ... FOR UPDATE}). 없으면 빈 값이다. 면제권 사용·취소가 이 사용자의
	 * 면제권 계산을 한 줄로 세우는 데 쓴다 (5.7 '마지막 면제권 경쟁', S11). 쓰기 트랜잭션 안에서 부른다.
	 */
	@Query(value = "select id from studybot.memberships where study_id = :studyId and user_id = :userId and" + ACTIVE_SQL
			+ "for update", nativeQuery = true)
	Optional<Long> lockActive(@Param("studyId") long studyId, @Param("userId") long userId, @Param("now") Instant now);

	/** 스터디의 탈퇴하지 않은 멤버십, ID 순서 (이어가기 질문을 받을 멤버, S27). */
	@Query("select m from Membership m where m.studyId = :studyId and" + ACTIVE + "order by m.id")
	List<Membership> findAllActive(@Param("studyId") long studyId, @Param("now") Instant now);

	/** 스터디의 탈퇴하지 않은 멤버의 사용자 ID, 멤버십 ID 순서 (규칙 변경 알림 S13 만들 것 4, 지난 날 현황의 {@code active} S16). */
	@Query("select m.userId from Membership m where m.studyId = :studyId and" + ACTIVE + "order by m.id")
	List<Long> findActiveUserIds(@Param("studyId") long studyId, @Param("now") Instant now);

	/** 이 사람들의 탈퇴하지 않은 멤버십 중 활성 스터디의 것, 스터디·멤버십 ID 순서 (두 번째 알림, S28). */
	@Query("""
			select m from Membership m join Study s on s.id = m.studyId
			where m.userId in :userIds and s.status = com.duskafka.studybot.study.persistence.StudyStatus.ACTIVE and"""
			+ ACTIVE + "order by m.studyId, m.id")
	List<Membership> findActiveInActiveStudies(@Param("userIds") Collection<Long> userIds, @Param("now") Instant now);

	/** 스터디의 멤버였던 적이 있는 사람마다 한 줄. 지금 멤버가 먼저, 그다음 처음 멤버십 ID 순서 (원장, S20). */
	@Query(value = "select user_id as \"userId\", bool_or" + ACTIVE_SQL + "as \"active\" from studybot.memberships"
			+ " where study_id = :studyId group by user_id order by bool_or" + ACTIVE_SQL + "desc, min(id)",
			nativeQuery = true)
	List<MemberEver> findMembersEver(@Param("studyId") long studyId, @Param("now") Instant now);

	/** 스터디의 멤버였던 적이 있는 사람. */
	interface MemberEver {

		long getUserId();

		/** 지금 멤버인지. */
		boolean getActive();

	}

	/** 이어가기에서 그만하기로 했고 아직 탈퇴하지 않은 멤버십, ID 순서 (S27). 닫기를 예약하면 이 탈퇴를 되돌린다 (결정 제안서 020). */
	@Query("""
			select m from Membership m
			where m.studyId = :studyId and m.lastDay is not null and m.leftAt > :now
			order by m.id
			""")
	List<Membership> findStopping(@Param("studyId") long studyId, @Param("now") Instant now);

	/** 방장이 이 사람을 이 스터디에서 내보낸 적이 있는지 (재가입 거절, R14, S23). */
	boolean existsByStudyIdAndUserIdAndRemovedTrue(long studyId, long userId);

	/** 스터디의 탈퇴하지 않은 멤버 수 (정원 검사, 5.1). */
	@Query("select count(m) from Membership m where m.studyId = :studyId and" + ACTIVE)
	long countActive(@Param("studyId") long studyId, @Param("now") Instant now);

	/** 이 사람이 하는 스터디 수: 탈퇴하지 않은 멤버십 중 아직 닫히지 않은 스터디의 것. 닫기를 예약한 스터디도 센다 (한 사람이 하는 스터디 수의 한도, security.md 9.7). */
	@Query("""
			select count(m) from Membership m join Study s on s.id = m.studyId
			where m.userId = :userId and s.status = com.duskafka.studybot.study.persistence.StudyStatus.ACTIVE and"""
			+ ACTIVE)
	long countActiveStudiesOf(@Param("userId") long userId, @Param("now") Instant now);

	/**
	 * 내 스터디 목록 (api.md 4.4 {@code GET /api/studies}). 탈퇴하지 않은 멤버십만, 최근에 가입한 것부터.
	 * 정렬은 쿼리에 고정한다. 요청의 정렬 값을 쿼리에 넣지 않는다.
	 */
	@Query(value = """
			select new com.duskafka.studybot.study.persistence.MyStudyRow(s.id, s.name, s.mode, m.role)
			from Membership m join Study s on s.id = m.studyId
			where m.userId = :userId and""" + ACTIVE + "order by m.joinedAt desc, m.id desc",
			countQuery = "select count(m) from Membership m where m.userId = :userId and" + ACTIVE)
	Page<MyStudyRow> findMyStudies(@Param("userId") long userId, @Param("now") Instant now, Pageable pageable);

	/**
	 * 한 사용자가 여러 스터디에 가진 멤버십 전부(탈퇴한 것 포함), ID 순서 (내 스터디 목록의 오늘, S16). 같은 날 탈퇴하고 다시 가입했으면
	 * 둘 다 나온다. 판정 여부는 오늘 현황과 같게 {@code StudyDays#rosterOf}로 합친다 (R14).
	 */
	List<Membership> findByUserIdAndStudyIdInOrderByIdAsc(long userId, Collection<Long> studyIds);

	/**
	 * 스터디 일 하나 동안 멤버였던 멤버십, ID 순서 (S10 현황). 그날이 끝나기 전에 가입했고({@code joined_at < endsAt}) 그날이 시작하기 전에
	 * 탈퇴하지 않은({@code left_at >= startsAt}) 것이다. 탈퇴한 시각이 속한 스터디 일까지 판정하기 때문이다 (R14). 이어가기에서 그만한 멤버는 그
	 * 예외다: 다음 기수 첫날이 시작하는 시각에 탈퇴하지만 그날은 판정하지 않는다 (R14, S27). {@link Membership#isMemberDuring}과 같은 조건이다.
	 *
	 * @param startsAt 그 스터디 일이 시작하는 시각
	 * @param endsAt 다음 스터디 일이 시작하는 시각
	 */
	@Query("""
			select m from Membership m
			where m.studyId = :studyId and m.joinedAt < :endsAt
				and (m.leftAt is null or m.leftAt > :startsAt or (m.leftAt = :startsAt and m.lastDay is null))
			order by m.id
			""")
	List<Membership> findMembersDuring(@Param("studyId") long studyId, @Param("startsAt") Instant startsAt,
			@Param("endsAt") Instant endsAt);

	/**
	 * 그 시각까지 탈퇴하지 않고 남아 있던 멤버십, ID 순서 (기수 완주, metrics.md 10.1). {@code at}은 기수의 마지막 날이 끝나는 시각이다. 이어가기에서
	 * 그만한 멤버는 바로 그 시각에 탈퇴하니 남은 것이다 (S27).
	 */
	@Query("""
			select m from Membership m
			where m.studyId = :studyId and m.joinedAt < :at and (m.leftAt is null or m.leftAt >= :at)
			order by m.id
			""")
	List<Membership> findRemainingUntil(@Param("studyId") long studyId, @Param("at") Instant at);

	/**
	 * 사용자의 탈퇴하지 않은 멤버십 중 풀이를 받을 수 있는 스터디의 것, 스터디·멤버십 ID 순서 (확인 대기 지정, S09·S10). 풀이를 받을 수 있는 스터디는
	 * 활성 스터디와, 방장의 예약으로 {@code closedSince}나 그 뒤에 닫힌 스터디다 (S23). 계정 삭제로 닫힌 스터디는 닫히는 날이 없어서 빠진다.
	 *
	 * <p>이어가기에서 그만해 {@code stoppedAfter} 뒤에 탈퇴한 멤버십도 준다. 받은 시각이 그 멤버십이 판정받는 날이나 마지막 날의 유예 안인지는 부르는 쪽이
	 * 규칙으로 본다 (R14 '이어가기에서 그만한 멤버', S27). 그래서 다시 가입한 스터디는 두 줄 이상일 수 있다.
	 *
	 * @param stoppedAfter 그만한 멤버십을 어디까지 볼지. 받은 시각에서 가장 긴 유예(R1)를 뺀 시각이다. 지나간 시각이라, 그만하기로 했고 아직 탈퇴하지 않은
	 * 멤버십도 이 시각 뒤에 탈퇴한다
	 * @param closedSince 닫힌 스터디를 어디까지 볼지. 오래전에 닫힌 스터디를 읽지 않으려는 것이고, 그날을 세는지는 부르는 쪽이 본다
	 */
	@Query("""
			select m from Membership m join Study s on s.id = m.studyId
			where m.userId = :userId
				and (m.leftAt is null or (m.lastDay is not null and m.leftAt > :stoppedAfter))
				and (s.status = com.duskafka.studybot.study.persistence.StudyStatus.ACTIVE or s.closingDay >= :closedSince)
			order by m.studyId, m.id
			""")
	List<Membership> findActiveForAssignment(@Param("userId") long userId,
			@Param("stoppedAfter") Instant stoppedAfter, @Param("closedSince") LocalDate closedSince);

	/**
	 * 그 시각에 유효했던 사용자의 멤버십({@code joined_at <= t < left_at}) 중 풀이를 받을 수 있는 스터디의 것, 스터디·멤버십 ID 순서 (늦게 처리한
	 * 풀이의 배정, R4, S18). 한 시각에 한 스터디의 멤버십은 하나다: 탈퇴한 시각 이후에만 다시 가입한다. 이어가기에서 그만해 {@code stoppedAfter} 뒤,
	 * 그 시각까지 탈퇴한 멤버십도 준다. 스터디와 그만한 멤버십을 고르는 조건은 {@link #findActiveForAssignment}와 같다.
	 */
	@Query("""
			select m from Membership m join Study s on s.id = m.studyId
			where m.userId = :userId and m.joinedAt <= :at
				and (m.leftAt is null or m.leftAt > :at or (m.lastDay is not null and m.leftAt > :stoppedAfter))
				and (s.status = com.duskafka.studybot.study.persistence.StudyStatus.ACTIVE or s.closingDay >= :closedSince)
			order by m.studyId, m.id
			""")
	List<Membership> findForAssignmentAt(@Param("userId") long userId, @Param("at") Instant at,
			@Param("stoppedAfter") Instant stoppedAfter, @Param("closedSince") LocalDate closedSince);

	/**
	 * 이 스터디의 탈퇴하지 않은 멤버십과, 이어가기에서 그만해 {@code stoppedAfter} 뒤에 탈퇴한 멤버십, ID 순서 (수동 인증, R7, R14, S27). 그만한 뒤 다시
	 * 가입했으면 두 줄이다.
	 *
	 * <p>그만한 멤버십은 스터디가 활성일 때만 준다. 모두 그만한 뒤 방장이 유예 중에 계정을 삭제하면 스터디가 바로 닫혀 마지막 날을 판정하지 않고, 풀이도 세지
	 * 않는다 (R4 '닫힌 스터디', R14). 방장의 예약으로 닫히는 스터디에는 그만하기로 한 멤버가 없다.
	 *
	 * @param stoppedAfter 지나간 시각. 그만하기로 했고 아직 탈퇴하지 않은 멤버십도 이 시각 뒤에 탈퇴한다
	 */
	@Query("""
			select m from Membership m join Study s on s.id = m.studyId
			where m.studyId = :studyId and m.userId = :userId
				and (m.leftAt is null or (m.lastDay is not null and m.leftAt > :stoppedAfter
					and s.status = com.duskafka.studybot.study.persistence.StudyStatus.ACTIVE))
			order by m.id
			""")
	List<Membership> findActiveOrJustStopped(@Param("studyId") long studyId, @Param("userId") long userId,
			@Param("stoppedAfter") Instant stoppedAfter);

	/**
	 * 이 사용자가 이어가기에서 그만해 {@code stoppedAfter} 뒤에 탈퇴했고 다시 가입하지 않은 멤버십, 스터디 ID 순서 ('내 풀이'의 유예 중인 스터디, S27). 닫힌
	 * 스터디는 뺀다 ({@link #findActiveOrJustStopped}와 같은 까닭).
	 */
	@Query("""
			select m from Membership m join Study s on s.id = m.studyId
			where m.userId = :userId and m.lastDay is not null and m.leftAt > :stoppedAfter and m.leftAt <= :now
				and s.status = com.duskafka.studybot.study.persistence.StudyStatus.ACTIVE
				and not exists (
					select again.id from Membership again
					where again.studyId = m.studyId and again.userId = m.userId
						and (again.leftAt is null or (again.lastDay is not null and again.leftAt > :now)))
			order by m.studyId
			""")
	List<Membership> findJustStopped(@Param("userId") long userId, @Param("now") Instant now,
			@Param("stoppedAfter") Instant stoppedAfter);

	/**
	 * 이 사용자가 탈퇴하지 않은 스터디의 ID. 스터디 상태와 상관없다. 스터디 ID 순서라, 여러 스터디 행을 차례로 잠글 때(계정 삭제) 늘 같은
	 * 순서가 된다.
	 */
	@Query("select m.studyId from Membership m where m.userId = :userId and" + ACTIVE + "order by m.studyId")
	List<Long> findActiveStudyIds(@Param("userId") long userId, @Param("now") Instant now);

}
