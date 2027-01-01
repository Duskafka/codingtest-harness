package com.duskafka.studybot.github.push;

import com.duskafka.studybot.github.persistence.WebhookInboxRepository;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.unit.DataSize;

/**
 * push의 원본을 처리한 뒤에도 남길지 정한다 (S18 후속). 원본은 14일까지 남고(R16) DB의 저장 용량을 쓴다.
 *
 * <ul>
 * <li><b>무시한 push:</b> 바로 비운다 ({@link #discard}). 다시 처리하지 않고(관리자 재처리는 FAILED·DEAD만 받음) 풀이도 만들지 않는다. 행은 남아서 이미
 * 받은 전달을 계속 알아본다.</li>
 * <li><b>처리한 push:</b> 사람마다 하루에 {@link #DAILY_LIMIT}까지만 남긴다 ({@link #keepWithinDailyLimit}). 넘으면 원본만 비우고, 이미 기록한 풀이와
 * 배정은 그대로다. 처리한 push의 원본을 다시 읽는 곳은 확인 대기 다시 분석뿐이다 ({@link InboxCommitContents}). 원본이 없으면 14일이 지난 push처럼 풀이에
 * 남은 경로 하나로 분석한다 (5.4).</li>
 * <li><b>실패한 push:</b> 다시 처리하려면 원본이 있어야 해서 세지도 비우지도 않는다.</li>
 * </ul>
 *
 * <p>크기는 DB에 저장된 크기(압축한 뒤)이고, 하루는 UTC 날짜다. 센 값은 이 서버의 메모리에 둔다
 * ({@link com.duskafka.studybot.common.ratelimit.RequestRateLimiter}와 같은 까닭). 재시작하면 그날 것은 처음부터 다시 센다. 처리 트랜잭션이 이 뒤에
 * 롤백되면 비운 것은 되돌아오지만 센 것은 남아서, 그날 남기는 원본이 그만큼 준다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class StoredPushPayloads {

	/**
	 * 한 사람이 하루에 남길 수 있는 원본의 크기. 샘플 push를 늘려 재면 커밋 하나는 3KB쯤, 100개는 22KB쯤, GitHub가 한 push에 담는 끝인 2,048개 [S39]는
	 * 390KB쯤으로 저장된다 (PR 판단 기록).
	 */
	static final DataSize DAILY_LIMIT = DataSize.ofMegabytes(1);

	private final Map<Long, Usage> usages = new ConcurrentHashMap<>();

	private final WebhookInboxRepository inboxRepository;

	private final Clock clock;

	/** 무시한 push의 원본을 비운다. 처리 트랜잭션 안에서 부른다. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void discard(long inboxId) {
		this.inboxRepository.clearPayload(inboxId);
	}

	/** 처리를 마친 push의 원본을 세고, 이 사람의 오늘 한도를 넘으면 비운다. 처리 트랜잭션 안에서 마지막에 부른다. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void keepWithinDailyLimit(long userId, long inboxId) {
		long bytes = this.inboxRepository.findStoredPayloadBytes(inboxId).orElse(0);
		if (!tryCount(userId, bytes)) {
			this.inboxRepository.clearPayload(inboxId);
			log.info("하루에 남기는 push 원본의 한도를 넘어 원본을 비웠어요 (풀이는 기록함): inbox={}, bytes={}", inboxId, bytes);
		}
	}

	/** 오늘 남긴 크기에 더한다. 더하면 한도를 넘을 때는 더하지 않고 거짓이다. */
	private boolean tryCount(long userId, long bytes) {
		boolean[] kept = new boolean[1];
		this.usages.compute(userId, (id, usage) -> {
			// 날짜도 여기서 읽는다. 밖에서 읽으면 자정 앞뒤로 겹친 처리가 다음 날 센 것을 전날 것으로 덮을 수 있다
			LocalDate today = LocalDate.ofInstant(this.clock.instant(), ZoneOffset.UTC);
			long used = usage != null && usage.day().equals(today) ? usage.bytes() : 0;
			kept[0] = used + bytes <= DAILY_LIMIT.toBytes();
			return new Usage(today, kept[0] ? used + bytes : used);
		});
		return kept[0];
	}

	private record Usage(LocalDate day, long bytes) {
	}

}
