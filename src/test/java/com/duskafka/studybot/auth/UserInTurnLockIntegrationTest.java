package com.duskafka.studybot.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.progress.StudyDayRows;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 개수 한도를 세는 쓰기가 잡는 사용자 행 잠금 ({@link UserDirectory#requireActiveInTurn}, S25 후속). 같은 사람의 이런 쓰기끼리는 기다리고, 풀이
 * 기록처럼 사용자가 남아 있는지만 보는 쓰기는 기다리게 하지 않는다.
 */
@IntegrationTest
class UserInTurnLockIntegrationTest {

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private UserDirectory users;

	@Autowired
	private PlatformTransactionManager transactionManager;

	private TransactionTemplate transaction;

	private long userId;

	@BeforeEach
	void setUp() {
		transaction = new TransactionTemplate(transactionManager);
		userId = new StudyDayRows(jdbc).newUser("in-turn");
	}

	@Test
	@DisplayName("S25 후속: 스터디나 기기를 세고 넣는 동안에도 같은 사람의 push 처리(사용자 행 FOR KEY SHARE)는 기다리지 않는다")
	void doesNotBlockWritesThatOnlyHoldTheUser() {
		transaction.executeWithoutResult(status -> {
			users.requireActiveInTurn(userId);

			inAnotherTransaction(other -> assertThat(users.holdActive(other)).isTrue());
		});
	}

	@Test
	@DisplayName("S25 후속: 같은 사람의 세고 넣는 쓰기끼리는 앞의 것이 끝날 때까지 기다린다")
	void waitsForTheSameKindOfWrite() {
		transaction.executeWithoutResult(status -> {
			users.requireActiveInTurn(userId);

			assertThatThrownBy(() -> inAnotherTransaction(users::requireActiveInTurn))
				.hasCauseInstanceOf(PessimisticLockingFailureException.class);
		});
	}

	/** 다른 스레드의 새 트랜잭션에서 부른다. 잠금을 300ms 넘게 기다리면 실패한다. */
	private void inAnotherTransaction(Consumer<Long> work) {
		CompletableFuture.runAsync(() -> transaction.executeWithoutResult(status -> {
			jdbc.sql("set local lock_timeout = '300ms'").update();
			work.accept(userId);
		})).orTimeout(30, TimeUnit.SECONDS).join();
	}

}
