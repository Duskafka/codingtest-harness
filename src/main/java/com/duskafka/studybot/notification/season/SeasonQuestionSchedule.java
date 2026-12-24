package com.duskafka.studybot.notification.season;

import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 이어가기 질문의 스케줄 진입점 (S27 만들 것 1). 주기는 {@code studybot.notification.season-question.cron}(기본 1분마다)이다. 질문은 마감 전
 * 알림과 같은 시각에 열려서 그 알림처럼 1분마다 본다 (사람이 정함 2026-12-24 S27 세션 "마감 전 알림과 같은 시각"). 잠금 시간은
 * {@code notification.reminder.ReminderSchedule}과 같다. 테스트는 {@code "-"}로 끄고 {@link SeasonQuestionGenerator}를 직접 부른다.
 */
@Component
@RequiredArgsConstructor
public class SeasonQuestionSchedule {

	/** ShedLock 잠금 이름. */
	static final String LOCK_NAME = "season-question";

	private final SeasonQuestionGenerator generator;

	@Scheduled(cron = "${studybot.notification.season-question.cron:20 * * * * *}")
	@SchedulerLock(name = LOCK_NAME, lockAtMostFor = "PT10M", lockAtLeastFor = "PT30S")
	public void runScheduled() {
		this.generator.run();
	}

}
