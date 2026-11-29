package com.duskafka.studybot.auth;

import static com.duskafka.studybot.progress.StudyDayRows.NOV_1;
import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.judgment.DailyJudgmentBatch;
import com.duskafka.studybot.notification.reminder.ReminderGenerator;
import com.duskafka.studybot.progress.StudyDayRows;
import com.duskafka.studybot.study.JudgingDays;
import com.duskafka.studybot.study.ReminderDays;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * S15 후속: 혼자 남은 방장의 계정 삭제 (R14·5.16, 사람이 정함 2026-11-29 "다른 멤버 없으면 탈퇴 허용", "닫는 상태 CLOSED 추가",
 * "바로 닫고 남은 날은 판정 안 함"). 다른 활성 멤버가 없는 스터디의 방장은 그 스터디에서도 탈퇴하고, 그 스터디는 같은 트랜잭션에서
 * {@code CLOSED}가 된다. 닫힌 스터디는 판정 배치(남은 날 포함)·마감 전 알림에서 빠지고 초대를 받을 수 없다.
 *
 * <p>다른 활성 멤버가 있는 스터디의 방장이면 그대로 409다 ({@code AccountDeletionIntegrationTest#ownerCannotDeleteAccount}).
 */
@IntegrationTest
class AccountDeletionSoleOwnerIntegrationTest {

	private static final LocalDate NOV_19 = LocalDate.of(2026, 11, 19);

	private static final LocalDate NOV_20 = LocalDate.of(2026, 11, 20);

	/** 11-20 정오(서울). 삭제 요청 시각. */
	private static final Instant NOV_20_NOON = seoul(NOV_20, 12, 0);

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	@Autowired
	private DailyJudgmentBatch batch;

	@Autowired
	private JudgingDays judgingDays;

	@Autowired
	private ReminderDays reminderDays;

	@Autowired
	private ReminderGenerator reminderGenerator;

	private StudyDayRows rows;

	private TestApi api;

	@BeforeEach
	void setUp() {
		rows = new StudyDayRows(jdbc);
		api = new TestApi(mvc, jdbc);
		clock.setInstant(NOV_20_NOON);
	}

	@Test
	@DisplayName("T30·S15 후속: 혼자 쓰기 스터디의 방장은 계정을 지울 수 있고, 그 스터디에서 탈퇴하며 스터디는 CLOSED가 된다")
	void soloOwnerLeavesAndStudyCloses() {
		long owner = rows.newUser("solo-owner-leaver");
		long studyId = createStudy(owner, "SOLO");

		MvcTestResult result = api.delete(owner, "/api/me");

		assertThat(result).hasStatus(HttpStatus.OK);
		assertThat(ownerLeftAt(studyId, owner)).isEqualTo(NOV_20_NOON);
		assertThat(status(studyId)).isEqualTo("CLOSED");
		assertThat(jdbc.sql("select deleted_at from studybot.users where id = :id")
			.param("id", owner)
			.query(Timestamp.class)
			.single()).as("계정은 삭제(익명화)됨").isNotNull();
	}

	@Test
	@DisplayName("T30·S15 후속: 방장뿐인 GROUP 스터디도 같고, 멤버로 있던 다른 스터디는 그대로 열려 있다")
	void groupOwnerWithoutOtherMembersLeavesAndOnlyThatStudyCloses() {
		long owner = rows.newUser("group-owner-leaver");
		long otherOwner = rows.newUser("other-study-owner");
		long ownedStudy = createStudy(owner, "GROUP");
		long joinedStudy = createStudy(otherOwner, "GROUP");
		assertThat(api.postJson(owner, "/api/invitations/{token}/accept", "{}", invitationToken(otherOwner, joinedStudy)))
			.hasStatus(HttpStatus.OK);

		MvcTestResult result = api.delete(owner, "/api/me");

		assertThat(result).hasStatus(HttpStatus.OK);
		assertThat(ownerLeftAt(ownedStudy, owner)).isEqualTo(NOV_20_NOON);
		assertThat(status(ownedStudy)).isEqualTo("CLOSED");
		assertThat(ownerLeftAt(joinedStudy, owner)).as("멤버로 있던 스터디에서도 탈퇴").isEqualTo(NOV_20_NOON);
		assertThat(status(joinedStudy)).as("다른 방장이 남아 있는 스터디는 닫지 않음").isEqualTo("ACTIVE");
	}

	@Test
	@DisplayName("S15 후속: 닫힌 스터디는 판정 배치·마감 전 알림이 건너뛰어, 아직 판정하지 않은 남은 날을 판정하지 않는다 (R14 예외)")
	void closedStudyIsSkippedAndRemainingDaysStayUnjudged() {
		long owner = rows.newUser("closing-owner");
		long studyId = rows.newStudy(StudyDayRows.SEOUL);
		rows.addRule(studyId, NOV_1, 1, LocalTime.MIDNIGHT, 30, "");
		rows.addSeason(studyId, 1, NOV_1, StudyDayRows.NOV_28);
		rows.joinAsOwner(studyId, owner, NOV_1);
		setOwner(studyId, owner);
		setLastJudgedDay(studyId, NOV_19);

		assertThat(api.delete(owner, "/api/me")).hasStatus(HttpStatus.OK);
		clock.setInstant(seoul(LocalDate.of(2026, 11, 21), 1, 0));
		batch.run();

		assertThat(status(studyId)).isEqualTo("CLOSED");
		assertThat(judgingDays.activeStudyIds()).as("판정 배치 대상").doesNotContain(studyId);
		assertThat(reminderDays.activeStudyIds()).as("마감 전 알림 대상").doesNotContain(studyId);
		assertThat(lastJudgedDay(studyId)).as("탈퇴한 날(11-20)을 판정하지 않음").isEqualTo(NOV_19);
		assertThat(rows.memberDay(studyId, owner, NOV_20).map(StudyDayRows.MemberDayRow::result)).as("그날 판정 결과 없음")
			.isEmpty();
	}

	@Test
	@DisplayName("S15 후속: 판정 배치·알림 생성이 스터디 목록을 읽은 뒤에 스터디가 닫혀도, 닫힌 스터디는 기수 준비·판정·알림을 하지 않는다")
	void closedStudyIsSkippedEvenIfListedBeforeClosing() {
		long owner = rows.newUser("closing-owner-listed");
		long studyId = rows.newStudy(StudyDayRows.SEOUL);
		rows.addRule(studyId, NOV_1, 1, LocalTime.MIDNIGHT, 30, "");
		rows.addSeason(studyId, 1, NOV_1, StudyDayRows.NOV_28);
		rows.joinAsOwner(studyId, owner, NOV_1);
		setOwner(studyId, owner);
		setLastJudgedDay(studyId, NOV_19);
		assertThat(api.delete(owner, "/api/me")).hasStatus(HttpStatus.OK);
		clock.setInstant(seoul(LocalDate.of(2026, 11, 21), 23, 0));

		// 목록을 읽어 둔 배치·생성기가 그 뒤에 이 스터디를 다루는 경우와 같다
		batch.judgeStudy(studyId);
		int reminders = reminderGenerator.remindStudy(studyId);

		assertThat(lastJudgedDay(studyId)).as("판정하지 않음").isEqualTo(NOV_19);
		assertThat(seasonCount(studyId)).as("다음 기수를 만들지 않음").isOne();
		assertThat(reminders).isZero();
		assertThat(lastRemindedDay(studyId)).as("알림 진행 지점도 그대로").isNull();
	}

	@Test
	@DisplayName("S15 후속: 다른 멤버가 있는 스터디 때문에 409면, 혼자 남은 방장인 스터디도 닫지 않는다 (전부 되돌림)")
	void conflictKeepsSoleOwnerStudyOpen() {
		long owner = rows.newUser("mixed-owner");
		long joiner = rows.newUser("mixed-joiner");
		long soleStudy = createStudy(owner, "SOLO");
		long sharedStudy = createStudy(owner, "GROUP");
		assertThat(api.postJson(joiner, "/api/invitations/{token}/accept", "{}", invitationToken(owner, sharedStudy)))
			.hasStatus(HttpStatus.OK);

		MvcTestResult result = api.delete(owner, "/api/me");

		assertThat(result).hasStatus(HttpStatus.CONFLICT);
		assertThat(TestApi.json(result).get("studyIds").size()).isOne();
		assertThat(TestApi.json(result).get("studyIds").get(0).asLong()).isEqualTo(sharedStudy);
		assertThat(status(soleStudy)).isEqualTo("ACTIVE");
		assertThat(ownerLeftAt(soleStudy, owner)).isNull();
	}

	@Test
	@DisplayName("S15 후속: 닫힌 스터디의 초대는 수락할 수 없고(410, 멤버십 없음), 미리보기는 막지 않는다")
	void invitationOfClosedStudyCannotBeAccepted() {
		long owner = rows.newUser("closing-inviter");
		long joiner = rows.newUser("late-joiner");
		long studyId = createStudy(owner, "GROUP");
		String token = invitationToken(owner, studyId);

		assertThat(api.delete(owner, "/api/me")).hasStatus(HttpStatus.OK);

		assertThat(api.postJson(joiner, "/api/invitations/{token}/accept", "{}", token)).hasStatus(HttpStatus.GONE);
		assertThat(activeMembers(studyId)).isZero();
		assertThat(api.getAnonymous("/api/invitations/{token}", token)).as("미리보기").hasStatus(HttpStatus.OK);
	}

	@Test
	@DisplayName("S15 후속: 계정 삭제보다 초대 수락이 먼저면 다른 활성 멤버가 생겨 방장의 계정 삭제는 409다")
	void acceptBeforeDeletionMakesOwnerDeletionConflict() {
		long owner = rows.newUser("inviter-stays");
		long joiner = rows.newUser("early-joiner");
		long studyId = createStudy(owner, "GROUP");
		String token = invitationToken(owner, studyId);
		assertThat(api.postJson(joiner, "/api/invitations/{token}/accept", "{}", token)).hasStatus(HttpStatus.OK);

		MvcTestResult result = api.delete(owner, "/api/me");

		assertThat(result).hasStatus(HttpStatus.CONFLICT);
		assertThat(TestApi.json(result).get("code").asString()).isEqualTo("OWNS_STUDY");
		assertThat(status(studyId)).isEqualTo("ACTIVE");
		assertThat(ownerLeftAt(studyId, owner)).isNull();
	}

	private long createStudy(long owner, String mode) {
		MvcTestResult created = api.postJson(owner, "/api/studies",
				"{\"name\": \"혼자 남은 방장\", \"mode\": \"" + mode + "\"}");
		assertThat(created).hasStatus(HttpStatus.CREATED);
		return TestApi.json(created).get("id").asLong();
	}

	private String invitationToken(long owner, long studyId) {
		return TestApi.json(api.postJson(owner, "/api/studies/{id}/invitations", "{}", studyId)).get("token").asString();
	}

	private @Nullable Instant ownerLeftAt(long studyId, long userId) {
		// 값이 NULL일 수 있어 single() 대신 list()로 읽는다
		Timestamp leftAt = jdbc.sql("select left_at from studybot.memberships where study_id = :studyId and user_id = :userId")
			.param("studyId", studyId)
			.param("userId", userId)
			.query(Timestamp.class)
			.list()
			.getFirst();
		return leftAt == null ? null : leftAt.toInstant();
	}

	private String status(long studyId) {
		return jdbc.sql("select status from studybot.studies where id = :id")
			.param("id", studyId)
			.query(String.class)
			.single();
	}

	private long activeMembers(long studyId) {
		return jdbc.sql("select count(*) from studybot.memberships where study_id = :id and left_at is null")
			.param("id", studyId)
			.query(Long.class)
			.single();
	}

	private @Nullable LocalDate lastJudgedDay(long studyId) {
		Date day = jdbc.sql("select last_judged_day from studybot.studies where id = :id")
			.param("id", studyId)
			.query(Date.class)
			.list()
			.getFirst();
		return day == null ? null : day.toLocalDate();
	}

	private long seasonCount(long studyId) {
		return jdbc.sql("select count(*) from studybot.seasons where study_id = :id")
			.param("id", studyId)
			.query(Long.class)
			.single();
	}

	private @Nullable LocalDate lastRemindedDay(long studyId) {
		Date day = jdbc.sql("select last_reminded_day from studybot.studies where id = :id")
			.param("id", studyId)
			.query(Date.class)
			.list()
			.getFirst();
		return day == null ? null : day.toLocalDate();
	}

	private void setOwner(long studyId, long owner) {
		jdbc.sql("update studybot.studies set owner_id = :owner where id = :id")
			.param("owner", owner)
			.param("id", studyId)
			.update();
	}

	private void setLastJudgedDay(long studyId, LocalDate day) {
		jdbc.sql("update studybot.studies set last_judged_day = :day where id = :id")
			.param("day", day)
			.param("id", studyId)
			.update();
	}

}
