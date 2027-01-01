package com.duskafka.studybot.notification.outbox;

import com.duskafka.studybot.notification.persistence.Notification;
import com.duskafka.studybot.notification.persistence.NotificationRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * 알림 outbox에 행을 넣는다 (5.8 '스케줄러(생성)와 발송기(전송)를 분리'). 알림을 만드는 쪽(마감 전 알림과 두 번째 알림, 규칙 변경, 디스코드 현황, 결과
 * 알림, 디스코드 꺼짐, 주간 정산, 이의, 이어가기 질문, 기수 요약)은 이것만 부른다. 보내는 일은 발송기가 따로 한다.
 *
 * <p>같은 {@code dedupe_key}는 한 번만 들어간다 (5.8 '중복 생성 금지', T15). 부르는 쪽 트랜잭션 안에서만 부른다. 알림을 만드는 일(진행 지점
 * 올리기, 규칙 변경)과 같은 트랜잭션에 들어가야 둘 중 하나만 남는 일이 없다.
 *
 * <p>지표: {@code studybot.notification.created}(종류별로 새로 넣은 알림 수, {@code type} 태그).
 */
@Component
@RequiredArgsConstructor
public class NotificationOutbox {

	/** 두 번째 마감 전 알림의 키 끝 (S28). 종류는 첫 알림과 같은 {@code REMINDER}라 키로만 가른다. */
	public static final String SECOND_REMINDER_SUFFIX = ":second";

	private final NotificationRepository notifications;

	private final JsonMapper jsonMapper;

	private final MeterRegistry meterRegistry;

	private final Clock clock;

	/**
	 * 웹 푸시 알림을 넣는다. 처음 시도 시각은 지금이다.
	 *
	 * @return 새로 넣었는지. 같은 키가 이미 있으면 거짓이다
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public boolean addWebPush(NewWebPush notification) {
		return addWebPush(notification, this.clock.instant());
	}

	/**
	 * 웹 푸시 알림을 지금 넣고 {@code firstAttemptAt}부터 보낸다 (기수 요약, S27). 지나간 시각이면 바로 보낸다.
	 *
	 * @return 새로 넣었는지. 같은 키가 이미 있으면 거짓이다
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public boolean addWebPush(NewWebPush notification, Instant firstAttemptAt) {
		int inserted = this.notifications.insertIfAbsent(notification.type().name(), NotificationChannel.WEB_PUSH.name(),
				notification.studyId(), notification.userId(), notification.studyDay(), notification.dedupeKey(),
				this.jsonMapper.writeValueAsString(notification.message()), firstAttemptAt, notification.expiresAt(),
				this.clock.instant());
		if (inserted == 1) {
			this.meterRegistry.counter("studybot.notification.created", "type", notification.type().name()).increment();
		}
		return inserted == 1;
	}

	/**
	 * 디스코드 스터디 채널 알림을 넣는다 (S14). 받는 사람이 없다. {@code message}는 웹 푸시와 같은 모양이고 개인정보를 넣지 않는다. 임베드(멤버
	 * 이름 포함)는 발송기가 보낼 때 DB에서 만든다 (S14 PR 판단 기록). 처음 시도 시각은 지금이다.
	 *
	 * @return 새로 넣었는지. 같은 키가 이미 있으면 거짓이다
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public boolean addDiscord(NewDiscordPost notification) {
		return addDiscord(notification, this.clock.instant());
	}

	/**
	 * 디스코드 스터디 채널 알림을 지금 넣고 {@code firstAttemptAt}부터 보낸다 (기수 요약, S27). 지나간 시각이면 바로 보낸다.
	 *
	 * @return 새로 넣었는지. 같은 키가 이미 있으면 거짓이다
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public boolean addDiscord(NewDiscordPost notification, Instant firstAttemptAt) {
		int inserted = this.notifications.insertIfAbsent(notification.type().name(), NotificationChannel.DISCORD.name(),
				notification.studyId(), null, notification.studyDay(), notification.dedupeKey(),
				this.jsonMapper.writeValueAsString(notification.message()), firstAttemptAt, notification.expiresAt(),
				this.clock.instant());
		if (inserted == 1) {
			this.meterRegistry.counter("studybot.notification.created", "type", notification.type().name()).increment();
		}
		return inserted == 1;
	}

	/**
	 * 새 규칙 알림을 넣은 뒤, 같은 스터디에서 같은 사람들에게 아직 보내지 않은 옛 규칙 알림을 SKIPPED로 끝낸다 (S25 후속). 그래서 발송을 기다리는 규칙
	 * 알림은 보통 스터디·사람마다 하나다. 그때 발송기가 잡고 있던 것은 남을 수 있고, 발송 직전 재확인이 건너뛴다.
	 *
	 * @param userIds 새 알림을 받은 사람
	 * @param latestKeys 방금 넣은 알림의 키
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public void skipSupersededRuleNotices(long studyId, Collection<Long> userIds, Collection<String> latestKeys) {
		if (!userIds.isEmpty()) {
			this.notifications.skipSupersededRuleNotices(studyId, userIds, latestKeys);
		}
	}

	/**
	 * 이 키들 중 이미 넣은 것. 답을 받을 때까지 매분 같은 대상을 보는 작업(이어가기 질문, S27)이 이미 넣은 알림을 다시 넣어 보지 않게 한다. 중복을 막는 것은
	 * 이 확인이 아니라 {@code dedupe_key} UNIQUE다.
	 */
	@Transactional(readOnly = true)
	public Set<String> alreadyAdded(Collection<String> dedupeKeys) {
		return dedupeKeys.isEmpty() ? Set.of() : this.notifications.findExistingKeys(dedupeKeys);
	}

	/** 이 키들로 이미 넣은 알림의 지금 상태 (두 번째 알림, S28). 넣은 적이 없는 키는 빠진다. */
	@Transactional(readOnly = true)
	public Map<String, AddedNotification> statesOf(Collection<String> dedupeKeys) {
		return dedupeKeys.isEmpty() ? Map.of()
				: this.notifications.findByDedupeKeyIn(dedupeKeys)
					.stream()
					.collect(Collectors.toMap(Notification::getDedupeKey,
							row -> new AddedNotification(NotificationStatus.valueOf(row.getStatus()), row.getSentAt())));
	}

	/** 마감 전 알림의 키 (5.8 표). */
	public static String reminderKey(long studyId, long userId, LocalDate studyDay) {
		return "REMINDER:" + studyId + ":" + userId + ":" + studyDay;
	}

	/**
	 * 두 번째 마감 전 알림의 키 (S28). 첫 알림의 키({@link #reminderKey})에 {@value #SECOND_REMINDER_SUFFIX}를 붙여 하루에 하나씩만 들어간다 (5.8 표에
	 * 없는 형식이라 S28 PR 스펙 변경 제안).
	 */
	public static String secondReminderKey(long studyId, long userId, LocalDate studyDay) {
		return reminderKey(studyId, userId, studyDay) + SECOND_REMINDER_SUFFIX;
	}

	/** 공유 유도의 키 (5.8 표). */
	public static String sharePromptKey(long studyId, LocalDate studyDay) {
		return "SHARE_PROMPT:" + studyId + ":" + studyDay;
	}

	/** 규칙 변경의 키 (5.8 표). 규칙 버전 ID는 바뀐 뒤의 마지막 버전이다. */
	public static String ruleChangedKey(long studyId, long ruleId, long userId) {
		return "RULE:" + studyId + ":" + ruleId + ":" + userId;
	}

	/**
	 * 예정된 규칙 변경 취소의 키. 규칙 버전 ID는 취소된 마지막 예정 버전이다. 그 변경을 알린 키({@link #ruleChangedKey})와 겹치지 않게
	 * {@code :cancelled}를 붙인다 (사람이 정함 2026-11-28 '취소도 알림', 5.8 표에 없는 형식이라 S13 PR 스펙 변경 제안).
	 */
	public static String ruleChangeCancelledKey(long studyId, long cancelledRuleId, long userId) {
		return ruleChangedKey(studyId, cancelledRuleId, userId) + ":cancelled";
	}

	/** 디스코드 현황 게시의 키 (5.8 표). */
	public static String discordStatusKey(long studyId, LocalDate studyDay) {
		return "DISCORD_STATUS:" + studyId + ":" + studyDay;
	}

	/** 판정 결과 알림의 키 (5.8 표). 채널(디스코드·방장 웹 푸시)과 상관없이 하루에 하나다 (S14 수용 기준). */
	public static String dailyResultKey(long studyId, LocalDate studyDay) {
		return "DAILY_RESULT:" + studyId + ":" + studyDay;
	}

	/**
	 * 디스코드 결과 알림을 방장 웹 푸시로 대신 보낼 때의 키 (사람이 정함, 2026-11-28 PR #37 열린 질문 7). 디스코드 행의 키
	 * ({@link #dailyResultKey})와 겹치지 않게 {@code :owner}를 붙인다. 5.8 표에 없는 형식이라 S14 PR 스펙 변경 제안.
	 */
	public static String dailyResultOwnerKey(long studyId, LocalDate studyDay) {
		return dailyResultKey(studyId, studyDay) + ":owner";
	}

	/** 주간 정산 알림의 키 (5.8 표). {@code weekStart}는 그 주의 월요일이다. 채널(디스코드·방장 웹 푸시)과 상관없이 한 주에 하나다. */
	public static String weeklySettlementKey(long studyId, LocalDate weekStart) {
		return "WEEKLY:" + studyId + ":" + weekStart;
	}

	/**
	 * 디스코드 주간 정산을 방장 웹 푸시로 대신 보낼 때의 키 (사람이 정함 2026-12-22 S21 세션 "방장 웹 푸시로 대신"). {@link #dailyResultOwnerKey}와
	 * 같은 방식이다 (5.8 표에 없는 형식이라 S21 PR 스펙 변경 제안).
	 */
	public static String weeklySettlementOwnerKey(long studyId, LocalDate weekStart) {
		return weeklySettlementKey(studyId, weekStart) + ":owner";
	}

	/** 이의 알림의 키 (5.8 표 {@code APPEAL:{id}:{event}}). {@code event}는 신청·결정·자동 닫힘과, 대상 멤버에게
	 * 보내는 반대 인정이고, 이의마다 한 번씩이다 (S22). */
	public static String appealKey(long appealId, String event) {
		return "APPEAL:" + appealId + ":" + event;
	}

	/** 이어가기 질문의 키. 한 기수에 한 사람에게 한 번이다 (S27. 5.8 표에 없는 형식이라 S27 PR 스펙 변경 제안). */
	public static String seasonContinueKey(long studyId, int seasonSeq, long userId) {
		return "SEASON_CONTINUE:" + studyId + ":" + seasonSeq + ":" + userId;
	}

	/** 기수 요약 웹 푸시의 키 (5.8 표). 한 기수에 한 사람에게 하나다 (S27). */
	public static String seasonSummaryKey(long studyId, int seasonSeq, long userId) {
		return seasonSummaryChannelKey(studyId, seasonSeq) + ":" + userId;
	}

	/** 기수 요약 디스코드 채널 게시의 키 (5.8 표). 한 기수에 하나다 (S27). */
	public static String seasonSummaryChannelKey(long studyId, int seasonSeq) {
		return "SEASON:" + studyId + ":" + seasonSeq;
	}

	/**
	 * 디스코드 꺼짐 알림의 키. 등록 리비전마다 하나다. 같은 웹훅이 404·401·403을 여러 번 받아도 방장에게 한 번만 알리고, 다시 등록한 웹훅이 또 지워지면 다시
	 * 알린다 (5.8 표에 없는 형식이라 S14 PR 스펙 변경 제안).
	 */
	public static String discordDisabledKey(long studyId, long revision) {
		return "DISCORD_DISABLED:" + studyId + ":" + revision;
	}

	/**
	 * 이미 넣은 알림의 지금 상태 (S28).
	 *
	 * @param sentAt 보낸 시각. 보내지 않았으면 {@code null}
	 */
	public record AddedNotification(NotificationStatus status, @Nullable Instant sentAt) {

		public AddedNotification {
			Objects.requireNonNull(status, "status");
		}

	}

	/**
	 * 넣을 웹 푸시 알림.
	 *
	 * @param studyDay 알림이 가리키는 스터디 일. 날과 상관없으면 {@code null}
	 * @param expiresAt 이 시각이 지나면 보내지 않는다
	 */
	public record NewWebPush(NotificationType type, long studyId, long userId, @Nullable LocalDate studyDay,
			String dedupeKey, PushMessage message, Instant expiresAt) {

		public NewWebPush {
			Objects.requireNonNull(type, "type");
			Objects.requireNonNull(dedupeKey, "dedupeKey");
			Objects.requireNonNull(message, "message");
			Objects.requireNonNull(expiresAt, "expiresAt");
		}

	}

	/**
	 * 넣을 디스코드 스터디 채널 알림.
	 *
	 * @param studyDay 알림이 가리키는 스터디 일
	 * @param message 저장할 요약 (개인정보 없음). 디스코드로 보내는 임베드는 발송할 때 만든다
	 * @param expiresAt 이 시각이 지나면 보내지 않는다
	 */
	public record NewDiscordPost(NotificationType type, long studyId, LocalDate studyDay, String dedupeKey,
			PushMessage message, Instant expiresAt) {

		public NewDiscordPost {
			Objects.requireNonNull(type, "type");
			Objects.requireNonNull(studyDay, "studyDay");
			Objects.requireNonNull(dedupeKey, "dedupeKey");
			Objects.requireNonNull(message, "message");
			Objects.requireNonNull(expiresAt, "expiresAt");
		}

	}

}
