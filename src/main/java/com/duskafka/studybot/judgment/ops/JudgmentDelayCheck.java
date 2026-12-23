package com.duskafka.studybot.judgment.ops;

import com.duskafka.studybot.study.JudgingDays;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 판정 시각이 지나고도 판정하지 않은 스터디를 찾아 알린다 (S24 만들 것 3, 사람이 정함 2026-12-23 "오류 즉시, 지연 30분"). 배치가 돌지 않거나, 오래
 * 걸리거나, 오류로 멈춰 있는 경우다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class JudgmentDelayCheck {

	/** 판정 시각(R9)에서 이만큼 지나면 지연으로 본다. 배치는 5분마다 돈다. */
	static final Duration ALLOWED_DELAY = Duration.ofMinutes(30);

	private final JudgingDays judgingDays;

	private final JudgmentAlerts alerts;

	public void run() {
		for (long studyId : this.judgingDays.activeStudyIds()) {
			try {
				this.judgingDays.overdueDay(studyId, ALLOWED_DELAY).ifPresent(day -> this.alerts.delayed(studyId, day));
			}
			catch (RuntimeException ex) {
				// 같은 조회를 하는 판정 배치가 이 스터디를 오류로 알린다.
				log.warn("판정이 늦었는지 확인하지 못했어요: study={}", studyId, ex);
			}
		}
	}

}
