package com.duskafka.studybot.common.ops;

import java.time.Instant;
import java.util.Map;

/**
 * 한 모듈이 아는 깔때기 시각 (S24, 결정 제안서 019). 단계마다 앞 단계에 든 사람 안에서만 세려고 수가 아니라 사용자 ID로 넘긴다. 사용자 ID는 서버
 * 안에서만 쓰고 응답에 넣지 않는다.
 */
public interface FunnelSource {

	/** 사용자 ID → 시각. {@code before}보다 앞선 일만 본다. */
	Map<FunnelFact, Map<Long, Instant>> facts(Instant before);

}
