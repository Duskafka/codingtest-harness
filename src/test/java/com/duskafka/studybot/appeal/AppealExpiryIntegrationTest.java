package com.duskafka.studybot.appeal;

import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.appeal.expiry.AppealExpiryBatch;
import com.duskafka.studybot.ledger.LedgerRows.Entry;
import com.duskafka.studybot.ledger.LedgerRows.LedgerStudy;
import com.duskafka.studybot.notification.NotificationRows.NotificationRow;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 7일 자동 기각 (S22 만들 것 5, R11, OD-12). */
class AppealExpiryIntegrationTest extends AppealTestSupport {

	@Autowired
	private AppealExpiryBatch expiry;

	@Test
	@DisplayName("S22: 신청하고 7일이 되면 EXPIRED가 되고, 판정·원장은 그대로이며, 신청자에게 한 번 알린다. 두 번 돌려도 같다")
	void expiresAfterSevenDaysOnce() {
		LedgerStudy study = study("s22-expire", "FINE");
		judge(study);
		long appealId = filedId(fileJudgment(study.memberId(), study.studyId(), DAY));
		Day before = day(study.studyId(), study.memberId());
		List<Entry> entries = ledger.entries(study.studyId());

		clock.setInstant(JUDGED_AT.plus(Duration.ofDays(7)).minusSeconds(1));
		expiry.run();
		assertThat(appeal(appealId).status()).as("7일이 되기 전").isEqualTo("OPEN");

		clock.setInstant(JUDGED_AT.plus(Duration.ofDays(7)));
		expiry.run();
		expiry.run();

		AppealRow row = appeal(appealId);
		assertThat(row.status()).isEqualTo("EXPIRED");
		assertThat(row.decidedBy()).isNull();
		assertThat(row.decidedAt()).isEqualTo(JUDGED_AT.plus(Duration.ofDays(7)));
		assertThat(row.ownerRelated()).isFalse();
		assertThat(day(study.studyId(), study.memberId())).isEqualTo(before);
		assertThat(ledger.entries(study.studyId())).isEqualTo(entries);
		List<NotificationRow> expired = notifications.ofStudy(study.studyId(), "APPEAL")
			.stream()
			.filter(row2 -> row2.dedupeKey().equals("APPEAL:" + appealId + ":EXPIRED"))
			.toList();
		assertThat(expired).singleElement()
			.satisfies(notification -> assertThat(notification.userId()).isEqualTo(study.memberId()));
	}

	@Test
	@DisplayName("S22: 이미 결정한 이의와 아직 7일이 되지 않은 이의는 자동 기각하지 않는다")
	void onlyOverdueOpenAppealsExpire() {
		LedgerStudy study = study("s22-expire-other", "FINE");
		long reportId = selfReport(study.studyId(), study.ownerId(), "1000");
		judge(study);
		long decided = filedId(fileJudgment(study.memberId(), study.studyId(), DAY));
		ok(decide(study.ownerId(), study.studyId(), decided, "REJECTED"));
		clock.setInstant(JUDGED_AT.plus(Duration.ofHours(10)));
		long recent = filedId(object(study.memberId(), study.studyId(), reportId));

		clock.setInstant(JUDGED_AT.plus(Duration.ofDays(7)));
		expiry.run();

		assertThat(appeal(decided).status()).isEqualTo("REJECTED");
		assertThat(appeal(recent).status()).isEqualTo("OPEN");
	}

}
