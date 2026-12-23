package com.duskafka.studybot.common.ops;

import com.duskafka.studybot.common.time.OpsWeek;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 앱이 잰 값을 하루(서울 날짜) 합계로 남긴다 (V20 {@code ops_daily_stats}, 사람이 정함 2026-12-23 S24 세션 "하루 합계를 DB에").
 *
 * <p>재는 쪽은 메모리에만 더해서 요청·배치를 늦추지 않고 DB 오류를 만나지 않는다. {@link DailyStatsSchedule}이 1분마다 DB에 더하고, 앱이 꺼질 때도
 * 한 번 더한다. 서버가 갑자기 죽으면 마지막 1분쯤은 빠진다. 서버가 여러 대여도 같은 행에 더하니 합계가 맞는다.
 */
@Slf4j
@Component
public class DailyStats {

	/** 여러 서버가 같은 행들을 같은 순서로 잠그게 한다. */
	private static final Comparator<Key> LOCK_ORDER = Comparator.comparing((Key key) -> key.stat().name())
		.thenComparing(Key::day)
		.thenComparingLong(Key::bucket);

	private final JdbcClient jdbc;

	private final TransactionTemplate newTransaction;

	private final Clock clock;

	private Map<Key, Sum> pending = new HashMap<>();

	DailyStats(JdbcClient jdbc, PlatformTransactionManager transactionManager, Clock clock) {
		this.jdbc = jdbc;
		this.newTransaction = new TransactionTemplate(transactionManager);
		this.newTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		this.clock = clock;
	}

	/** 일이 {@code times}번 일어났다. 0이면 아무것도 하지 않는다. */
	public void count(DailyStat stat, long times) {
		if (times > 0) {
			add(stat, new Sum(times, 0, 0));
		}
	}

	/** {@link #count}와 같지만, 트랜잭션 안이면 커밋된 뒤에 센다. 되돌아간 일은 세지 않는다. */
	public void countAfterCommit(DailyStat stat, long times) {
		if (!TransactionSynchronizationManager.isSynchronizationActive()) {
			count(stat, times);
			return;
		}
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
			@Override
			public void afterCommit() {
				count(stat, times);
			}
		});
	}

	/** 걸린 시간 하나를 잰다. 음수(시계가 어긋남)는 0으로 본다. */
	public void time(DailyStat stat, Duration elapsed) {
		value(stat, Math.max(0, elapsed.toMillis()));
	}

	/** 값 하나를 잰다. */
	public void value(DailyStat stat, long value) {
		add(stat, new Sum(1, value, value));
	}

	private void add(DailyStat stat, Sum sum) {
		Key key = new Key(stat, OpsWeek.dayOf(this.clock.instant()), stat.bucketOf(sum.max()));
		synchronized (this) {
			this.pending.merge(key, sum, Sum::plus);
		}
	}

	/** 메모리에 모은 값을 DB에 더한다. 실패하면 다음에 다시 더하도록 메모리에 돌려놓고 예외를 던진다. */
	public void flush() {
		Map<Key, Sum> taken;
		synchronized (this) {
			taken = this.pending;
			this.pending = new HashMap<>();
		}
		if (taken.isEmpty()) {
			return;
		}
		try {
			this.newTransaction.executeWithoutResult(status -> taken.entrySet()
				.stream()
				.sorted(Map.Entry.comparingByKey(LOCK_ORDER))
				.forEach(entry -> save(entry.getKey(), entry.getValue())));
		}
		catch (RuntimeException ex) {
			synchronized (this) {
				taken.forEach((key, sum) -> this.pending.merge(key, sum, Sum::plus));
			}
			throw ex;
		}
	}

	private void save(Key key, Sum sum) {
		this.jdbc.sql("""
				insert into studybot.ops_daily_stats as s (day, metric, bucket, count, total, max_value)
				values (:day, :metric, :bucket, :count, :total, :max)
				on conflict (metric, day, bucket) do update set count = s.count + excluded.count,
					total = s.total + excluded.total, max_value = greatest(s.max_value, excluded.max_value)
				""")
			.param("day", key.day())
			.param("metric", key.stat().name())
			.param("bucket", key.bucket())
			.param("count", sum.count())
			.param("total", sum.total())
			.param("max", sum.max())
			.update();
	}

	@PreDestroy
	void flushOnShutdown() {
		try {
			flush();
		}
		catch (RuntimeException ex) {
			log.warn("꺼지기 전에 운영 지표의 하루 합계를 남기지 못했어요. 마지막 1분쯤이 빠져요", ex);
		}
	}

	/** 그 기간(양 끝 날 포함)의 합계. 아직 메모리에만 있는 값은 들어가지 않는다. */
	public Totals totals(DailyStat stat, LocalDate from, LocalDate to) {
		List<Bucket> buckets = this.jdbc.sql("""
				select bucket, sum(count) as count, sum(total) as total, max(max_value) as max_value
				from studybot.ops_daily_stats
				where metric = :metric and day between :from and :to
				group by bucket order by bucket
				""")
			.param("metric", stat.name())
			.param("from", from)
			.param("to", to)
			.query((rs, rowNum) -> new Bucket(rs.getLong("bucket"),
					new Sum(rs.getLong("count"), rs.getLong("total"), rs.getLong("max_value"))))
			.list();
		Sum all = buckets.stream().map(Bucket::sum).reduce(Sum.ZERO, Sum::plus);
		return new Totals(all.count(), all.total(), all.max(), p95(buckets, all));
	}

	/** {@link #totals}를 한 주로 부른다. */
	public Totals totals(DailyStat stat, OpsWeek week) {
		return totals(stat, week.startDay(), week.endDay());
	}

	/** 그날까지 앱이 재기 시작했는지. S24를 배포하기 전의 주를 0으로 보여 주지 않으려고 쓴다. 오늘 현황 API처럼 매일 재는 값이 있어 첫날을 안다. */
	public boolean startedBy(LocalDate day) {
		return this.jdbc.sql("select exists (select 1 from studybot.ops_daily_stats where day <= :day)")
			.param("day", day)
			.query(Boolean.class)
			.single();
	}

	private static long p95(List<Bucket> buckets, Sum all) {
		long rank = (all.count() * 95 + 99) / 100;
		long seen = 0;
		for (Bucket bucket : buckets) {
			seen += bucket.sum().count();
			if (seen >= rank) {
				return Math.min(bucket.upperBound(), all.max());
			}
		}
		return 0;
	}

	/**
	 * 한 기간의 합계.
	 *
	 * @param count 일어난 수나 잰 수
	 * @param total 잰 값의 합. 시간이면 ms
	 * @param max 잰 값 중 가장 큰 값
	 * @param p95 잰 값의 95%가 이 값 이하다. 구간으로 어림해서 실제보다 클 수 있다. 시간을 잰 지표에서만 쓴다
	 */
	public record Totals(long count, long total, long max, long p95) {

		static final Totals NONE = new Totals(0, 0, 0, 0);

	}

	private record Key(DailyStat stat, LocalDate day, long bucket) {
	}

	private record Bucket(long upperBound, Sum sum) {
	}

	private record Sum(long count, long total, long max) {

		static final Sum ZERO = new Sum(0, 0, 0);

		Sum plus(Sum other) {
			return new Sum(this.count + other.count, this.total + other.total, Math.max(this.max, other.max));
		}

	}

}
