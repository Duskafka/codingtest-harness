package com.duskafka.studybot.github;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * S06 수용 기준: DB에 저장할 수 없으면 503 (5.3 응답 코드 규칙). GitHub는 실패한 전달을 스스로 다시 보내지 않지만
 * [S34], 실패로 남아야 나중에 재전송할 수 있다 [S35]. DB 장애는 {@link WebhookTestConfiguration.DatabaseOutage}로 흉내 낸다.
 */
class GithubWebhookDatabaseFailureIntegrationTest extends WebhookTestSupport {

	private static final byte[] PUSH = payload("push.json");

	@Test
	@DisplayName("S06: DB에 저장할 수 없으면 503이고 처리기는 불리지 않는다")
	void databaseOutageWhileStoringIsAnswered503() {
		String delivery = newDeliveryId();
		databaseOutage.start();

		MvcTestResult result = sendSigned("push", delivery, PUSH);

		databaseOutage.stop();
		assertThat(result).hasStatus(503);
		assertThat(result).hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
		assertThat(inboxRows(delivery)).isEmpty();
		assertThat(pushHandler.calls()).isEmpty();
	}

	@Test
	@DisplayName("S06: 저장한 뒤 처리 실패를 기록하는 중에 DB가 끊겨도 202다 (받기는 성공, 행은 RECEIVED로 남음)")
	void databaseOutageWhileRecordingFailureStillAnswers202() {
		String delivery = newDeliveryId();
		pushHandler.willDo(event -> {
			databaseOutage.start();
			throw new IllegalStateException("처리 중 DB 장애");
		});

		MvcTestResult result = sendSigned("push", delivery, PUSH);

		databaseOutage.stop();
		assertThat(result).hasStatus(202);
		InboxRow row = onlyInboxRow(delivery);
		assertThat(row.status()).isEqualTo("RECEIVED");
		assertThat(row.attempts()).isZero();
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	@DisplayName("9.8·S06 후속: DB가 본문을 거절해도 앱 로그에 본문의 값이 남지 않는다. 어떤 오류인지는 남는다")
	void rejectedPayloadIsNotCopiedIntoTheLog(CapturedOutput output) {
		String delivery = newDeliveryId();
		// JSON으로는 맞지만 jsonb에 넣을 수 없는 글자(NUL)가 있는 본문. PostgreSQL은 이때 본문의 일부를 오류에 붙여 준다
		byte[] body = """
				{"commits": [{"author": {"email": "committer@example.com"}, "message": "nul \\u0000"}]}
				""".getBytes(StandardCharsets.UTF_8);

		MvcTestResult result = sendSignedWithoutProcessing("push", delivery, body);

		assertThat(result).hasStatus(503);
		assertThat(output).contains(delivery).contains("unsupported Unicode escape sequence");
		assertThat(output).doesNotContain("committer@example.com");
	}

}
