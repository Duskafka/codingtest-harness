package com.duskafka.studybot.study.persistence;

import com.duskafka.studybot.study.StudyMode;
import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface StudyRepository extends JpaRepository<Study, Long> {

	/**
	 * 스터디 행을 쓰기 잠금으로 읽는다. Hibernate 7.4의 PostgreSQL 방언은 {@code SELECT ... FOR NO KEY UPDATE}를 낸다.
	 * 이 잠금끼리는 서로 기다리므로 트랜잭션이 끝날 때까지 같은 스터디의 수락·위임·탈퇴가 차례로 실행된다
	 * (결정 제안서 006). 다른 테이블이 이 행을 FK로 참조하는 것(KEY SHARE)은 막지 않는다. 쓰기 트랜잭션 안에서 불러야 한다.
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select s from Study s where s.id = :id")
	Optional<Study> findByIdForUpdate(@Param("id") long id);

	/** 방장의 사용자 ID. 엔티티를 거치지 않아, 뒤이어 잠그고 읽는 스터디가 옛 값으로 보이지 않는다 (S21). */
	@Query("select s.ownerId from Study s where s.id = :id")
	Optional<Long> findOwnerId(@Param("id") long id);

	/**
	 * 판정 배치가 볼 스터디의 ID, ID 순서 (S12): 활성 스터디와, 방장의 예약으로 닫혔고 기수 정산이 아직 확정되지 않은 스터디 (R13, S23). 계정 삭제로
	 * 닫힌 스터디는 닫히는 날이 없어서 빠진다 (R14 예외).
	 */
	@Query("""
			select s.id from Study s
			where s.status = com.duskafka.studybot.study.persistence.StudyStatus.ACTIVE
				or (s.closingDay is not null and exists (select 1 from Season e
					where e.studyId = s.id and e.status = com.duskafka.studybot.study.SeasonStatus.SETTLING))
			order by s.id
			""")
	List<Long> findIdsToJudge();

	/** 주간 정산을 볼 스터디의 ID, ID 순서: 활성 스터디와, 방장의 예약으로 {@code closedSince}나 그 뒤에 닫힌 스터디 (5.11, S23). */
	@Query("""
			select s.id from Study s
			where s.status = com.duskafka.studybot.study.persistence.StudyStatus.ACTIVE or s.closingDay >= :closedSince
			order by s.id
			""")
	List<Long> findIdsToSettle(@Param("closedSince") LocalDate closedSince);

	/** 활성 스터디의 ID, ID 순서 (마감 전 알림, S13). */
	@Query("select s.id from Study s where s.status = com.duskafka.studybot.study.persistence.StudyStatus.ACTIVE order by s.id")
	List<Long> findActiveIds();

	/**
	 * 판정 배치의 진행 지점을 그 스터디 일로 올린다 (5.10 처리 순서 3, S12 만들 것 5). 이미 그날이나 그 뒤면 바꾸지 않는다. 방장이
	 * {@code ownerUserId}가 아니어도 바꾸지 않는다. 다른 트랜잭션이 스터디 행을 잡고 있었으면 그 트랜잭션이 끝난 뒤의 방장으로 본다 (READ COMMITTED). 엔티티를 거치지
	 * 않는다.
	 *
	 * @param ownerUserId 먼저 사용자 행을 잡아 둔 방장 (S15 후속)
	 * @return 바뀐 행 수
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query(value = """
			update studybot.studies set last_judged_day = :day
			where id = :id and owner_id = :ownerUserId and (last_judged_day is null or last_judged_day < :day)
			""", nativeQuery = true)
	int advanceLastJudgedDay(@Param("id") long id, @Param("day") LocalDate day, @Param("ownerUserId") long ownerUserId);

	/**
	 * 닫히는 날까지 판정한 스터디를 닫는다 (R14, 5.10, S23). 진행 지점을 올린 트랜잭션에서 부른다. 이미 닫혔거나 예약이 없으면 바꾸지 않는다. 엔티티를
	 * 거치지 않는다.
	 *
	 * @param judgedDay 방금 판정을 마친 스터디 일 (진행 지점)
	 * @return 바뀐 행 수
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query(value = """
			update studybot.studies set status = 'CLOSED'
			where id = :id and status = 'ACTIVE' and closing_day <= :judgedDay
			""", nativeQuery = true)
	int closeIfJudgedThrough(@Param("id") long id, @Param("judgedDay") LocalDate judgedDay);

	/**
	 * 마감 전 알림 생성의 진행 지점을 그 스터디 일로 올린다 (5.8, pseudocode {@code study.lastRemindedDay = day}, S13 만들 것 2). 이미 그날이나
	 * 그 뒤면 바꾸지 않는다. 엔티티를 거치지 않는다.
	 *
	 * @return 바뀐 행 수
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query(value = """
			update studybot.studies set last_reminded_day = :day
			where id = :id and (last_reminded_day is null or last_reminded_day < :day)
			""", nativeQuery = true)
	int advanceLastRemindedDay(@Param("id") long id, @Param("day") LocalDate day);

	/** 이 모드인 스터디의 수 (S24 활성 스터디 수). */
	long countByIdInAndMode(Collection<Long> ids, StudyMode mode);

}
