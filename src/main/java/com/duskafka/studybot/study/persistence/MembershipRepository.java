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

public interface MembershipRepository extends JpaRepository<Membership, Long> {

	/** 스터디의 탈퇴하지 않은 멤버십. 없으면 그 사람은 멤버가 아니다. */
	Optional<Membership> findByStudyIdAndUserIdAndLeftAtIsNull(long studyId, long userId);

	/**
	 * 스터디의 탈퇴하지 않은 멤버십 행을 잠그고 ID를 돌려준다 ({@code SELECT ... FOR UPDATE}). 없으면 빈 값이다. 면제권 사용·취소가 이 사용자의
	 * 면제권 계산을 한 줄로 세우는 데 쓴다 (5.7 '마지막 면제권 경쟁', S11). 쓰기 트랜잭션 안에서 부른다.
	 */
	@Query(value = """
			select id from studybot.memberships
			where study_id = :studyId and user_id = :userId and left_at is null
			for update
			""", nativeQuery = true)
	Optional<Long> lockActive(@Param("studyId") long studyId, @Param("userId") long userId);

	/** 스터디의 탈퇴하지 않은 멤버의 사용자 ID, 멤버십 ID 순서 (규칙 변경 알림 S13 만들 것 4, 지난 날 현황의 {@code active} S16). */
	@Query("select m.userId from Membership m where m.studyId = :studyId and m.leftAt is null order by m.id")
	List<Long> findActiveUserIds(@Param("studyId") long studyId);

	/** 스터디의 멤버였던 적이 있는 사람마다 한 줄. 지금 멤버가 먼저, 그다음 처음 멤버십 ID 순서 (원장, S20). */
	@Query(value = """
			select user_id as "userId", bool_or(left_at is null) as "active"
			from studybot.memberships
			where study_id = :studyId
			group by user_id
			order by bool_or(left_at is null) desc, min(id)
			""", nativeQuery = true)
	List<MemberEver> findMembersEver(@Param("studyId") long studyId);

	/** 스터디의 멤버였던 적이 있는 사람. */
	interface MemberEver {

		long getUserId();

		/** 지금 멤버인지. */
		boolean getActive();

	}

	/** 방장이 이 사람을 이 스터디에서 내보낸 적이 있는지 (재가입 거절, R14, S23). */
	boolean existsByStudyIdAndUserIdAndRemovedTrue(long studyId, long userId);

	/** 스터디의 탈퇴하지 않은 멤버 수 (정원 검사, 5.1). */
	long countByStudyIdAndLeftAtIsNull(long studyId);

	/**
	 * 내 스터디 목록 (api.md 4.4 {@code GET /api/studies}). 탈퇴하지 않은 멤버십만, 최근에 가입한 것부터.
	 * 정렬은 쿼리에 고정한다. 요청의 정렬 값을 쿼리에 넣지 않는다.
	 */
	@Query(value = """
			select new com.duskafka.studybot.study.persistence.MyStudyRow(s.id, s.name, s.mode, m.role)
			from Membership m join Study s on s.id = m.studyId
			where m.userId = :userId and m.leftAt is null
			order by m.joinedAt desc, m.id desc
			""", countQuery = """
			select count(m) from Membership m where m.userId = :userId and m.leftAt is null
			""")
	Page<MyStudyRow> findMyStudies(@Param("userId") long userId, Pageable pageable);

	/**
	 * 한 사용자가 여러 스터디에 가진 멤버십 전부(탈퇴한 것 포함), ID 순서 (내 스터디 목록의 오늘, S16). 같은 날 탈퇴하고 다시 가입했으면
	 * 둘 다 나온다. 판정 여부는 오늘 현황과 같게 {@code StudyDays#rosterOf}로 합친다 (R14).
	 */
	List<Membership> findByUserIdAndStudyIdInOrderByIdAsc(long userId, Collection<Long> studyIds);

	/**
	 * 스터디 일 하나 동안 멤버였던 멤버십, ID 순서 (S10 현황). 그날이 끝나기 전에 가입했고({@code joined_at < endsAt}) 그날이 시작하기 전에
	 * 탈퇴하지 않은({@code left_at >= startsAt}) 것이다. 탈퇴한 시각이 속한 스터디 일까지 판정하기 때문이다 (R14).
	 *
	 * @param startsAt 그 스터디 일이 시작하는 시각
	 * @param endsAt 다음 스터디 일이 시작하는 시각
	 */
	@Query("""
			select m from Membership m
			where m.studyId = :studyId and m.joinedAt < :endsAt and (m.leftAt is null or m.leftAt >= :startsAt)
			order by m.id
			""")
	List<Membership> findMembersDuring(@Param("studyId") long studyId, @Param("startsAt") Instant startsAt,
			@Param("endsAt") Instant endsAt);

	/**
	 * 사용자의 탈퇴하지 않은 멤버십 중 풀이를 받을 수 있는 스터디의 것, 스터디 ID 순서 (풀이 배정, S09). 스터디마다 탈퇴하지 않은 멤버십은 하나다
	 * (부분 UNIQUE). 풀이를 받을 수 있는 스터디는 활성 스터디와, 방장의 예약으로 {@code closedSince}나 그 뒤에 닫힌 스터디다 (S23). 계정 삭제로
	 * 닫힌 스터디는 닫히는 날이 없어서 빠진다.
	 *
	 * @param closedSince 닫힌 스터디를 어디까지 볼지. 오래전에 닫힌 스터디를 읽지 않으려는 것이고, 그날을 세는지는 부르는 쪽이 본다
	 */
	@Query("""
			select m from Membership m join Study s on s.id = m.studyId
			where m.userId = :userId and m.leftAt is null
				and (s.status = com.duskafka.studybot.study.persistence.StudyStatus.ACTIVE or s.closingDay >= :closedSince)
			order by m.studyId
			""")
	List<Membership> findActiveForAssignment(@Param("userId") long userId, @Param("closedSince") LocalDate closedSince);

	/**
	 * 그 시각에 유효했던 사용자의 멤버십({@code joined_at <= t < left_at}) 중 풀이를 받을 수 있는 스터디의 것, 스터디 ID 순서 (늦게 처리한 풀이의
	 * 배정, R4, S18). 한 시각에 한 스터디의 멤버십은 하나다: 탈퇴한 시각 이후에만 다시 가입한다. 스터디를 고르는 조건은
	 * {@link #findActiveForAssignment}와 같다.
	 */
	@Query("""
			select m from Membership m join Study s on s.id = m.studyId
			where m.userId = :userId and m.joinedAt <= :at and (m.leftAt is null or m.leftAt > :at)
				and (s.status = com.duskafka.studybot.study.persistence.StudyStatus.ACTIVE or s.closingDay >= :closedSince)
			order by m.studyId
			""")
	List<Membership> findForAssignmentAt(@Param("userId") long userId, @Param("at") Instant at,
			@Param("closedSince") LocalDate closedSince);

	/**
	 * 이 사용자가 탈퇴하지 않은 스터디의 ID. 스터디 상태와 상관없다. 스터디 ID 순서라, 여러 스터디 행을 차례로 잠글 때(계정 삭제) 늘 같은
	 * 순서가 된다.
	 */
	@Query("select m.studyId from Membership m where m.userId = :userId and m.leftAt is null order by m.studyId")
	List<Long> findActiveStudyIds(@Param("userId") long userId);

}
