package com.duskafka.studybot.ledger;

import org.springframework.jdbc.core.simple.JdbcClient;

/** S21 경합 테스트가 다른 트랜잭션의 행 잠금을 기다리는 쿼리를 센다. */
public record LockWaiters(JdbcClient jdbc) {

	/** 이 글이 든 쿼리로 잠금을 기다리는 연결 수. 대소문자와 상관없다. */
	public long on(String queryPart) {
		return jdbc.sql("""
				select count(*) from pg_stat_activity
				where datname = current_database() and pid <> pg_backend_pid()
					and wait_event_type = 'Lock' and query ilike :pattern
				""").param("pattern", "%" + queryPart + "%").query(Long.class).single();
	}

}
