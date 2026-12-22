package com.duskafka.studybot.appeal;

import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.ledger.LedgerRows.LedgerStudy;
import com.duskafka.studybot.notification.NotificationRows.NotificationRow;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 이의 알림 (S22 만들 것 6, 5.8 {@code APPEAL}). */
class AppealNotificationIntegrationTest extends AppealTestSupport {

	@Test
	@DisplayName("S22: 신청하면 방장에게, 결정하면 신청자에게 웹 푸시가 한 번씩 만들어진다. 누르면 이의함이 열리고 이름·사유는 없다")
	void filingAndDecisionNotifyOnce() {
		LedgerStudy study = study("s22-notify", "FINE");
		judge(study);

		long appealId = filedId(fileJudgment(study.memberId(), study.studyId(), DAY));

		List<NotificationRow> filed = notifications.ofStudy(study.studyId(), "APPEAL");
		assertThat(filed).hasSize(1);
		assertThat(filed.getFirst().userId()).isEqualTo(study.ownerId());
		assertThat(filed.getFirst().channel()).isEqualTo("WEB_PUSH");
		assertThat(filed.getFirst().dedupeKey()).isEqualTo("APPEAL:" + appealId + ":FILED");
		assertThat(filed.getFirst().payload()).contains("/studies/" + study.studyId() + "/appeals")
			.doesNotContain("23:59에 push했어요")
			.doesNotContain(notifications.loginOf(study.memberId()));
		assertThat(filed.getFirst().expiresAt()).isEqualTo(JUDGED_AT.plus(Duration.ofDays(7)));

		ok(decide(study.ownerId(), study.studyId(), appealId, "ACCEPTED"));

		List<NotificationRow> all = notifications.ofStudy(study.studyId(), "APPEAL");
		assertThat(all).hasSize(2);
		assertThat(all.getLast().userId()).isEqualTo(study.memberId());
		assertThat(all.getLast().dedupeKey()).isEqualTo("APPEAL:" + appealId + ":DECIDED");
		assertThat(all.getLast().payload()).contains("인정");
	}

	@Test
	@DisplayName("S22: 반대가 인정되면 대상 멤버에게도 웹 푸시가 한 번 가고, 실패로 바뀌었으면 그렇다고 알린다. 이름·사유는 없다 (사람이 정함 2026-12-22)")
	void acceptedObjectionNotifiesTheTarget() {
		LedgerStudy study = study("s22-notify-target", "FINE");
		long objector = addMember(study, "s22-notify-target-o");
		long reportId = selfReport(study.studyId(), study.memberId(), "1000");
		judge(study);

		long appealId = filedId(object(objector, study.studyId(), reportId));
		assertThat(toTarget(study)).as("신청했을 때는 알리지 않는다").isEmpty();
		ok(decide(study.ownerId(), study.studyId(), appealId, "ACCEPTED"));

		assertThat(toTarget(study)).singleElement().satisfies(row -> {
			assertThat(row.channel()).isEqualTo("WEB_PUSH");
			assertThat(row.dedupeKey()).isEqualTo("APPEAL:" + appealId + ":OBJECTION_ACCEPTED");
			assertThat(row.payload()).contains("반대가 인정돼 판정이 실패로 바뀌었어요")
				.contains("/studies/" + study.studyId() + "/appeals")
				.doesNotContain("증거와 문제 번호가 달라요")
				.doesNotContain(notifications.loginOf(objector))
				.doesNotContain(notifications.loginOf(study.memberId()));
			assertThat(row.expiresAt()).isEqualTo(JUDGED_AT.plus(Duration.ofDays(7)));
		});
		assertThat(notifications.ofStudy(study.studyId(), "APPEAL")).extracting(NotificationRow::dedupeKey)
			.containsExactlyInAnyOrder("APPEAL:" + appealId + ":FILED", "APPEAL:" + appealId + ":DECIDED",
					"APPEAL:" + appealId + ":OBJECTION_ACCEPTED");
	}

	@Test
	@DisplayName("S22: 판정 전에 인정된 반대는 대상 멤버에게 알리되 실패했다고 하지 않는다. 기각된 반대는 알리지 않는다")
	void targetIsToldOnlyWhatHappened() {
		LedgerStudy study = study("s22-notify-early", "FINE");
		long first = selfReport(study.studyId(), study.memberId(), "1000");
		long second = selfReport(study.studyId(), study.memberId(), "1001");

		ok(decide(study.ownerId(), study.studyId(), filedId(object(study.ownerId(), study.studyId(), first)), "REJECTED"));
		assertThat(toTarget(study)).isEmpty();

		ok(decide(study.ownerId(), study.studyId(), filedId(object(study.ownerId(), study.studyId(), second)), "ACCEPTED"));
		assertThat(toTarget(study)).singleElement()
			.satisfies(row -> assertThat(row.payload()).contains("반대가 인정됐어요").doesNotContain("실패"));
	}

	private List<NotificationRow> toTarget(LedgerStudy study) {
		return notifications.ofStudy(study.studyId(), "APPEAL")
			.stream()
			.filter(row -> Long.valueOf(study.memberId()).equals(row.userId()))
			.toList();
	}

	@Test
	@DisplayName("S22: 거절된 신청과 결정은 알림을 만들지 않는다 (같은 트랜잭션)")
	void refusedRequestsDoNotNotify() {
		LedgerStudy study = study("s22-notify-409", "FINE");
		judge(study);
		long appealId = filedId(fileJudgment(study.memberId(), study.studyId(), DAY));
		assertConflict(fileJudgment(study.memberId(), study.studyId(), DAY), "APPEAL_ALREADY_OPEN");
		ok(decide(study.ownerId(), study.studyId(), appealId, "REJECTED"));
		assertConflict(decide(study.ownerId(), study.studyId(), appealId, "ACCEPTED"), "APPEAL_CLOSED");

		assertThat(notifications.ofStudy(study.studyId(), "APPEAL")).extracting(NotificationRow::dedupeKey)
			.containsExactly("APPEAL:" + appealId + ":FILED", "APPEAL:" + appealId + ":DECIDED");
		assertThat(notifications.ofStudy(study.studyId(), "APPEAL").getLast().payload()).contains("기각");
	}

	@Test
	@DisplayName("S22: 방장이 자기 건을 신청해도 알림은 방장에게 간다 (5.8 표 '신청 → 방장')")
	void ownersOwnAppealNotifiesTheOwner() {
		LedgerStudy study = study("s22-notify-owner", "FINE");
		judge(study);

		filedId(fileJudgment(study.ownerId(), study.studyId(), DAY));

		assertThat(notifications.ofStudy(study.studyId(), "APPEAL")).singleElement()
			.satisfies(row -> assertThat(row.userId()).isEqualTo(study.ownerId()));
	}

}
