package com.duskafka.studybot.notification.persistence;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/**
 * 알림 outbox 행을 넣고 상태를 바꾼다 (5.8, S13 만들 것 2·3). 발송기가 행을 가져가는 쿼리는 {@link NotificationQueue}에 있다.
 * 쓰기 메서드는 트랜잭션을 연다(부르는 쪽 트랜잭션이 있으면 거기에 들어간다). 발송기는 외부 발송을 트랜잭션 밖에서 하고 결과만 이렇게 남긴다.
 *
 * <p>쓰기는 엔티티를 거치지 않고 네이티브 쿼리만 쓴다 ({@code MemberDayRepository} 머리말과 같은 이유). payload(JSONB)는 문자열로 넣는다.
 * 발송 결과를 남기는 쿼리는 모두 {@code status = 'SENDING' and locked_until = :token} 조건을 건다. 잠금이 만료돼 다른 발송기가 다시
 * 가져간 행을, 늦게 끝난 발송기가 덮어쓰지 않게 하려는 것이다.
 */
public interface NotificationRepository extends JpaRepository<Notification, Long> {

	/**
	 * 알림을 넣는다. 같은 {@code dedupe_key}가 있으면 아무것도 하지 않는다 (5.8 '중복 생성 금지', T15).
	 *
	 * @param firstAttemptAt 처음 시도하는 시각. {@code now}이거나 지나간 시각이면 바로 보낸다
	 * @return 넣은 행 수
	 */
	@Transactional
	@Modifying
	@Query(value = """
			insert into studybot.notifications
				(type, channel, study_id, user_id, study_day, dedupe_key, payload, status, attempts, next_attempt_at,
				expires_at, created_at)
			values (:type, :channel, :studyId, cast(:userId as bigint), cast(:studyDay as date), :dedupeKey,
				cast(:payload as jsonb), 'PENDING', 0, :firstAttemptAt, :expiresAt, :now)
			on conflict (dedupe_key) do nothing
			""", nativeQuery = true)
	int insertIfAbsent(@Param("type") String type, @Param("channel") String channel, @Param("studyId") long studyId,
			@Param("userId") @Nullable Long userId, @Param("studyDay") @Nullable LocalDate studyDay,
			@Param("dedupeKey") String dedupeKey, @Param("payload") String payload,
			@Param("firstAttemptAt") Instant firstAttemptAt, @Param("expiresAt") Instant expiresAt,
			@Param("now") Instant now);

	/** 이 {@code dedupe_key}들 중 이미 있는 것 (S27). 하나 이상을 준다. */
	@Query(value = "select dedupe_key from studybot.notifications where dedupe_key in (:keys)", nativeQuery = true)
	Set<String> findExistingKeys(@Param("keys") Collection<String> keys);

	/** 이 {@code dedupe_key}들로 넣은 알림 (S28). 없는 키는 빠진다. */
	List<Notification> findByDedupeKeyIn(Collection<String> dedupeKeys);

	/** 잠금이 만료된 발송 중 행을 발송 대기로 되돌린다 (5.8 '별도 정리', 상태도 'SENDING → PENDING: 잠금 만료'). 시도 횟수는 그대로다. */
	@Transactional
	@Modifying
	@Query(value = """
			update studybot.notifications set status = 'PENDING', locked_until = null
			where status = 'SENDING' and locked_until < :now
			""", nativeQuery = true)
	int releaseExpiredLocks(@Param("now") Instant now);

	/**
	 * 같은 스터디·같은 사람에게 이 알림보다 나중에 만든 규칙 알림(RULE_CHANGED: 변경·취소)이 있는지. 있으면 이 알림은 옛 정보라 보내지 않는다.
	 * 재시도로 늦게 나간 옛 알림이 새 알림 뒤에 도착해 틀린 정보가 마지막에 남지 않게 한다 (Topic이 같아 기기에서도 나중 것이 덮음).
	 */
	@Query(value = """
			select exists (select 1 from studybot.notifications
				where type = 'RULE_CHANGED' and study_id = :studyId and user_id = :userId and id > :id)
			""", nativeQuery = true)
	boolean existsNewerRuleNotice(@Param("studyId") long studyId, @Param("userId") long userId, @Param("id") long id);

	/**
	 * 이 스터디에서 이 사람들이 받을 규칙 알림 중, 방금 넣은 것({@code latestKeys})을 뺀 발송 대기 행을 SKIPPED로 끝낸다 (S25 후속).
	 * {@link #existsNewerRuleNotice}에 걸려 어차피 보내지 않을 행이라, 발송기의 차례를 차지하지 않게 미리 치운다.
	 *
	 * <p>발송기나 설정 저장({@link #releaseHeld})이 잡고 있는 행은 기다리지 않고 건너뛴다 ({@code SKIP LOCKED}). 규칙 변경 트랜잭션이 스터디 행을 잠근 채
	 * 다른 잠금을 기다리지 않게 한다. 건너뛴 행은 발송 직전 재확인이 SKIPPED로 끝낸다. 발송기를 거치지 않아 발송 지표
	 * ({@code studybot.notification.dispatched})에는 세지 않는다.
	 *
	 * @param userIds 새 알림을 받은 사람. 하나 이상을 준다
	 * @param latestKeys 방금 넣은 알림의 {@code dedupe_key}. 하나 이상을 준다
	 * @return 바꾼 행 수
	 */
	@Transactional
	@Modifying
	@Query(value = """
			with superseded as (
				select id from studybot.notifications
				where status = 'PENDING' and type = 'RULE_CHANGED' and study_id = :studyId and user_id in (:userIds)
					and dedupe_key not in (:latestKeys)
				order by id
				for update skip locked
			)
			update studybot.notifications n set status = 'SKIPPED', last_error = null
			from superseded where n.id = superseded.id
			""", nativeQuery = true)
	int skipSupersededRuleNotices(@Param("studyId") long studyId, @Param("userIds") Collection<Long> userIds,
			@Param("latestKeys") Collection<String> latestKeys);

	/**
	 * 발송 중 행을 끝낸다: 보냄(SENT), 실패(FAILED), 건너뜀(SKIPPED), 만료(EXPIRED).
	 *
	 * @param token 가져갈 때 정한 잠금 만료 시각
	 * @param attempted 보내 봤으면 1(시도 횟수를 올림), 보내지 않았으면 0
	 * @param lastError 실패 까닭. 실패가 아니면 {@code null}
	 * @return 바꾼 행 수. 0이면 잠금이 만료돼 다른 발송기가 가져간 것이다
	 */
	@Transactional
	@Modifying
	@Query(value = """
			update studybot.notifications
			set status = :status, locked_until = null, attempts = attempts + :attempted,
				sent_at = case when :status = 'SENT' then cast(:now as timestamptz) else null end,
				last_error = cast(:lastError as text)
			where id = :id and status = 'SENDING' and locked_until = :token
			""", nativeQuery = true)
	int finish(@Param("id") long id, @Param("token") Instant token, @Param("status") String status,
			@Param("attempted") int attempted, @Param("lastError") @Nullable String lastError, @Param("now") Instant now);

	/**
	 * 일시 실패한 발송 중 행을 발송 대기로 되돌리고 다음 시도 시각을 정한다 (429·5xx, 5.8 'SENDING → PENDING: 일시 실패'). 시도 횟수를 올린다.
	 *
	 * @return 바꾼 행 수
	 */
	@Transactional
	@Modifying
	@Query(value = """
			update studybot.notifications
			set status = 'PENDING', locked_until = null, attempts = attempts + 1, next_attempt_at = :nextAttemptAt,
				last_error = :lastError
			where id = :id and status = 'SENDING' and locked_until = :token
			""", nativeQuery = true)
	int retryLater(@Param("id") long id, @Param("token") Instant token, @Param("nextAttemptAt") Instant nextAttemptAt,
			@Param("lastError") String lastError);

	/**
	 * 방해 금지 시간에 걸린 발송 중 행을 그것이 끝나는 시각까지 미룬다 (S28). 보내 본 것이 아니라서 시도 횟수는 그대로다.
	 *
	 * @param until 방해 금지 시간이 끝나는 시각
	 * @return 바꾼 행 수. 0이면 잠금이 만료돼 다른 발송기가 가져간 것이다
	 */
	@Transactional
	@Modifying
	@Query(value = """
			update studybot.notifications
			set status = 'PENDING', locked_until = null, next_attempt_at = :until, held_until = :until
			where id = :id and status = 'SENDING' and locked_until = :token
			""", nativeQuery = true)
	int holdUntil(@Param("id") long id, @Param("token") Instant token, @Param("until") Instant until);

	/**
	 * 방해 금지 시간 때문에 기다리는 이 사람의 알림을 지금 다시 보게 한다 (설정을 바꿨을 때, S28). 보낼지 더 미룰지는 발송기가 새 설정으로 정한다. 재시도를 기다리거나
	 * 아직 보낼 시각이 안 된 알림은 건드리지 않는다.
	 *
	 * @return 바꾼 행 수
	 */
	@Transactional
	@Modifying
	@Query(value = """
			update studybot.notifications set next_attempt_at = :now, held_until = null
			where user_id = :userId and status = 'PENDING' and held_until > :now
			""", nativeQuery = true)
	int releaseHeld(@Param("userId") long userId, @Param("now") Instant now);

	/**
	 * 이 알림이 두 번째 마감 전 알림인데 받는 사람이 그새 두 번째 알림을 껐는지 (발송 직전 재확인, S28). 첫 알림이면 늘 아니다.
	 *
	 * @param secondKeySuffix 두 번째 알림의 {@code dedupe_key} 끝
	 */
	@Query(value = """
			select exists (
				select 1 from studybot.notifications n
				where n.id = :id and n.dedupe_key like '%' || :secondKeySuffix
					and not exists (select 1 from studybot.notification_settings s
						where s.user_id = n.user_id and s.second_reminder_minutes is not null))
			""", nativeQuery = true)
	boolean isSecondReminderTurnedOff(@Param("id") long id, @Param("secondKeySuffix") String secondKeySuffix);

	/**
	 * 실패한 알림을 발송 대기로 되돌려 곧바로 다시 보내게 한다 (관리자 재시도, 5.17, S24). 만료된 것은 되돌리지 않는다. 시도 횟수와 실패 까닭은 남긴다.
	 *
	 * @return 바꾼 행 수. 0이면 실패 상태가 아니거나 만료됐다
	 */
	@Transactional
	@Modifying
	@Query(value = """
			update studybot.notifications set status = 'PENDING', locked_until = null, next_attempt_at = :now
			where id = :id and status = 'FAILED' and expires_at > :now
			""", nativeQuery = true)
	int retryFailed(@Param("id") long id, @Param("now") Instant now);

	/**
	 * 만든 시각이 {@code createdBefore} 이하인 알림 행을 ID 순서로 {@code limit}개까지 지운다 (보관 기간 정리, security.md 9.8 '알림 기록
	 * 만든 뒤 90일', S15 후속). 상태와 상관없다. 발송기가 가져간 행이 그사이 지워져도 결과 기록은 {@code status}·{@code locked_until}이 같을
	 * 때만 바꾸니 0행 갱신으로 끝난다.
	 *
	 * @return 지운 행 수
	 */
	@Modifying
	@Query(value = """
			delete from studybot.notifications
			where id in (
				select id from studybot.notifications
				where created_at <= :createdBefore
				order by id
				limit :limit)
			""", nativeQuery = true)
	int deleteCreatedBefore(@Param("createdBefore") Instant createdBefore, @Param("limit") int limit);

}
