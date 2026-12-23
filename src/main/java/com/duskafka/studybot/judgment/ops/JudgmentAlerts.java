package com.duskafka.studybot.judgment.ops;

import com.duskafka.studybot.common.ops.OpsAlert;
import com.duskafka.studybot.common.ops.OpsAlertKind;
import com.duskafka.studybot.common.ops.OpsAlerts;
import com.duskafka.studybot.common.time.OpsWeek;
import java.time.Clock;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * 판정 배치의 운영 알림 (S24 만들 것 3, 사람이 정함 2026-12-23 "오류 즉시, 지연 30분", "하루 한 번"). 스터디와 스터디 일마다 하루(서울)에 한 번
 * 알린다. 배치는 5분마다 돌아 고칠 때까지 같은 오류가 이어지기 때문이다.
 *
 * <p>알림을 남기지 못해도 예외를 던지지 않는다. 한 스터디의 오류가 다른 판정을 막지 않는다는 규칙(5.10)이 먼저다. 오류는 배치가 이미 로그로 남긴다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class JudgmentAlerts {

	private final OpsAlerts alerts;

	private final Clock clock;

	/** @param studyDay 판정하던 스터디 일. 기수 준비나 판정할 날 조회에서 실패했으면 {@code null} */
	public void failed(long studyId, @Nullable LocalDate studyDay) {
		String subject = studyId + ":" + (studyDay == null ? "PREPARE" : studyDay);
		String what = studyDay == null ? "판정 준비" : "스터디 일 " + studyDay;
		raise(OpsAlertKind.JUDGMENT_FAILED, subject, "판정 배치 오류: 스터디 " + studyId + ", " + what + ". 서버 로그를 확인하세요");
	}

	/** 배치가 스터디 목록을 읽지 못해 아무것도 판정하지 못했다. */
	public void runFailed() {
		raise(OpsAlertKind.JUDGMENT_FAILED, "RUN", "판정 배치 오류: 배치 전체가 실패했어요. 서버 로그를 확인하세요");
	}

	public void delayed(long studyId, LocalDate studyDay) {
		raise(OpsAlertKind.JUDGMENT_DELAYED, studyId + ":" + studyDay, "판정 지연: 스터디 " + studyId + ", 스터디 일 " + studyDay
				+ "의 판정 시각이 " + JudgmentDelayCheck.ALLOWED_DELAY.toMinutes() + "분 넘게 지났어요");
	}

	private void raise(OpsAlertKind kind, String subject, String message) {
		try {
			this.alerts.raise(OpsAlert.of(kind, subject + ":" + OpsWeek.dayOf(this.clock.instant()), message));
		}
		catch (RuntimeException ex) {
			log.error("판정 배치의 운영 알림을 남기지 못했어요: kind={}, subject={}", kind, subject, ex);
		}
	}

}
