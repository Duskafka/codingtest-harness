package com.duskafka.studybot.notification.kakao;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** 카카오톡 공유 결과 설정 (S29). */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(KakaoShareProperties.class)
class KakaoShareConfiguration {

}
