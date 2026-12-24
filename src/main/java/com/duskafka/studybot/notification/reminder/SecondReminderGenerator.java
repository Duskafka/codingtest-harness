package com.duskafka.studybot.notification.reminder;

import com.duskafka.studybot.notification.persistence.NotificationSettings;
import com.duskafka.studybot.notification.persistence.NotificationSettingsRepository;
import com.duskafka.studybot.study.ReminderDays;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 두 번째 마감 전 알림 생성 (S28 만들 것 1, 5.8). 켠 사람에게만, 그 사람이 정한 마감 − N분에 만든다. 스케줄은 {@link SecondReminderSchedule}이 건다
 * (1분마다, ShedLock).
 *
 * <ul>
 * <li>켠 사람이 멤버인 활성 스터디만 본다. 스터디마다 트랜잭션 하나로 만들고({@link SecondReminderWriter}), 한 스터디의 오류는 다른 스터디를 막지 않는다 (첫 알림
 * {@link ReminderGenerator}와 같은 방식).</li>
 * <li>진행 지점은 두지 않는다. 시각이 사람마다 달라서다. 그 시각부터 마감까지 매분 다시 보고, 이미 만든 것은 {@code dedupe_key}로 거른다 (이어가기 질문 S27과 같은
 * 방식). 그래서 서버가 꺼져 있었거나 시각이 지난 뒤에 켜도 마감 전이면 다음 실행에 만든다.</li>
 * </ul>
 *
 * <p>지표: {@code studybot.notification.second-reminder.errors}(스터디마다 생성에 실패한 수).
 */
@Slf4j
@Component
public class SecondReminderGenerator {

	private final NotificationSettingsRepository settings;

	private final ReminderDays reminderDays;

	private final SecondReminderWriter writer;

	private final Counter errorCounter;

	SecondReminderGenerator(NotificationSettingsRepository settings, ReminderDays reminderDays,
			SecondReminderWriter writer, MeterRegistry meterRegistry) {
		this.settings = settings;
		this.reminderDays = reminderDays;
		this.writer = writer;
		this.errorCounter = Counter.builder("studybot.notification.second-reminder.errors")
			.description("두 번째 마감 전 알림 생성에 실패한 스터디 수")
			.register(meterRegistry);
	}

	/**
	 * 켠 사람이 있는 활성 스터디마다 알림을 만든다.
	 *
	 * @return 새로 넣은 알림 수
	 */
	public int run() {
		Map<Long, Integer> minutesByUser = minutesByUser();
		int created = 0;
		for (Map.Entry<Long, Set<Long>> study : this.reminderDays.activeStudiesOf(minutesByUser.keySet()).entrySet()) {
			try {
				created += remindStudy(study.getKey(), study.getValue(), minutesByUser);
			}
			catch (RuntimeException ex) {
				log.error("두 번째 마감 전 알림을 만들지 못했어요: study={}", study.getKey(), ex);
				this.errorCounter.increment();
			}
		}
		if (created > 0) {
			log.info("두 번째 마감 전 알림: {}개 만듦", created);
		}
		return created;
	}

	/**
	 * 스터디 하나의 알림을 만든다.
	 *
	 * @return 새로 넣은 알림 수
	 */
	public int remindStudy(long studyId) {
		Map<Long, Integer> minutesByUser = minutesByUser();
		return remindStudy(studyId,
				this.reminderDays.activeStudiesOf(minutesByUser.keySet()).getOrDefault(studyId, Set.of()), minutesByUser);
	}

	private int remindStudy(long studyId, Set<Long> members, Map<Long, Integer> minutesByUser) {
		return this.writer.remind(studyId,
				members.stream().collect(Collectors.toMap(userId -> userId, minutesByUser::get)));
	}

	/** 두 번째 알림을 켠 사람 → 마감 몇 분 전인지. */
	private Map<Long, Integer> minutesByUser() {
		return this.settings.findWithSecondReminder()
			.stream()
			.collect(Collectors.toMap(NotificationSettings::getUserId, NotificationSettings::getSecondReminderMinutes));
	}

}
