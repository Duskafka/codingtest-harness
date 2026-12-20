package com.duskafka.studybot.github.recovery;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

/**
 * 누락 복구 작업의 지표 (S19 만들 것 5, metrics.md 10.2 '웹훅 누락 복구 건수', infra.md 9.9). 사람이 정함 (2026-12-20 S19 세션 "요청 수 + 메운
 * 수"). 메운 수({@code studybot.webhook.recovery.recovered})는 다시 온 전달을 처리하는 수신함 워커가 센다 ({@code github.inbox.InboxMetrics}).
 *
 * <ul>
 * <li>{@value #RUNS}{@code {result}}: 작업 실행 수. {@code result}는 {@code ok}(전달 목록을 끝까지 읽음)·{@code list_failed}(목록을 읽지
 * 못해 확인 지점을 넘기지 않음, 6장 ⑥).</li>
 * <li>{@value #REQUESTS}{@code {result}}: 재전송 요청 수. {@code result}는 {@code accepted}(GitHub가 받아들임, 202)·{@code failed}.</li>
 * <li>{@value #GAVE_UP}: 더 요청하지 않기로 한 전달 수 (3번 요청해도 메우지 못했거나 원래 전달이 3일을 넘김). 경고 로그도 남긴다.</li>
 * </ul>
 */
@Component
class RecoveryMetrics {

	static final String RUNS = "studybot.webhook.recovery.runs";

	static final String REQUESTS = "studybot.webhook.recovery.requests";

	static final String GAVE_UP = "studybot.webhook.recovery.gave_up";

	private final MeterRegistry registry;

	RecoveryMetrics(MeterRegistry registry) {
		this.registry = registry;
	}

	void run(boolean listed) {
		Counter.builder(RUNS)
			.description("웹훅 누락 복구 작업 실행 수")
			.tag("result", listed ? "ok" : "list_failed")
			.register(this.registry)
			.increment();
	}

	void request(boolean accepted) {
		Counter.builder(REQUESTS)
			.description("웹훅 재전송 요청 수")
			.tag("result", accepted ? "accepted" : "failed")
			.register(this.registry)
			.increment();
	}

	void gaveUp() {
		Counter.builder(GAVE_UP).description("더 재전송을 요청하지 않기로 한 웹훅 전달 수").register(this.registry).increment();
	}

}
