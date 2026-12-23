package com.duskafka.studybot.common.ops;

import org.hibernate.cfg.JdbcSettings;
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** {@link QueryCounter}를 Hibernate에 건다 (S24). */
@Configuration(proxyBeanMethods = false)
class QueryCounterConfiguration {

	@Bean
	HibernatePropertiesCustomizer queryCounterCustomizer(QueryCounter queryCounter) {
		return properties -> properties.put(JdbcSettings.STATEMENT_INSPECTOR, queryCounter);
	}

}
