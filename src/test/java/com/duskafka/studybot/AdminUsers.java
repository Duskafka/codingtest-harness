package com.duskafka.studybot;

import java.sql.Timestamp;
import java.time.Instant;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 관리자 사용자 (S15, 결정 제안서 012). 테스트 설정({@code config/application.yaml})의 {@code studybot.admin.github-ids}에 넣은 가짜
 * GitHub ID로 가입한 사용자다. 테스트끼리 DB를 공유하고 {@code github_id}가 UNIQUE라 행 하나를 같이 쓴다. 다른 테스트 도우미의 GitHub ID
 * 범위(5,000,000 이상 등)와 겹치지 않는다.
 */
public final class AdminUsers {

	/** 테스트 설정의 관리자 GitHub ID. 실제 계정과 관계없는 값이다. */
	public static final long ADMIN_GITHUB_ID = 4_900_001L;

	private AdminUsers() {
	}

	/** 관리자 사용자를 (없으면 만들어) ID를 돌려준다. */
	public static long adminUserId(JdbcClient jdbc) {
		return jdbc.sql("""
				insert into studybot.users (github_id, github_login, created_at)
				values (:githubId, 's15-admin', :createdAt)
				on conflict (github_id) do update set github_login = excluded.github_login
				returning id
				""")
			.param("githubId", ADMIN_GITHUB_ID)
			.param("createdAt", Timestamp.from(Instant.parse("2026-01-01T00:00:00Z")))
			.query(Long.class)
			.single();
	}

}
