package com.duskafka.studybot.verification.ops;

import com.duskafka.studybot.common.ops.DailyStat;
import com.duskafka.studybot.common.ops.DailyStats;
import com.duskafka.studybot.common.ops.FailureSpike;
import com.duskafka.studybot.common.ops.OpsAlert;
import com.duskafka.studybot.common.ops.OpsAlertKind;
import com.duskafka.studybot.common.ops.OpsAlerts;
import com.duskafka.studybot.common.time.OpsWeek;
import java.time.Clock;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 식별 실패율 급증을 찾아 알린다 (S24 만들 것 3, infra.md 9.9 'P2에 더 할 것', 사람이 정함 2026-12-23 "10건 이상, 50%", "하루 한 번"). 그날 push에서
 * 처음 기록한 풀이 가운데 확인 대기의 비율을 본다. 백준허브 같은 도구가 커밋 형식을 바꾸면 여기서 먼저 드러난다. 자정 앞뒤를 놓치지 않게 오늘과 어제를
 * 본다.
 */
@Component
@RequiredArgsConstructor
public class IdentificationFailureCheck {

	private final DailyStats stats;

	private final OpsAlerts alerts;

	private final Clock clock;

	public void run() {
		LocalDate today = OpsWeek.dayOf(this.clock.instant());
		check(today.minusDays(1));
		check(today);
	}

	private void check(LocalDate day) {
		long pending = this.stats.totals(DailyStat.SOLVES_PENDING_AT_FIRST, day, day).count();
		long total = pending + this.stats.totals(DailyStat.SOLVES_CONFIRMED_AT_FIRST, day, day).count();
		if (FailureSpike.isSpike(pending, total)) {
			this.alerts.raise(OpsAlert.of(OpsAlertKind.IDENTIFICATION_FAILURES, day.toString(), "식별 실패율 급증: " + day
					+ "(서울)에 push로 받은 풀이 " + total + "건 중 " + pending + "건이 확인 대기. 커밋 형식이 바뀌었는지 보세요"));
		}
	}

}
