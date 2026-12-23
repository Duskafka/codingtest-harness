package com.duskafka.studybot.notification.ops;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 운영 채널 빈 (S24). */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(OpsChannelProperties.class)
class OpsChannelConfiguration {

	@Bean
	OpsChannel opsChannel(OpsChannelProperties properties) {
		return OpsChannel.of(properties);
	}

}
