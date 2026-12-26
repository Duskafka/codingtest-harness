package com.duskafka.studybot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.duskafka.studybot.progress.StudyDayRows;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceException;
import org.assertj.core.util.Throwables;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * DB가 저장을 거절해도 저장하려던 값이 로그와 예외 메시지에 들어가지 않는다 (security.md 9.8, S17 후속). PostgreSQL은 제약을 어긴 행을 통째로 오류에 붙여
 * 주고, JDBC 드라이버의 기본값은 그것을 예외 메시지에 그대로 넣는다. {@code application.yaml}의 {@code logServerErrorDetail}이 끈다.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class DatabaseErrorLogIntegrationTest {

	private static final String ENDPOINT = "https://push.example.com/send/db-error-log-endpoint";

	private static final String AUTH = "db-error-log-auth";

	@Autowired
	private EntityManager entityManager;

	@Autowired
	private TransactionTemplate transaction;

	@Autowired
	private JdbcClient jdbc;

	@Test
	@DisplayName("9.8·S17 후속: 제약을 어긴 저장이 실패하면 로그와 예외에 제약 이름은 남고 저장하려던 값은 남지 않는다")
	void valuesOfARejectedRowAreNotLogged(CapturedOutput output) {
		long userId = new StudyDayRows(jdbc).newUser("db-error-log");

		PersistenceException failure = catchThrowableOfType(PersistenceException.class,
				() -> transaction.executeWithoutResult(status -> entityManager.createNativeQuery("""
						insert into studybot.push_subscriptions
							(user_id, endpoint, p256dh, auth, created_at, failure_count)
						values (:userId, :endpoint, 'db-error-log-key', :auth, now(), -1)
						""")
					.setParameter("userId", userId)
					.setParameter("endpoint", ENDPOINT)
					.setParameter("auth", AUTH)
					.executeUpdate()));

		assertThat(failure).as("실패한 저장").isNotNull();
		assertThat(output).as("Hibernate가 남긴 로그").contains("push_subscriptions_failure_count_ck");
		assertThat(output).doesNotContain(ENDPOINT).doesNotContain(AUTH);
		assertThat(Throwables.getStackTrace(failure)).as("앱이 예외를 로그에 남길 때 나가는 글")
			.contains("push_subscriptions_failure_count_ck")
			.doesNotContain(ENDPOINT)
			.doesNotContain(AUTH);
	}

}
