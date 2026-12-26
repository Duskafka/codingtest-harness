package com.duskafka.studybot.auth.session;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.session.jdbc.PostgreSqlJdbcIndexedSessionRepositoryCustomizer;

/** 세션을 DB에 저장하는 방법 (Spring Session JDBC, D22). */
@Configuration(proxyBeanMethods = false)
class SessionStorageConfiguration {

	/**
	 * 같은 세션의 요청이 겹쳐 같은 속성을 함께 처음 넣으면(예: 로그인을 취소하고 돌아온 뒤 로그인 버튼을 두 번 누름) 기본 INSERT는 기본키가 부딪혀
	 * 한쪽이 500이 된다. Spring Session이 주는 PostgreSQL용 문장({@code INSERT … ON CONFLICT DO UPDATE})으로 바꿔 나중에 온 값을 남긴다
	 * (https://docs.spring.io/spring-session/reference/4.1/configuration/jdbc.html#customize-sql-queries).
	 */
	@Bean
	PostgreSqlJdbcIndexedSessionRepositoryCustomizer postgreSqlSessionQueries() {
		return new PostgreSqlJdbcIndexedSessionRepositoryCustomizer();
	}

}
