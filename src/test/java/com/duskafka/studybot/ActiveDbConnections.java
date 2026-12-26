package com.duskafka.studybot;

import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;

/**
 * 밖(GitHub, 디스코드)의 응답을 기다리는 동안 앱이 DB 연결을 잡고 있는지 보는 테스트 도우미. {@link #record()}를 흉내 서버가 응답하기 직전에
 * 부르게 맡기고, 요청이 끝난 뒤 {@link #fewest()}가 0인지 본다.
 *
 * <p>풀 전체의 수라 다른 스레드(Spring Session의 만료 세션 정리, 매분 0초)가 잠깐 빌려 가면 1이 될 수 있다. 그래서 10ms 간격으로 10번 읽어 가장
 * 작은 값을 본다. 요청이 연결을 쥐고 있으면 가장 작은 값도 1 이상이다.
 */
public final class ActiveDbConnections {

	private static final int NOT_RECORDED = -1;

	private final HikariPoolMXBean pool;

	private final AtomicInteger fewest = new AtomicInteger(NOT_RECORDED);

	public ActiveDbConnections(DataSource dataSource) {
		try {
			this.pool = dataSource.unwrap(HikariDataSource.class).getHikariPoolMXBean();
		}
		catch (SQLException ex) {
			throw new IllegalStateException(ex);
		}
	}

	/** 지금 풀에서 빌려 간 연결 수를 여러 번 읽어 가장 작은 값을 남긴다. */
	public void record() {
		int smallest = Integer.MAX_VALUE;
		for (int i = 0; i < 10; i++) {
			smallest = Math.min(smallest, this.pool.getActiveConnections());
			try {
				Thread.sleep(10);
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				break;
			}
		}
		this.fewest.set(smallest);
	}

	/** 남긴 값. {@link #record()}가 불리지 않았으면 -1이다. */
	public int fewest() {
		return this.fewest.get();
	}

}
