package com.duskafka.studybot.notification.ops;

import com.duskafka.studybot.common.ops.FailureSpike;
import com.duskafka.studybot.common.ops.OpsAlert;
import com.duskafka.studybot.common.ops.OpsAlertKind;
import com.duskafka.studybot.common.ops.OpsAlerts;
import com.duskafka.studybot.common.time.OpsWeek;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * 알림 실패율 급증을 찾아 알린다 (S24 만들 것 3, infra.md 9.9 'P2에 더 할 것', 사람이 정함 2026-12-23 "10건 이상, 50%", "하루 한 번").
 *
 * <p>만든 날(서울)마다 보내기를 마친 알림(SENT·FAILED)을 센다. 푸시 구독이 없어 실패한 것({@code NO_SUBSCRIPTION})은 발송 문제가 아니라 받는
 * 사람이 알림을 켜지 않은 것이라 뺀다. 자정 앞뒤로 실패한 것을 놓치지 않게 오늘과 어제를 본다.
 */
@Component
@RequiredArgsConstructor
public class NotificationFailureCheck {

	private final JdbcClient jdbc;

	private final OpsAlerts alerts;

	private final Clock clock;

	public void run() {
		LocalDate today = OpsWeek.dayOf(this.clock.instant());
		check(today.minusDays(1));
		check(today);
	}

	private void check(LocalDate day) {
		Tally tally = this.jdbc.sql("""
				select count(*) as total, count(*) filter (where status = 'FAILED') as failed from studybot.notifications
				where created_at >= :from and created_at < :to and status in ('SENT', 'FAILED')
					and last_error is distinct from 'NO_SUBSCRIPTION'
				""")
			.param("from", OpsWeek.startOf(day).atOffset(ZoneOffset.UTC))
			.param("to", OpsWeek.startOf(day.plusDays(1)).atOffset(ZoneOffset.UTC))
			.query(Tally.class)
			.single();
		if (FailureSpike.isSpike(tally.failed(), tally.total())) {
			this.alerts.raise(OpsAlert.of(OpsAlertKind.NOTIFICATION_FAILURES, day.toString(), "알림 실패율 급증: " + day + "(서울)에 만든 알림 "
					+ tally.total() + "건 중 " + tally.failed() + "건 실패 (구독 없음 제외). 화면 /admin/ops를 보세요"));
		}
	}

	private record Tally(long total, long failed) {
	}

}
