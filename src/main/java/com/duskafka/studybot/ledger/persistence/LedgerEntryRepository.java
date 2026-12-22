package com.duskafka.studybot.ledger.persistence;

import com.duskafka.studybot.ledger.LedgerEntryType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 원장 저장소. 추가와 조회만 있다 (S20 만들 것 1, 5.11 '수정·삭제 메서드를 아예 만들지 않음'). {@code JpaRepository}는 삭제·저장 메서드를 함께
 * 주기 때문에 상속하지 않는다. 예외는 계정 삭제가 부르는 {@link #eraseMemosAbout} 하나다. 메모 열만 바꾸고, DB 권한도 그 열만 연다.
 */
public interface LedgerEntryRepository extends Repository<LedgerEntry, Long> {

	/**
	 * 원장에 한 줄을 추가한다. 같은 키의 줄이 이미 있으면 아무것도 하지 않는다. 같은 키를 동시에 넣으면 나중 트랜잭션은 앞 트랜잭션이 끝날 때까지
	 * 기다린다.
	 *
	 * @param appealId 이의 정정으로 생긴 줄이면 그 이의 (S22). 아니면 {@code null}
	 * @return 넣은 행 수 (1 또는 0)
	 */
	@Modifying
	@Query(value = """
			insert into studybot.penalty_ledger
				(study_id, season_id, user_id, entry_type, amount, member_day_id, appeal_id, memo, created_by, created_at,
					idempotency_key)
			values (:studyId, :seasonId, :userId, :entryType, :amount, cast(:memberDayId as bigint),
				cast(:appealId as bigint), cast(:memo as text), cast(:createdBy as bigint), :createdAt, :key)
			on conflict (idempotency_key) do nothing
			""", nativeQuery = true)
	int insertIfAbsent(@Param("studyId") long studyId, @Param("seasonId") long seasonId, @Param("userId") long userId,
			@Param("entryType") String entryType, @Param("amount") int amount,
			@Param("memberDayId") @Nullable Long memberDayId, @Param("appealId") @Nullable Long appealId,
			@Param("memo") @Nullable String memo,
			@Param("createdBy") @Nullable Long createdBy, @Param("createdAt") Instant createdAt, @Param("key") String key);

	/**
	 * 한 사람의 모든 원장 줄에서 메모를 지운다 (계정 삭제, 사람이 정함 2026-12-22 S20 세션 "메모 칸만 지우기"). 금액을 비롯한 다른 열은 바꾸지
	 * 않는다. 음수 정정은 메모가 있어야 해서(V15 CHECK) {@code erased}로 바꾼다.
	 *
	 * @return 메모를 지운 줄 수
	 */
	@Modifying
	@Query(value = """
			update studybot.penalty_ledger
			set memo = case when amount < 0 then :erased end
			where user_id = :userId and memo is not null
			""", nativeQuery = true)
	int eraseMemosAbout(@Param("userId") long userId, @Param("erased") String erased);

	Optional<LedgerEntry> findByIdempotencyKey(String idempotencyKey);

	/** 그 멤버 일의 마지막 줄 (CHARGE나 REVERSAL). 멤버 일 행을 잠근 뒤에 부르면 순서가 바뀌지 않는다. */
	Optional<LedgerEntry> findFirstByMemberDayIdOrderByIdDesc(long memberDayId);

	/** 준 멤버 일 가운데 CHARGE가 있는 것. */
	@Query("""
			select distinct e.memberDayId from LedgerEntry e
			where e.memberDayId in :memberDayIds and e.entryType = com.duskafka.studybot.ledger.LedgerEntryType.CHARGE
			""")
	List<Long> findChargedMemberDayIds(@Param("memberDayIds") Collection<Long> memberDayIds);

	/** 스터디의 원장 줄, 최근 것부터. */
	Page<LedgerEntry> findByStudyIdOrderByIdDesc(long studyId, Pageable pageable);

	/** 스터디에서 한 사람의 원장 줄, 최근 것부터. */
	Page<LedgerEntry> findByStudyIdAndUserIdOrderByIdDesc(long studyId, long userId, Pageable pageable);

	/** 스터디의 원장을 사람·기수·종류마다 더한다 (R12 잔액의 재료). */
	@Query("""
			select e.userId as userId, e.seasonId as seasonId, e.entryType as entryType, sum(e.amount) as total
			from LedgerEntry e
			where e.studyId = :studyId
			group by e.userId, e.seasonId, e.entryType
			""")
	List<EntrySum> sumByUserSeasonAndType(@Param("studyId") long studyId);

	/** 한 사람·한 기수·한 종류의 합. */
	interface EntrySum {

		long getUserId();

		long getSeasonId();

		LedgerEntryType getEntryType();

		long getTotal();

	}

}
