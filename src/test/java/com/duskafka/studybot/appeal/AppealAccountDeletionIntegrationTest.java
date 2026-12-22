package com.duskafka.studybot.appeal;

import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.ledger.LedgerRows.Entry;
import com.duskafka.studybot.ledger.LedgerRows.LedgerStudy;
import com.duskafka.studybot.notification.NotificationRows.NotificationRow;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;

/** 계정 삭제의 이의 단계 (S22 만들 것 8, 5.16, 9.8). */
class AppealAccountDeletionIntegrationTest extends AppealTestSupport {

	@Test
	@DisplayName("S22: 신청자가 계정을 삭제하면 이름은 익명이 되고 사유·증거 링크가 지워진다. 행·결정 시각·정정된 판정과 원장은 남는다")
	void applicantIsAnonymised() {
		LedgerStudy study = study("s22-del-applicant", "FINE");
		judge(study);
		long appealId = filedId(fileJudgment(study.memberId(), study.studyId(), DAY));
		ok(decide(study.ownerId(), study.studyId(), appealId, "ACCEPTED"));
		Instant decidedAt = appeal(appealId).decidedAt();
		List<Entry> entries = ledger.entries(study.studyId());

		assertThat(api.delete(study.memberId(), "/api/me")).hasStatus(HttpStatus.OK);

		AppealRow row = appeal(appealId);
		assertThat(row.status()).isEqualTo("ACCEPTED");
		assertThat(row.reason()).isNull();
		assertThat(row.evidenceUrl()).isNull();
		assertThat(row.decidedAt()).isEqualTo(decidedAt);
		assertThat(row.decidedBy()).isEqualTo(study.ownerId());
		assertThat(day(study.studyId(), study.memberId()).result()).isEqualTo("SUCCESS");
		assertThat(ledger.entries(study.studyId())).isEqualTo(entries);
		JsonNode shown = ok(list(study.ownerId(), study.studyId())).get("content").get(0);
		assertThat(shown.get("applicant").get("login").asString()).isEqualTo("탈퇴한 사용자");
		assertThat(shown.get("reason").isNull()).isTrue();
	}

	@Test
	@DisplayName("S22: 결정한 사람이 계정을 삭제하면 결정자가 익명이 된다. 신청자의 사유는 남는다")
	void deciderIsAnonymised() {
		LedgerStudy study = study("s22-del-decider", "FINE");
		judge(study);
		long appealId = filedId(fileJudgment(study.memberId(), study.studyId(), DAY));
		ok(decide(study.ownerId(), study.studyId(), appealId, "ACCEPTED"));
		assertThat(api.patchJson(study.ownerId(), "/api/studies/{id}", "{\"ownerUserId\": " + study.memberId() + "}",
				study.studyId()))
			.hasStatus2xxSuccessful();

		assertThat(api.delete(study.ownerId(), "/api/me")).hasStatus(HttpStatus.OK);

		JsonNode shown = ok(detail(study.memberId(), study.studyId(), appealId)).get("appeal");
		assertThat(shown.get("decidedBy").get("login").asString()).isEqualTo("탈퇴한 사용자");
		assertThat(shown.get("decidedAt").isNull()).isFalse();
		assertThat(shown.get("reason").asString()).isEqualTo("23:59에 push했어요");
	}

	@Test
	@DisplayName("S22: 신청자가 계정을 삭제하면 열린 이의는 바로 EXPIRED로 닫힌다. 판정과 원장은 그대로고 삭제한 사람에게는 알리지 않는다")
	void openAppealOfTheApplicantIsClosed() {
		LedgerStudy study = study("s22-del-open", "FINE");
		judge(study);
		long appealId = filedId(fileJudgment(study.memberId(), study.studyId(), DAY));

		assertThat(api.delete(study.memberId(), "/api/me")).hasStatus(HttpStatus.OK);

		assertThat(appeal(appealId).status()).isEqualTo("EXPIRED");
		assertThat(appeal(appealId).decidedAt()).isEqualTo(clock.instant());
		assertThat(appeal(appealId).reason()).isNull();
		assertThat(day(study.studyId(), study.memberId()).result()).isEqualTo("FAIL");
		assertThat(notifications.ofStudy(study.studyId(), "APPEAL")).extracting(NotificationRow::userId)
			.containsExactly(study.ownerId());
	}

	@Test
	@DisplayName("S22: 반대 대상 멤버가 계정을 삭제하면 열린 이의는 EXPIRED로 닫히고 수동 인증 연결이 비며, 신청자에게 한 번 알린다")
	void openAppealAgainstTheTargetIsClosed() {
		LedgerStudy study = study("s22-del-target", "FINE");
		long objector = addMember(study, "s22-del-target-objector");
		long reportId = selfReport(study.studyId(), study.memberId(), "1000");
		long decidedReport = selfReport(study.studyId(), study.memberId(), "1001");
		judge(study);
		long open = filedId(object(objector, study.studyId(), reportId));
		long decided = filedId(object(objector, study.studyId(), decidedReport));
		ok(decide(study.ownerId(), study.studyId(), decided, "REJECTED"));

		assertThat(api.delete(study.memberId(), "/api/me")).hasStatus(HttpStatus.OK);

		assertThat(appeal(open).status()).isEqualTo("EXPIRED");
		assertThat(appeal(open).selfReportId()).isNull();
		assertThat(appeal(open).reason()).as("신청자는 그대로라 사유도 남는다").isNotNull();
		assertThat(appeal(decided).status()).isEqualTo("REJECTED");
		assertThat(appeal(decided).selfReportId()).isNull();
		assertThat(notifications.ofStudy(study.studyId(), "APPEAL")).extracting(NotificationRow::dedupeKey)
			.filteredOn(key -> key.endsWith(":EXPIRED"))
			.containsExactly("APPEAL:" + open + ":EXPIRED");
		JsonNode shown = ok(detail(objector, study.studyId(), open));
		assertThat(shown.get("appeal").get("selfReport").isNull()).isTrue();
		assertThat(shown.get("appeal").get("target").get("login").asString()).isEqualTo("탈퇴한 사용자");
	}

	@Test
	@DisplayName("S22: S22 이전 버전으로 되돌린 동안 계정을 삭제해 남은 이의는 배포 문서의 SQL이 앱과 같게 닫고 사유를 지운다. 다른 사람의 이의는 그대로다")
	void appealsLeftByTheOldVersionAreErasedByTheRollbackSql() throws IOException {
		LedgerStudy study = study("s22-del-rollback", "FINE");
		long other = addMember(study, "s22-del-rollback-other");
		long reportId = selfReport(study.studyId(), other, "1000");
		judge(study);
		long decided = filedId(fileJudgment(study.memberId(), study.studyId(), DAY));
		ok(decide(study.ownerId(), study.studyId(), decided, "REJECTED"));
		long open = filedId(fileJudgment(study.memberId(), study.studyId(), DAY));
		long untouched = filedId(object(study.ownerId(), study.studyId(), reportId));
		AppealRow decidedBefore = appeal(decided);
		AppealRow untouchedBefore = appeal(untouched);
		// 옛 버전의 계정 삭제는 이의를 모른다.
		Instant deletedAt = clock.instant().plusSeconds(60);
		jdbc.sql("""
				update studybot.users set github_id = null, github_login = '탈퇴한 사용자', avatar_url = null, deleted_at = :at
				where id = :id
				""").param("at", Timestamp.from(deletedAt)).param("id", study.memberId()).update();

		String sql = Files.readString(Path.of("deploy", "db", "appeals-erase-deleted-users.sql"));
		jdbc.sql(sql).update();
		AppealRow closed = appeal(open);
		jdbc.sql(sql).update();

		assertThat(closed.status()).isEqualTo("EXPIRED");
		assertThat(closed.decidedAt()).isEqualTo(deletedAt);
		assertThat(closed.ownerRelated()).isFalse();
		assertThat(closed.reason()).isNull();
		assertThat(closed.evidenceUrl()).isNull();
		assertThat(appeal(open)).as("다시 돌려도 그대로").isEqualTo(closed);
		assertThat(appeal(decided)).usingRecursiveComparison().ignoringFields("reason", "evidenceUrl").isEqualTo(decidedBefore);
		assertThat(appeal(decided).reason()).isNull();
		assertThat(appeal(untouched)).isEqualTo(untouchedBefore);
	}

}
