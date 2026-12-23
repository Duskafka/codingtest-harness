package com.duskafka.studybot.common.ops;

import com.duskafka.studybot.common.time.OpsWeek;
import java.util.List;

/**
 * 한 모듈이 자기 데이터로 계산한 주간 지표 (S24 만들 것 1, 사람이 정함 2026-12-23 "common 인터페이스", 결정 제안서 019). 모든 모듈에 닿는 모듈이 없어서
 * (architecture.md 4.2) 모듈마다 구현하고 관리자 지표 API가 모은다. 다른 모듈의 테이블은 읽지 않는다.
 */
public interface OpsMetricSource {

	List<OpsMetric> metrics(OpsWeek week);

}
