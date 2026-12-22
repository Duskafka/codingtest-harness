package com.duskafka.studybot.appeal.persistence;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 이의를 넣고 잠그고 닫는다 (S22). 조회는 DTO로, 쓰기와 잠금은 네이티브 쿼리로만 한다. open-in-view로 열려 있는 EntityManager의 옛 엔티티를
 * 보지 않기 위해서다 ({@code progress.persistence.MemberDayRepository} 머리말).
 */
public interface AppealRepository extends Repository<Appeal, Long> {

	/**
	 * 이의를 넣는다. 같은 대상에 열린 이의가 있으면(부분 UNIQUE) 아무것도 하지 않는다.
	 *
	 * @return 넣은 이의의 ID. 이미 열린 이의가 있으면 빈 값
	 */
	@Query(value = """
			insert into studybot.appeals (study_id, type, self_report_id, member_day_id, requested_by, target_user_id, reason,
				evidence_url, status, created_at)
			values (:studyId, :type, cast(:selfReportId as bigint), :memberDayId, :requestedBy, :targetUserId, :reason,
				cast(:evidenceUrl as text), 'OPEN', :createdAt)
			on conflict do nothing
			returning id
			""", nativeQuery = true)
	Optional<Long> insertOpen(@Param("studyId") long studyId, @Param("type") String type,
			@Param("selfReportId") @Nullable Long selfReportId, @Param("memberDayId") long memberDayId,
			@Param("requestedBy") long requestedBy, @Param("targetUserId") long targetUserId,
			@Param("reason") String reason, @Param("evidenceUrl") @Nullable String evidenceUrl,
			@Param("createdAt") Instant createdAt);

	/**
	 * 그 수동 인증에 열린 이의가 있는지. 수동 인증을 잠근 뒤에 먼저 확인한다. 그대로 넣으면, 열린 이의를 결정하며 이 수동 인증을 기다리는
	 * 트랜잭션과 서로 기다릴 수 있다 (결정 제안서 017).
	 */
	@Query("""
			select count(a) > 0 from Appeal a
			where a.selfReportId = :selfReportId
				and a.status = com.duskafka.studybot.appeal.persistence.AppealStatus.OPEN
			""")
	boolean existsOpenObjection(@Param("selfReportId") long selfReportId);

	/**
	 * 인정된 반대가 이 사람의 그날 판정을 실패로 바꾼 마지막 시각 (사람이 정함 2026-12-22 S22 세션 "바뀐 때부터 3일"). 이미 실패이던 날의 반대는
	 * 판정을 바꾸지 않아 세지 않는다. 대상 멤버의 인덱스로 찾는다.
	 */
	@Query("""
			select max(a.decidedAt) from Appeal a
			where a.targetUserId = :userId and a.memberDayId = :memberDayId
				and a.type = com.duskafka.studybot.appeal.persistence.AppealType.SELF_REPORT_OBJECTION
				and a.resultAfter = com.duskafka.studybot.judgment.JudgedOutcome.FAIL
				and a.resultBefore <> com.duskafka.studybot.judgment.JudgedOutcome.FAIL
			""")
	Optional<Instant> findTurnedIntoFailureAt(@Param("userId") long userId, @Param("memberDayId") long memberDayId);

	/** 이 스터디의 이의 하나. 다른 스터디의 것이거나 없으면 빈 값이다 (T19). 잠그지 않는다. */
	@Query("""
			select new com.duskafka.studybot.appeal.persistence.AppealRow(a.id, a.studyId, a.type, a.selfReportId,
				a.memberDayId, a.requestedBy, a.targetUserId, a.reason, a.evidenceUrl, a.status, a.ownerRelated,
				a.resultBefore, a.resultAfter, a.replaced, a.createdAt, a.decidedBy, a.decidedAt)
			from Appeal a where a.id = :id and a.studyId = :studyId
			""")
	Optional<AppealRow> findRow(@Param("id") long id, @Param("studyId") long studyId);

	/**
	 * 보는 사람이 볼 수 있는 이의. 방장은 모두, 다른 멤버는 자기가 신청자나 대상인 것과 방장 본인 건이다 (R11, OD-12, 사람이 정함 2026-12-22 S22
	 * 세션 "당사자와 방장만"). 열린 것이 먼저이고 그 안에서 최근 신청부터다.
	 *
	 * @param status 이 상태만. {@code null}이면 모두
	 * @param ownerId 지금 방장. 열린 이의가 방장 본인 건인지 가린다
	 */
	@Query(value = """
			select new com.duskafka.studybot.appeal.persistence.AppealRow(a.id, a.studyId, a.type, a.selfReportId,
				a.memberDayId, a.requestedBy, a.targetUserId, a.reason, a.evidenceUrl, a.status, a.ownerRelated,
				a.resultBefore, a.resultAfter, a.replaced, a.createdAt, a.decidedBy, a.decidedAt)
			from Appeal a
			where a.studyId = :studyId and (:status is null or a.status = :status)
				and (:viewerIsOwner = true or a.requestedBy = :viewerId or a.targetUserId = :viewerId
					or a.ownerRelated = true
					or (a.ownerRelated is null and (a.requestedBy = :ownerId or a.targetUserId = :ownerId)))
			order by case when a.status = com.duskafka.studybot.appeal.persistence.AppealStatus.OPEN then 0 else 1 end,
				a.id desc
			""", countQuery = """
			select count(a) from Appeal a
			where a.studyId = :studyId and (:status is null or a.status = :status)
				and (:viewerIsOwner = true or a.requestedBy = :viewerId or a.targetUserId = :viewerId
					or a.ownerRelated = true
					or (a.ownerRelated is null and (a.requestedBy = :ownerId or a.targetUserId = :ownerId)))
			""")
	Page<AppealRow> findVisible(@Param("studyId") long studyId, @Param("status") @Nullable AppealStatus status,
			@Param("viewerId") long viewerId, @Param("viewerIsOwner") boolean viewerIsOwner,
			@Param("ownerId") long ownerId, Pageable pageable);

	/** 이의를 잠그고 상태를 읽는다. 결정·자동 기각·계정 삭제가 같은 행을 잠가 한 번만 닫는다 (T22). */
	@Query(value = "select status from studybot.appeals where id = :id for update", nativeQuery = true)
	Optional<String> lockStatus(@Param("id") long id);

	/**
	 * 열린 이의를 방장의 결정으로 닫는다.
	 *
	 * @return 바뀐 행 수
	 */
	@Modifying
	@Query(value = """
			update studybot.appeals
			set status = :status, owner_related = :ownerRelated, result_before = cast(:resultBefore as text),
				result_after = cast(:resultAfter as text), replaced = :replaced, decided_by = :decidedBy,
				decided_at = :decidedAt
			where id = :id and status = 'OPEN'
			""", nativeQuery = true)
	int decide(@Param("id") long id, @Param("status") String status, @Param("ownerRelated") boolean ownerRelated,
			@Param("resultBefore") @Nullable String resultBefore, @Param("resultAfter") @Nullable String resultAfter,
			@Param("replaced") boolean replaced, @Param("decidedBy") long decidedBy, @Param("decidedAt") Instant decidedAt);

	/**
	 * 열린 이의를 결정 없이 닫는다 (자동 기각).
	 *
	 * @return 바뀐 행 수
	 */
	@Modifying
	@Query(value = """
			update studybot.appeals set status = 'EXPIRED', owner_related = :ownerRelated, decided_at = :closedAt
			where id = :id and status = 'OPEN'
			""", nativeQuery = true)
	int expire(@Param("id") long id, @Param("ownerRelated") boolean ownerRelated, @Param("closedAt") Instant closedAt);

	/**
	 * 계정을 삭제하는 사람의 열린 이의를 닫으면서, 그 사람이 신청자면 사유와 증거 링크를, 대상이면 수동 인증 연결을 함께 비운다.
	 *
	 * <p>반드시 {@code UPDATE} 한 번으로 한다. PostgreSQL은 같은 트랜잭션에서 이미 고친 행을 또 고치면 바뀌지 않은 외래 키까지 다시 확인하며
	 * 그 행들을 {@code FOR KEY SHARE}로 잡는다. 그러면 이의의 다른 당사자가 동시에 계정을 삭제할 때 서로 기다린다 (결정 제안서 017).
	 *
	 * @return 바뀐 행 수
	 */
	@Modifying
	@Query(value = """
			update studybot.appeals
			set status = 'EXPIRED', owner_related = :ownerRelated, decided_at = :closedAt,
				reason = case when requested_by = :userId then null else reason end,
				evidence_url = case when requested_by = :userId then null else evidence_url end,
				self_report_id = case when target_user_id = :userId then null else self_report_id end
			where id = :id and status = 'OPEN'
			""", nativeQuery = true)
	int expireForDeletedUser(@Param("id") long id, @Param("ownerRelated") boolean ownerRelated,
			@Param("closedAt") Instant closedAt, @Param("userId") long userId);

	/** 이 시각이나 그 전에 신청했고 아직 열려 있는 이의, 오래된 것부터 (자동 기각). 잠그지 않는다. */
	@Query("""
			select new com.duskafka.studybot.appeal.persistence.AppealRow(a.id, a.studyId, a.type, a.selfReportId,
				a.memberDayId, a.requestedBy, a.targetUserId, a.reason, a.evidenceUrl, a.status, a.ownerRelated,
				a.resultBefore, a.resultAfter, a.replaced, a.createdAt, a.decidedBy, a.decidedAt)
			from Appeal a
			where a.status = com.duskafka.studybot.appeal.persistence.AppealStatus.OPEN and a.createdAt <= :createdBy
				and a.id > :afterId
			order by a.id
			""")
	List<AppealRow> findOverdue(@Param("createdBy") Instant createdBy, @Param("afterId") long afterId, Limit limit);

	/**
	 * 이 사람이 신청자나 대상인 이의를 끝난 것까지 모두 잠그고 ID를 읽는다, ID 순서 (계정 삭제). 서로의 수동 인증에 반대했던 두 사람이 동시에
	 * 계정을 삭제하면 같은 두 행을 고친다. 고치는 순서대로 잠그면 엇갈려서, 먼저 한 순서로 모두 잡는다 (결정 제안서 017).
	 */
	@Query(value = """
			select id from studybot.appeals
			where requested_by = :userId or target_user_id = :userId
			order by id
			for update
			""", nativeQuery = true)
	List<Long> lockAllAbout(@Param("userId") long userId);

	/** 그 가운데 열린 이의들, ID 순서. */
	@Query("""
			select new com.duskafka.studybot.appeal.persistence.AppealRow(a.id, a.studyId, a.type, a.selfReportId,
				a.memberDayId, a.requestedBy, a.targetUserId, a.reason, a.evidenceUrl, a.status, a.ownerRelated,
				a.resultBefore, a.resultAfter, a.replaced, a.createdAt, a.decidedBy, a.decidedAt)
			from Appeal a
			where a.id in :ids and a.status = com.duskafka.studybot.appeal.persistence.AppealStatus.OPEN
			order by a.id
			""")
	List<AppealRow> findOpenRows(@Param("ids") List<Long> ids);

	/** 이 사람이 낸 이의에서 사유와 증거 링크를 지운다 (계정 삭제, 9.8). 열린 이의를 닫은 뒤에 부르고, 그때 비운 행은 다시 고치지 않는다. */
	@Modifying
	@Query(value = """
			update studybot.appeals set reason = null, evidence_url = null
			where requested_by = :userId and (reason is not null or evidence_url is not null)
			""", nativeQuery = true)
	int eraseReasonsOf(@Param("userId") long userId);

	/** 이 사람의 수동 인증을 가리키는 이의에서 그 연결을 비운다 (계정 삭제가 수동 인증을 지우기 전, 5.16). 열린 이의를 닫은 뒤에 부르고, 그때 비운 행은 다시 고치지 않는다. */
	@Modifying
	@Query(value = """
			update studybot.appeals set self_report_id = null
			where target_user_id = :userId and self_report_id is not null
			""", nativeQuery = true)
	int unlinkSelfReportsOf(@Param("userId") long userId);

}
