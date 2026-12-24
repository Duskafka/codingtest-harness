package com.duskafka.studybot.notification.reminder;

import com.duskafka.studybot.notification.outbox.NotificationOutbox;
import com.duskafka.studybot.notification.outbox.NotificationOutbox.AddedNotification;
import com.duskafka.studybot.notification.outbox.NotificationOutbox.NewWebPush;
import com.duskafka.studybot.notification.outbox.NotificationType;
import com.duskafka.studybot.progress.ReminderTargets;
import com.duskafka.studybot.progress.ReminderTargets.Remaining;
import com.duskafka.studybot.progress.ReminderTargets.ReminderDay;
import com.duskafka.studybot.study.ReminderDays;
import com.duskafka.studybot.study.ReminderDays.DueSecondReminder;
import java.time.Instant;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 스터디 하나의 두 번째 마감 전 알림을 한 트랜잭션으로 만든다 (S28 만들 것 1). 대상은 첫 알림과 같은 계산이다({@link ReminderTargets}: 아직 남았고, 면제권을 쓰지
 * 않았고, 쉬는 날이 아니고, 탈퇴하지 않은 멤버). 만료도 같은 그날 마감이고, 보내기 직전에 발송기가 첫 알림처럼 다시 확인한다 (T16). 그새 껐으면 그때 건너뛴다.
 *
 * <p>종류를 첫 알림과 같은 {@code REMINDER}로 두고 {@code dedupe_key}로만 가른다. 재확인, Topic, 긴급도, 전환율이 모두 '마감 전 알림'으로 같아서다 (결정 제안서
 * 021). 공유 유도와 디스코드 현황은 만들지 않는다. 이 알림은 멤버가 자기 것만 켠 설정이다.
 *
 * <p>스터디 행을 잠그지 않는다. 알림을 넣으면 받는 사람의 행을 {@code FOR KEY SHARE}로 잡으니, 스터디 행까지 잡고 있으면 계정 삭제와 서로 기다릴 수 있다 (결정 제안서
 * 011).
 */
@Component
@RequiredArgsConstructor
class SecondReminderWriter {

	private final ReminderDays reminderDays;

	private final ReminderTargets reminderTargets;

	private final NotificationOutbox outbox;

	/**
	 * 시각이 된 사람 중 아직 남은 멤버에게 두 번째 알림을 넣는다.
	 *
	 * @param minutesByUser 켠 사람 → 마감 몇 분 전인지
	 * @return 새로 넣은 알림 수
	 */
	@Transactional
	public int remind(long studyId, Map<Long, Integer> minutesByUser) {
		return this.reminderDays.secondDue(studyId, minutesByUser.values())
			.map(due -> remind(due, usersToRemind(due, minutesByUser)))
			.orElse(0);
	}

	private int remind(DueSecondReminder due, Set<Long> userIds) {
		if (userIds.isEmpty()) {
			return 0;
		}
		ReminderDay day = this.reminderTargets.remainingOn(due.studyId(), due.studyDay());
		int created = 0;
		for (Remaining member : day.remaining()) {
			if (!userIds.contains(member.userId())) {
				continue;
			}
			boolean added = this.outbox.addWebPush(new NewWebPush(NotificationType.REMINDER, due.studyId(), member.userId(),
					day.studyDay(), NotificationOutbox.secondReminderKey(due.studyId(), member.userId(), day.studyDay()),
					ReminderMessages.secondReminder(due.studyId(), due.studyName(), member.problemsLeft(), day.deadline(),
							due.zoneId()),
					day.deadline()));
			created += added ? 1 : 0;
		}
		return created;
	}

	/** 자기 시각이 됐고, 두 번째 알림을 아직 만들지 않았고, 첫 알림과 겹치지 않는 사람. */
	private Set<Long> usersToRemind(DueSecondReminder due, Map<Long, Integer> minutesByUser) {
		Set<String> keys = new HashSet<>();
		for (long userId : minutesByUser.keySet()) {
			keys.add(NotificationOutbox.reminderKey(due.studyId(), userId, due.studyDay()));
			keys.add(NotificationOutbox.secondReminderKey(due.studyId(), userId, due.studyDay()));
		}
		Map<String, AddedNotification> added = this.outbox.statesOf(keys);
		Set<Long> userIds = new HashSet<>();
		minutesByUser.forEach((userId, minutes) -> {
			Instant at = due.dueAt().get(minutes);
			AddedNotification first = added.get(NotificationOutbox.reminderKey(due.studyId(), userId, due.studyDay()));
			boolean alreadyAdded = added
				.containsKey(NotificationOutbox.secondReminderKey(due.studyId(), userId, due.studyDay()));
			if (at != null && !alreadyAdded && !firstCovers(first, at)) {
				userIds.add(userId);
			}
		});
		return userIds;
	}

	/**
	 * 첫 알림이 두 번째를 대신하는지. 첫 알림이 아직 기다리는 중이거나(방해 금지, 재시도) 두 번째 시각이 지나서야 나갔으면, 거의 같은 알림 둘이 잇달아 가지 않게 두 번째를
	 * 만들지 않는다. 기다리던 첫 알림이 끝내 가지 못하면(실패·건너뜀) 다음 실행에서 만든다. 만료됐으면 만들지 않는다. 둘의 만료가 같은 마감이라 만들어도 보내지 못한다.
	 */
	private static boolean firstCovers(@Nullable AddedNotification first, Instant secondAt) {
		if (first == null) {
			return false;
		}
		return switch (first.status()) {
			case PENDING, SENDING, EXPIRED -> true;
			case SENT -> first.sentAt() != null && !first.sentAt().isBefore(secondAt);
			case FAILED, SKIPPED -> false;
		};
	}

}
