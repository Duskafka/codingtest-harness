package com.duskafka.studybot.common.ops;

import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * 한 요청이 Hibernate로 부른 SQL 문장 수를 센다 (metrics.md 10.2 '오늘 현황 API p95, 쿼리 수'). Hibernate는 문장을 준비하기 전에 세션 팩토리의
 * {@link StatementInspector}를 부른다. Hibernate 통계는 앱 전체의 합이라 동시에 온 요청이 섞이고, 켜면 모든 요청에 비용이 든다.
 *
 * <p>인스턴스 하나를 모든 세션이 함께 쓰니 세는 값은 스레드마다 둔다. {@link #start}를 부르지 않은 스레드에서는 아무것도 하지 않는다. JdbcClient와
 * Spring Session의 SQL은 세지 않는다.
 */
@Component
public class QueryCounter implements StatementInspector {

	private static final ThreadLocal<int @Nullable []> COUNT = new ThreadLocal<>();

	/** 이 스레드에서 세기 시작한다. 반드시 {@link #stop}으로 끝낸다. */
	public void start() {
		COUNT.set(new int[1]);
	}

	/** 세기를 끝내고 그동안의 문장 수를 준다. */
	public int stop() {
		int[] count = COUNT.get();
		COUNT.remove();
		return count == null ? 0 : count[0];
	}

	@Override
	public String inspect(String sql) {
		int[] count = COUNT.get();
		if (count != null) {
			count[0]++;
		}
		return sql;
	}

}
