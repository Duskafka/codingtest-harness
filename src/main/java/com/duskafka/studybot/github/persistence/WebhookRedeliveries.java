package com.duskafka.studybot.github.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * 누락 복구의 재전송 기록과 확인 지점 (V14 {@code webhook_redeliveries}, {@code webhook_recovery_checkpoint}, S19, 5.14 처리 순서 1).
 *
 * <p>복구 작업({@code github.recovery})이 실패한 전달을 GUID마다 한 행으로 남기고 재전송을 요청한다. 수신함 워커는 처리할 때 GUID로 이 행을
 * 찾아 원래 전달 시각으로 인정한다 (R3). 상태와 그 뜻은 마이그레이션 주석에 있다.
 *
 * <p>읽기·쓰기는 {@link JdbcClient}로 한다. 네이티브 쿼리의 프로젝션으로 {@code timestamptz}를 {@code Instant}로 받는 변환에 기대지 않으려는
 * 것이다 ({@code notification.persistence.NotificationQueue}와 같음). JPA 트랜잭션 관리자가 같은 JDBC 연결을 내주므로 부르는 쪽 트랜잭션
 * 안에서 돈다. 상태를 바꾸는 쓰기는 모두 조건부라, 겹친 실행이 같은 전달을 두 번 요청하거나 결과를 덮지 않는다.
 */
@Component
@RequiredArgsConstructor
public class WebhookRedeliveries {

	private static final String COLUMNS = """
			id, delivery_guid, event_type, github_delivery_id, original_delivered_at, status, request_count,
			first_requested_at, last_requested_at
			""";

	private final JdbcClient jdbc;

	/** 확인 지점: 복구 작업이 전달 목록을 이 시각까지 봤다. 처음이면 빈 값이다. */
	public Optional<Instant> checkpoint() {
		return this.jdbc.sql("select checked_until from studybot.webhook_recovery_checkpoint where id = 1")
			.query((rs, rowNum) -> instant(rs, "checked_until"))
			.optional();
	}

	/** 확인 지점을 남긴다 (없으면 만든다). */
	public void saveCheckpoint(Instant checkedUntil, Instant now) {
		this.jdbc.sql("""
				insert into studybot.webhook_recovery_checkpoint (id, checked_until, updated_at)
				values (1, :checkedUntil, :now)
				on conflict (id) do update set checked_until = excluded.checked_until, updated_at = excluded.updated_at
				""").param("checkedUntil", utc(checkedUntil)).param("now", utc(now)).update();
	}

	/** GUID의 재전송 기록. */
	public Optional<Redelivery> findByGuid(String deliveryGuid) {
		return this.jdbc.sql("select " + COLUMNS + " from studybot.webhook_redeliveries where delivery_guid = :guid")
			.param("guid", deliveryGuid)
			.query(WebhookRedeliveries::redelivery)
			.optional();
	}

	/**
	 * 실패한 전달을 요청할 차례({@code PENDING})로 남긴다. 같은 GUID가 이미 있으면 아무것도 하지 않는다.
	 *
	 * @return 새로 남겼으면 참
	 */
	public boolean insertPendingIfAbsent(String deliveryGuid, String eventType, long githubDeliveryId,
			Instant originalDeliveredAt, Instant now) {
		return this.jdbc.sql("""
				insert into studybot.webhook_redeliveries
					(delivery_guid, event_type, github_delivery_id, original_delivered_at, status, request_count, created_at,
					updated_at)
				values (:guid, :eventType, :githubDeliveryId, :originalDeliveredAt, 'PENDING', 0, :now, :now)
				on conflict (delivery_guid) do nothing
				""")
			.param("guid", deliveryGuid)
			.param("eventType", eventType)
			.param("githubDeliveryId", githubDeliveryId)
			.param("originalDeliveredAt", utc(originalDeliveredAt))
			.param("now", utc(now))
			.update() == 1;
	}

	/** 요청할 차례인 행 (오래된 것부터 {@code limit}개). 잠그지 않는다. 요청하기 전에 {@link #claimForRequest}로 잡는다. */
	public List<Redelivery> findPending(int limit) {
		return this.jdbc.sql("select " + COLUMNS + """
				 from studybot.webhook_redeliveries where status = 'PENDING' order by id limit :limit
				""").param("limit", limit).query(WebhookRedeliveries::redelivery).list();
	}

	/**
	 * 요청할 차례인 행을 요청한 것({@code REQUESTED})으로 바꾸고 요청 수를 올린다. 요청하기 전에 이 쓰기를 먼저 커밋해서, 겹친 실행이 같은
	 * 전달을 두 번 요청하지 않는다. 다른 실행이 먼저 잡았거나 요청 수가 다 찼으면 빈 값이다.
	 *
	 * @param maxRequests GUID당 요청 수 상한
	 * @return 잡은 뒤의 행
	 */
	public Optional<Redelivery> claimForRequest(long id, int maxRequests, Instant now) {
		return this.jdbc.sql("update studybot.webhook_redeliveries set status = 'REQUESTED', request_count = request_count + 1,"
				+ " first_requested_at = coalesce(first_requested_at, :now), last_requested_at = :now, updated_at = :now"
				+ " where id = :id and status = 'PENDING' and request_count < :maxRequests returning " + COLUMNS)
			.param("id", id)
			.param("maxRequests", maxRequests)
			.param("now", utc(now))
			.query(WebhookRedeliveries::redelivery)
			.optional();
	}

	/**
	 * 재전송 요청이 실패했다. 잡을 때의 요청 수 그대로인 {@code REQUESTED} 행만 바꾼다.
	 *
	 * @param giveUp 더 요청하지 않음({@code GAVE_UP}). 아니면 다음 실행에서 다시 요청할 차례({@code PENDING})
	 * @return 바꾼 행 수
	 */
	public int recordRequestFailure(long id, int expectedRequestCount, String error, boolean giveUp, Instant now) {
		return this.jdbc.sql("""
				update studybot.webhook_redeliveries set status = :status, last_error = :error, updated_at = :now
				where id = :id and status = 'REQUESTED' and request_count = :expectedRequestCount
				""")
			.param("id", id)
			.param("expectedRequestCount", expectedRequestCount)
			.param("status", giveUp ? "GAVE_UP" : "PENDING")
			.param("error", error)
			.param("now", utc(now))
			.update();
	}

	/**
	 * 요청해서 다시 온 전달도 실패했다 (전달 목록에 요청 뒤의 실패한 재전송이 있음). {@code REQUESTED} 행을 다시 요청할 차례로 돌리거나, 요청 수가
	 * 다 찼으면 더 요청하지 않는다.
	 *
	 * @return 바꾼 행 수
	 */
	public int markRedeliveryFailed(long id, int expectedRequestCount, boolean giveUp, Instant now) {
		return recordRequestFailure(id, expectedRequestCount, "다시 온 전달도 실패했어요", giveUp, now);
	}

	/**
	 * 요청할 차례지만 원래 전달이 너무 오래돼 재전송할 수 없는 행을 더 요청하지 않는 것({@code GAVE_UP})으로 바꾼다.
	 *
	 * @param deliveredBefore 원래 전달 시각이 이보다 앞이면 재전송할 수 없다 (3일, [S35])
	 * @return 바꾼 행
	 */
	public List<Redelivery> giveUpExpired(Instant deliveredBefore, Instant now) {
		return this.jdbc.sql("update studybot.webhook_redeliveries set status = 'GAVE_UP',"
				+ " last_error = '원래 전달이 3일을 넘어 재전송할 수 없어요', updated_at = :now"
				+ " where status = 'PENDING' and original_delivered_at < :deliveredBefore returning " + COLUMNS)
			.param("deliveredBefore", utc(deliveredBefore))
			.param("now", utc(now))
			.query(WebhookRedeliveries::redelivery)
			.list();
	}

	/**
	 * 다시 온 전달을 수신함 워커가 처리했다 ({@code RECEIVED}). 이미 이 수신함 행으로 남겼으면 아무것도 하지 않는다 (관리자가 다시 처리할 때).
	 *
	 * @return 이번에 바꿨으면 참 (지표 '메운 수'를 한 번만 세려고 쓴다)
	 */
	public boolean markReceived(long id, long inboxId, Instant now) {
		return this.jdbc.sql("""
				update studybot.webhook_redeliveries set status = 'RECEIVED', received_inbox_id = :inboxId, updated_at = :now
				where id = :id and status <> 'RECEIVED'
				""").param("id", id).param("inboxId", inboxId).param("now", utc(now)).update() == 1;
	}

	private static Redelivery redelivery(ResultSet rs, int rowNum) throws SQLException {
		return new Redelivery(rs.getLong("id"), rs.getString("delivery_guid"), rs.getString("event_type"),
				rs.getLong("github_delivery_id"), Objects.requireNonNull(instant(rs, "original_delivered_at")),
				RedeliveryStatus.valueOf(rs.getString("status")), rs.getInt("request_count"),
				instant(rs, "first_requested_at"), instant(rs, "last_requested_at"));
	}

	private static @Nullable Instant instant(ResultSet rs, String column) throws SQLException {
		OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
		return value == null ? null : value.toInstant();
	}

	private static OffsetDateTime utc(Instant instant) {
		return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
	}

	/** 재전송 기록의 상태 (V14 주석). */
	public enum RedeliveryStatus {

		PENDING, REQUESTED, RECEIVED, GAVE_UP

	}

	/**
	 * 재전송 기록 한 행.
	 *
	 * @param githubDeliveryId 재전송 요청에 쓰는 GitHub 전달 ID (숫자)
	 * @param originalDeliveredAt 원래 전달 시각. 재전송으로 받은 풀이의 인정 시각이다 (R3)
	 * @param firstRequestedAt 처음 요청한 시각. 요청한 적이 없으면 {@code null}
	 * @param lastRequestedAt 마지막으로 요청한 시각
	 */
	public record Redelivery(long id, String deliveryGuid, String eventType, long githubDeliveryId,
			Instant originalDeliveredAt, RedeliveryStatus status, int requestCount, @Nullable Instant firstRequestedAt,
			@Nullable Instant lastRequestedAt) {
	}

}
