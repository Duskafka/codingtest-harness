package com.duskafka.studybot.notification.admin;

import com.duskafka.studybot.notification.outbox.NotificationStatus;
import com.duskafka.studybot.notification.outbox.NotificationType;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 알림 발송 상태 조회 (관리자 도구, S15 만들 것 5, 5.17 '알림 발송 상태 조회'). 조회 전용 쿼리다 (OD-04 기본안). 내용(payload)과 중복 방지
 * 키는 읽지 않는다. 운영자는 상태·시도·오류만 보면 되고, 내용에는 스터디 이름 같은 문구가 들어 있다.
 *
 * <p>쿼리는 셋이다: 상태별 수(상태 거르기는 빼고), 전체 수, 한 쪽의 목록(최근 것부터). 세 쿼리가 같은 시점을 보도록 REPEATABLE READ로 읽는다
 * (발송기가 그사이 상태를 바꿔도 수와 목록이 어긋나지 않음, S15 후속 CodeRabbit PR #39 리뷰 4, {@code StudyDayBoards}와 같은 방식).
 */
@Component
@RequiredArgsConstructor
class NotificationStatusQuery {

	private static final String ITEM_COLUMNS = """
			id, type, channel, study_id, user_id, study_day, status, attempts, next_attempt_at, sent_at, expires_at,
			last_error, created_at""";

	private final JdbcClient jdbc;

	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
	NotificationStatusPage find(Filter filter, int page, int size) {
		Conditions withoutStatus = conditions(filter, false);
		Conditions all = conditions(filter, true);
		Map<NotificationStatus, Long> counts = new EnumMap<>(NotificationStatus.class);
		for (NotificationStatus status : NotificationStatus.values()) {
			counts.put(status, 0L);
		}
		this.jdbc.sql("select status, count(*) as n from studybot.notifications" + withoutStatus.where() + " group by status")
			.params(withoutStatus.params())
			.query((rs, rowNum) -> Map.entry(rs.getString("status"), rs.getLong("n")))
			.list()
			.forEach(entry -> counts.put(NotificationStatus.valueOf(entry.getKey()), entry.getValue()));
		long total = this.jdbc.sql("select count(*) from studybot.notifications" + all.where())
			.params(all.params())
			.query(Long.class)
			.single();
		Map<String, Object> pageParams = new HashMap<>(all.params());
		pageParams.put("limit", size);
		pageParams.put("offset", (long) page * size);
		List<NotificationStatusItem> items = this.jdbc
			.sql("select " + ITEM_COLUMNS + " from studybot.notifications" + all.where()
					+ " order by id desc limit :limit offset :offset")
			.params(pageParams)
			.query(NotificationStatusQuery::item)
			.list();
		return new NotificationStatusPage(counts, items, page, size, total);
	}

	/** 알림 한 건. 없으면 빈 값. */
	Optional<NotificationStatusItem> findOne(long id) {
		return this.jdbc.sql("select " + ITEM_COLUMNS + " from studybot.notifications where id = :id")
			.param("id", id)
			.query(NotificationStatusQuery::item)
			.optional();
	}

	private static Conditions conditions(Filter filter, boolean withStatus) {
		List<String> clauses = new ArrayList<>();
		Map<String, Object> params = new HashMap<>();
		if (withStatus && filter.status() != null) {
			clauses.add("status = :status");
			params.put("status", filter.status().name());
		}
		if (filter.type() != null) {
			clauses.add("type = :type");
			params.put("type", filter.type().name());
		}
		if (filter.studyId() != null) {
			clauses.add("study_id = :studyId");
			params.put("studyId", filter.studyId());
		}
		if (filter.userId() != null) {
			clauses.add("user_id = :userId");
			params.put("userId", filter.userId());
		}
		return new Conditions(clauses.isEmpty() ? "" : " where " + String.join(" and ", clauses), params);
	}

	private static NotificationStatusItem item(ResultSet rs, int rowNum) throws SQLException {
		return new NotificationStatusItem(rs.getLong("id"), rs.getString("type"), rs.getString("channel"),
				rs.getLong("study_id"), rs.getObject("user_id", Long.class), rs.getObject("study_day", LocalDate.class),
				rs.getString("status"), rs.getInt("attempts"), instant(rs, "next_attempt_at"), instant(rs, "sent_at"),
				instant(rs, "expires_at"), rs.getString("last_error"), instant(rs, "created_at"));
	}

	private static @Nullable Instant instant(ResultSet rs, String column) throws SQLException {
		OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
		return value == null ? null : value.toInstant();
	}

	/** 거르기. 비어 있는 값은 거르지 않는다. */
	record Filter(@Nullable NotificationStatus status, @Nullable NotificationType type, @Nullable Long studyId,
			@Nullable Long userId) {
	}

	private record Conditions(String where, Map<String, Object> params) {
	}

	/**
	 * 한 쪽의 결과.
	 *
	 * @param counts 상태별 수 (상태 거르기는 빼고 센다. 모든 상태가 들어 있음)
	 * @param totalElements 거르기를 모두 적용한 수
	 */
	record NotificationStatusPage(Map<NotificationStatus, Long> counts, List<NotificationStatusItem> items, int page,
			int size, long totalElements) {
	}

	/** 알림 한 건의 발송 상태. 내용(payload)은 담지 않는다. */
	record NotificationStatusItem(long id, String type, String channel, long studyId, @Nullable Long userId,
			@Nullable LocalDate studyDay, String status, int attempts, @Nullable Instant nextAttemptAt,
			@Nullable Instant sentAt, @Nullable Instant expiresAt, @Nullable String lastError,
			@Nullable Instant createdAt) {
	}

}
