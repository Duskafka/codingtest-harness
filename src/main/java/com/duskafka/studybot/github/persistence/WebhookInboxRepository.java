package com.duskafka.studybot.github.persistence;

import com.duskafka.studybot.common.inbox.WebhookSource;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface WebhookInboxRepository extends JpaRepository<WebhookInbox, Long> {

	/**
	 * 받은 웹훅을 RECEIVED 상태로 남기고 새 행의 ID를 돌려준다. 같은 {@code (source, delivery_id)}가 이미 있으면 아무것도 하지 않고
	 * 빈 값을 돌려준다 (5.3 '이미 받은 전달', T2).
	 *
	 * <p>PostgreSQL {@code INSERT ... ON CONFLICT DO NOTHING}을 한 문장으로 써서, 같은 전달이 동시에 와도 UNIQUE 위반 없이
	 * 한 요청만 행을 만든다. 나중 요청은 앞 요청이 커밋할 때까지 기다렸다가 빈 값을 받는다. 쓰기 트랜잭션 안에서 불러야 한다.
	 *
	 * @param payloadJson JSON 문서. 호출하는 쪽이 JSON인지 먼저 확인한다 (JSONB로 바꿀 수 없으면 DB 오류가 난다)
	 */
	@Query(value = """
			insert into studybot.webhook_inbox (source, delivery_id, event_type, payload, received_at, status, attempts)
			values (:source, :deliveryId, :eventType, cast(:payload as jsonb), :receivedAt, 'RECEIVED', 0)
			on conflict (source, delivery_id) do nothing
			returning id
			""", nativeQuery = true)
	Optional<Long> insertIfAbsent(@Param("source") String source, @Param("deliveryId") String deliveryId,
			@Param("eventType") String eventType, @Param("payload") String payloadJson,
			@Param("receivedAt") Instant receivedAt);

	/**
	 * 요청 안에서 바로 처리하는 웹훅을 처음부터 PROCESSED로 남기고 새 행의 ID를 돌려준다 (S30 디스코드 명령, 결정 제안서 023). 처리한 일과 같은
	 * 트랜잭션에서 부른다. 같은 전달이 이미 있으면 빈 값이고, 다른 트랜잭션이 처리하는 중이면 끝날 때까지 기다리는 것은 {@link #insertIfAbsent}와
	 * 같다. 워커({@link #findDueIds})는 PROCESSED인 행을 가져가지 않는다.
	 *
	 * @param handledAt 받아서 처리한 시각. 받은 시각과 처리한 시각에 함께 쓴다
	 */
	@Query(value = """
			insert into studybot.webhook_inbox
				(source, delivery_id, event_type, payload, received_at, status, attempts, processed_at)
			values (:source, :deliveryId, :eventType, cast(:payload as jsonb), :handledAt, 'PROCESSED', 1, :handledAt)
			on conflict (source, delivery_id) do nothing
			returning id
			""", nativeQuery = true)
	Optional<Long> insertHandledIfAbsent(@Param("source") String source, @Param("deliveryId") String deliveryId,
			@Param("eventType") String eventType, @Param("payload") String payloadJson,
			@Param("handledAt") Instant handledAt);

	/**
	 * 받은 지 오래된 웹훅 원본({@code payload})을 비운다 (R16 '웹훅 원본은 14일 뒤 삭제', S15 만들 것 4). 행과 다른 컬럼은 남긴다. 한 번에
	 * {@code limit}행까지만 바꿔 긴 잠금을 피한다. 이미 비운 행은 다시 세지 않는다.
	 *
	 * @param receivedBefore 이 시각 이하에 받은 행
	 * @return 비운 행 수
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query(value = """
			update studybot.webhook_inbox set payload = null
			where id in (
				select id from studybot.webhook_inbox
				where payload is not null and received_at <= :receivedBefore
				order by id
				limit :limit)
			""", nativeQuery = true)
	int purgePayloads(@Param("receivedBefore") Instant receivedBefore, @Param("limit") int limit);

	/**
	 * 이 행의 원본을 비운다. 행과 다른 컬럼은 남긴다. 무시한 push와 하루 한도를 넘긴 push에 쓴다 ({@code StoredPushPayloads}, S18 후속). 처리
	 * 트랜잭션이 잠근 행에만 부른다.
	 */
	@Modifying
	@Query(value = "update studybot.webhook_inbox set payload = null where id = :id", nativeQuery = true)
	void clearPayload(@Param("id") long id);

	/** 이 행의 원본이 DB에서 차지하는 크기(바이트, 압축한 뒤). 비운 행이면 빈 값이다 (S18 후속). */
	@Query(value = "select pg_column_size(payload) from studybot.webhook_inbox where id = :id and payload is not null",
			nativeQuery = true)
	Optional<Integer> findStoredPayloadBytes(@Param("id") long id);

	/**
	 * 다시 처리할 행을 잠근다 (관리자 도구, S15). 같은 행을 두 관리자가 동시에 다시 처리하지 않게 한 줄로 세운다. 워커가 처리 중인 행이면
	 * 워커가 끝날 때까지 기다린다 ({@link #claim}과 같은 행 잠금, S18).
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select i from WebhookInbox i where i.id = :id")
	Optional<WebhookInbox> findForUpdate(@Param("id") long id);

	/** 이 전달(GUID)을 이미 받았는지. 누락 복구가 받은 전달을 다시 요청하지 않게 본다 (S19, 사람이 정함 2026-12-20 "요청하지 않음"). */
	boolean existsBySourceAndDeliveryId(WebhookSource source, String deliveryId);

	/** 웹훅 원본 JSON. 비웠으면 빈 값이다 (14일이 지남 R16, 무시한 push나 하루 한도를 넘긴 push S18 후속). */
	@Query(value = "select cast(payload as text) from studybot.webhook_inbox where id = :id and payload is not null",
			nativeQuery = true)
	Optional<String> findPayload(@Param("id") long id);

	/**
	 * 워커가 처리할 차례인 행의 ID (S18 만들 것 2): 받은 상태({@code RECEIVED})이거나, 실패했고({@code FAILED}) 다음 시도 시각이 지난 행.
	 * 오래된(ID) 순서로 {@code limit}개까지다. 잠그지 않는다. 행마다 {@link #claim}으로 잠그고 다시 확인한다. 인덱스
	 * {@code webhook_inbox_status_next_attempt_idx}({@code status, next_attempt_at})를 쓴다.
	 */
	@Query(value = """
			select id from studybot.webhook_inbox
			where status = 'RECEIVED' or (status = 'FAILED' and next_attempt_at <= :now)
			order by id
			limit :limit
			""", nativeQuery = true)
	List<Long> findDueIds(@Param("now") Instant now, @Param("limit") int limit);

	/**
	 * 워커가 처리할 행 하나를 잠근다 (S18 만들 것 2, 5.3 P2 '{@code FOR UPDATE SKIP LOCKED}'). 아직 처리할 차례({@link #findDueIds}와 같은
	 * 조건)이고 다른 트랜잭션이 잠그고 있지 않을 때만 ID를 돌려준다. 잠겨 있으면 기다리지 않고 빈 값이다. 그래서 워커가 여럿이어도(서버 여러 대
	 * 포함) 한 행은 한 번만 처리된다.
	 *
	 * <p>잠금은 {@code FOR NO KEY UPDATE}다. 상태만 바꾸고 키는 바꾸지 않아서, 처리기가 같은 트랜잭션에서 이 행을 참조하는 풀이 기록을
	 * 넣을 때(외래 키 확인의 {@code KEY SHARE})와 다른 트랜잭션의 외래 키 확인을 막지 않는다. Hibernate의
	 * {@code PESSIMISTIC_WRITE}({@link #findForUpdate})도 PostgreSQL에서 같은 잠금이라 관리자 재처리와 서로 막는다. 쓰기 트랜잭션 안에서
	 * 부른다.
	 */
	@Query(value = """
			select id from studybot.webhook_inbox
			where id = :id and (status = 'RECEIVED' or (status = 'FAILED' and next_attempt_at <= :now))
			for no key update skip locked
			""", nativeQuery = true)
	Optional<Long> claim(@Param("id") long id, @Param("now") Instant now);

	/**
	 * 처리 실패를 남긴다 (S18 만들 것 3). 처리 트랜잭션이 롤백된 뒤 새 트랜잭션에서 부른다. 처리하려고 잠갔을 때의 상태와 시도 횟수가 그대로일
	 * 때만 바꾼다. 롤백과 이 기록 사이에 다른 워커가 같은 행을 먼저 처리했으면 아무것도 하지 않는다 (시도를 두 번 세지 않음).
	 *
	 * @param expectedStatus 잠갔을 때의 상태
	 * @param expectedAttempts 잠갔을 때의 시도 횟수
	 * @param status 남길 상태 ({@code FAILED} 또는 {@code DEAD})
	 * @param nextAttemptAt 다음 시도 시각. DEAD면 {@code null}
	 * @param lastError 오류 내용 ({@link WebhookInbox#truncateError}로 자른 것)
	 * @return 바꾼 행 수
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query(value = """
			update studybot.webhook_inbox
			set status = :status, attempts = attempts + 1, next_attempt_at = cast(:nextAttemptAt as timestamptz),
				last_error = :lastError, processed_at = null
			where id = :id and status = :expectedStatus and attempts = :expectedAttempts
			""", nativeQuery = true)
	int recordFailure(@Param("id") long id, @Param("expectedStatus") String expectedStatus,
			@Param("expectedAttempts") int expectedAttempts, @Param("status") String status,
			@Param("nextAttemptAt") @Nullable Instant nextAttemptAt, @Param("lastError") String lastError);

	/** 상태별 행 수 (수신함 지표, S18 만들 것 6). 처리를 기다리거나 끝내지 못한 상태만 센다. */
	@Query(value = """
			select status as "status", count(*) as "count" from studybot.webhook_inbox
			where status in ('RECEIVED', 'FAILED', 'DEAD')
			group by status
			""", nativeQuery = true)
	List<StatusCount> countUnfinishedByStatus();

	/** 상태별 행 수. */
	interface StatusCount {

		String getStatus();

		long getCount();

	}

}
