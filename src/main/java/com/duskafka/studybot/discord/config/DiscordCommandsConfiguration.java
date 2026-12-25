package com.duskafka.studybot.discord.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** 디스코드 명령 설정 (S30). */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(DiscordCommandsProperties.class)
class DiscordCommandsConfiguration {

}
