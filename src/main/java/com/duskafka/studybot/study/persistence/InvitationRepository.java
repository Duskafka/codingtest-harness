package com.duskafka.studybot.study.persistence;

import java.time.Instant;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface InvitationRepository extends JpaRepository<Invitation, Long> {

	Optional<Invitation> findByTokenHash(byte[] tokenHash);

	/** 스터디 ID로 범위를 묶어 찾는다. 다른 스터디의 초대 ID로는 찾지 못한다 (api.md 4.5 IDOR). */
	Optional<Invitation> findByIdAndStudyId(long id, long studyId);

	/**
	 * DB에 있는 지금의 사용 횟수. 영속성 컨텍스트에 남은 엔티티 값이 아니라 쿼리 시점의 값을 읽는다.
	 * 수락은 스터디 잠금을 잡은 뒤 이 값으로 소진 여부를 먼저 본다.
	 */
	@Query("select i.usedCount from Invitation i where i.id = :id")
	int findCurrentUsedCount(@Param("id") long id);

	/**
	 * 사용 횟수를 하나 늘린다. 이미 다 썼거나, 철회됐거나, 만료됐으면 바꾸지 않고 0을 돌려준다
	 * (5.1 '정원 동시성': 영향받은 행 수로 판단). 앞서 읽은 값이 아니라 UPDATE 시점의 행으로 조건을 보므로, 읽은 뒤에
	 * 커밋된 철회도 걸러진다. 영속성 컨텍스트의 {@link Invitation#getUsedCount()}는 갱신하지 않는다.
	 */
	@Modifying(flushAutomatically = true)
	@Query("""
			update Invitation i set i.usedCount = i.usedCount + 1
			where i.id = :id and i.usedCount < i.maxUses and i.revokedAt is null and i.expiresAt > :now
			""")
	int incrementUsedCount(@Param("id") long id, @Param("now") Instant now);

	/**
	 * 이 스터디의 초대를 모두 철회한다. 이미 철회한 초대는 처음 철회한 시각을 그대로 둔다. 스터디 행을 잠근 뒤에 불러야, 겹쳐 만든 초대가 남지 않는다
	 * (5.1). 영속성 컨텍스트의 초대 엔티티는 갱신하지 않는다.
	 */
	@Modifying(flushAutomatically = true)
	@Query("update Invitation i set i.revokedAt = :now where i.studyId = :studyId and i.revokedAt is null")
	int revokeAll(@Param("studyId") long studyId, @Param("now") Instant now);

}
