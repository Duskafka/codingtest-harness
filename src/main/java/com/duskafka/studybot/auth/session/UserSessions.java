package com.duskafka.studybot.auth.session;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 한 사용자의 로그인 세션 전부 (Spring Session JDBC, D22). 세션 행의 주체 이름은 우리 사용자 ID다 ({@code LoginUser#getName}).
 *
 * <p>Spring Session의 저장소 API({@code FindByIndexNameSessionRepository})는 자기 트랜잭션(새 트랜잭션)으로 지워서 계정 삭제와 함께
 * 커밋되지 않는다. 그래서 세션 테이블(V2, auth의 마이그레이션)을 부르는 쪽 트랜잭션에서 바로 지운다. 속성 테이블은 FK의
 * {@code ON DELETE CASCADE}로 함께 지워진다.
 */
@Component
@RequiredArgsConstructor
public class UserSessions {

	private final JdbcClient jdbc;

	/** @return 지운 세션 수 */
	@Transactional(propagation = Propagation.MANDATORY)
	public int deleteAll(long userId) {
		return this.jdbc.sql("delete from studybot.spring_session where principal_name = :principalName")
			.param("principalName", Long.toString(userId))
			.update();
	}

}
