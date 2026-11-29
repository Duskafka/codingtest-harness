package com.duskafka.studybot.github.retention;

import org.springframework.stereotype.Component;

@Component
class WebhookPayloadRetention {

	static final int BATCH_SIZE = 500;

	int purgeExpired() {
		throw new UnsupportedOperationException("S15 구현 전");
	}

}
