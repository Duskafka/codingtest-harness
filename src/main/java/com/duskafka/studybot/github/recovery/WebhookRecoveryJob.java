package com.duskafka.studybot.github.recovery;

import com.duskafka.studybot.github.api.GithubApiClient;
import com.duskafka.studybot.github.api.GithubApiRejectedException;
import com.duskafka.studybot.github.api.GithubApiUnavailableException;
import com.duskafka.studybot.github.api.WebhookDelivery;
import com.duskafka.studybot.github.api.WebhookDeliveryPage;
import com.duskafka.studybot.github.ops.WebhookAlerts;
import com.duskafka.studybot.github.persistence.WebhookInboxRepository;
import com.duskafka.studybot.github.persistence.WebhookRedeliveries;
import com.duskafka.studybot.github.persistence.WebhookRedeliveries.Redelivery;
import com.duskafka.studybot.github.persistence.WebhookRedeliveries.RedeliveryStatus;
import com.duskafka.studybot.github.persistence.WebhookSource;
import com.duskafka.studybot.github.webhook.GithubEvent;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.IntSupplier;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 웹훅 누락 복구 작업 (S19 만들 것 1, 5.14 처리 순서 1). 앱 웹훅의 전달 목록을 App JWT로 읽어, 우리 서버가 받지 못한 전달을 GitHub에 재전송
 * 요청한다. 다시 온 전달은 수신함 워커가 처리하고 원래 전달 시각으로 인정한다 ({@code github.inbox.InboxProcessor}). 이 작업은 직접 처리하지
 * 않는다. 스케줄은 {@link WebhookRecoverySchedule}.
 *
 * <p>사람이 정함 (2026-12-20 S19 세션): 재전송 기록·확인 지점은 새 테이블 둘, GUID당 {@value #MAX_REQUESTS}번까지, 처음은 3일 앞부터·이후는
 * 지난 확인 지점 5분 앞부터, 수신함에 이미 그 GUID가 있으면 요청하지 않음.
 *
 * <ol>
 * <li><b>볼 범위:</b> 지난 확인 지점 − 5분부터 지금까지. 확인 지점이 없거나 그보다 오래되면 지금 − 3일부터다 (그보다 오래된 전달은 재전송할 수
 * 없다 [S35]). 최신 전달부터 쪽을 넘기다 범위보다 오래된 전달이 나오면 멈춘다.</li>
 * <li><b>고르기:</b> GUID로 묶는다. 받는 이벤트({@link GithubEvent})가 아니면, 성공(OK)한 전달이 하나라도 있으면, 수신함에 이미 그 GUID가
 * 있으면(우리 쪽 응답만 늦었음) 건너뛴다. 원래 전달은 재전송이 아닌 항목이다. 범위 안에 원래 전달이 보이지 않고 기록도 없으면 원래 전달 시각을
 * 알 수 없어 건너뛴다. 원래 전달이 3일을 넘겼으면 건너뛴다. 나머지는 요청할 차례({@code PENDING})로 남긴다 (GUID UNIQUE).</li>
 * <li><b>다시 온 전달도 실패:</b> 요청한({@code REQUESTED}) GUID에 마지막 요청 뒤의 실패한 재전송이 보이면 다시 요청할 차례로 돌린다. 요청
 * 수가 다 찼으면 그만둔다.</li>
 * <li><b>이미 받은 전달:</b> 기다리는 기록의 GUID가 수신함에서 처리를 마쳤으면(처리함·무시함) RECEIVED로 바꾼다. 작업이 기록을 남기기
 * 전에 워커가 먼저 처리를 마친 경우다. DEAD는 관리자가 다시 처리할 수 있어 바꾸지 않는다 (재처리가 메운 수에 세게). 수신함에 있는 GUID는
 * 요청 한도에 세지 않고 3일이 지나도 그만두지 않는다 (S19 리뷰 반영).</li>
 * <li><b>확인 지점:</b> 목록을 끝까지 읽었을 때만 이번 실행의 시작 시각으로 남긴다. 목록을 읽지 못하면 확인 지점도 재전송 요청도 건너뛰고
 * 로그·지표만 남긴다 (6장 ⑥).</li>
 * <li><b>요청:</b> 요청할 차례인 행마다 요청 수를 올려 {@code REQUESTED}로 먼저 커밋한 뒤 GitHub에 요청한다. 겹친 실행은 이 조건부 쓰기에서
 * 갈려 같은 전달을 두 번 요청하지 않는다. 요청이 실패하면 다시 요청할 차례로 돌리고, {@value #MAX_REQUESTS}번째 실패면 그만둔다. 그만두면 경고
 * 로그와 지표를 남긴다.</li>
 * </ol>
 *
 * <p>요청 수를 올린 쓰기를 커밋한 뒤 GitHub에 요청하기 전에 서버가 죽거나, 실패를 남기는 쓰기가 실패하거나, GitHub가 받아들이고도 보내지
 * 않으면 그 행은 {@code REQUESTED}로 남는다. 목록에 실패한 재전송도 없어 다시 요청하지 않고, 원래 전달이 3일을 넘기면 그만둔다(경고 로그와
 * 지표). 같은 전달을 두 번 요청하는 것보다 낫다고 봤다 (알려진 한계, PR 판단 기록).
 *
 * <p>GitHub 응답을 기다리는 동안 DB 트랜잭션을 잡지 않는다. 쓰기는 문장마다 따로 커밋된다 ({@link WebhookRedeliveries}).
 */
@Slf4j
@Component
public class WebhookRecoveryJob {

	/** 재전송할 수 있는 전달의 나이 [S35]. */
	public static final Duration REDELIVERY_WINDOW = Duration.ofDays(3);

	/** 다음 실행은 지난 확인 지점보다 이만큼 앞부터 본다. 목록에 늦게 오른 전달을 놓치지 않게 한다. */
	static final Duration CHECKPOINT_OVERLAP = Duration.ofMinutes(5);

	/** GUID당 재전송 요청 수 상한 (사람이 정함 2026-12-20 S19 세션 "GUID당 3번까지"). */
	static final int MAX_REQUESTS = 3;

	/**
	 * 실패한 재전송이 마지막 요청 뒤의 것인지 볼 때 둔 여유. GitHub의 전달 시각과 우리 서버 시계가 조금 달라도 놓치지 않게 한다. 요청은 15분마다라 이
	 * 여유로 앞 요청의 결과를 잘못 세지 않는다.
	 */
	static final Duration CLOCK_TOLERANCE = Duration.ofMinutes(1);

	/**
	 * 요청한 전달이 원래 전달 3일을 넘기고도 다시 오지 않았을 때, 마지막 요청에서 이만큼은 더 기다린다 (방금 요청한 재전송이 오는 중일 수 있어서).
	 */
	static final Duration REDELIVERY_GRACE = Duration.ofHours(1);

	/** 한 실행에서 읽는 전달 목록 쪽 수 상한 (한 쪽 {@value GithubApiClient#MAX_PER_PAGE}개). 넘으면 목록을 읽지 못한 것으로 본다. */
	static final int MAX_PAGES = 100;

	/** 한 실행에서 요청하는 전달 수 상한. 남은 것은 다음 실행이 요청한다. */
	static final int MAX_REQUESTS_PER_RUN = 100;

	private final GithubApiClient github;

	private final WebhookRedeliveries redeliveries;

	private final WebhookInboxRepository inboxRepository;

	private final RecoveryMetrics metrics;

	private final WebhookAlerts opsAlerts;

	private final TransactionTemplate transaction;

	private final Clock clock;

	WebhookRecoveryJob(GithubApiClient github, WebhookRedeliveries redeliveries, WebhookInboxRepository inboxRepository,
			RecoveryMetrics metrics, WebhookAlerts opsAlerts, PlatformTransactionManager transactionManager, Clock clock) {
		this.github = github;
		this.redeliveries = redeliveries;
		this.inboxRepository = inboxRepository;
		this.metrics = metrics;
		this.opsAlerts = opsAlerts;
		this.transaction = new TransactionTemplate(transactionManager);
		this.clock = clock;
	}

	/** 한 번 돈다. GitHub API 실패는 던지지 않고 결과에 남긴다. */
	public RecoveryRun run() {
		Instant startedAt = this.clock.instant();
		Instant expiredBefore = startedAt.minus(REDELIVERY_WINDOW);
		Instant from = this.redeliveries.checkpoint()
			.map(checkpoint -> checkpoint.minus(CHECKPOINT_OVERLAP))
			.filter(start -> start.isAfter(expiredBefore))
			.orElse(expiredBefore);
		List<WebhookDelivery> seen = list(from);
		if (seen == null) {
			this.metrics.run(false);
			return RecoveryRun.listFailed();
		}
		Tally tally = new Tally();
		for (List<WebhookDelivery> group : byGuid(seen).values()) {
			review(group, expiredBefore, tally);
		}
		int alreadyReceived = this.redeliveries.markReceivedFromFinishedInbox(this.clock.instant());
		if (alreadyReceived > 0) {
			log.info("수신함에서 처리를 마친 전달의 재전송 기록을 RECEIVED로 바꿨어요. 요청하지 않아요: count={}", alreadyReceived);
		}
		Instant now = this.clock.instant();
		List<Redelivery> givenUp = Objects.requireNonNull(this.transaction.execute(status -> {
			List<Redelivery> rows = this.redeliveries.giveUpExpired(expiredBefore, now.minus(REDELIVERY_GRACE), now);
			rows.forEach(this::raiseGaveUp);
			return rows;
		}));
		for (Redelivery expired : givenUp) {
			gaveUp(expired, expired.status() == RedeliveryStatus.REQUESTED ? "재전송을 요청했지만 3일 안에 다시 오지 않았어요"
					: "원래 전달이 3일을 넘겨 재전송할 수 없어요");
			tally.gaveUp++;
		}
		this.redeliveries.saveCheckpoint(startedAt, this.clock.instant());
		this.metrics.run(true);
		request(tally);
		RecoveryRun run = new RecoveryRun(true, seen.size(), tally.queued, tally.accepted, tally.failed, tally.gaveUp);
		log.info("웹훅 누락 복구 작업을 마쳤어요: from={}, seen={}, queued={}, accepted={}, failed={}, gaveUp={}", from,
				run.seen(), run.queued(), run.accepted(), run.failed(), run.gaveUp());
		return run;
	}

	/** 볼 범위 안의 전달. 목록을 끝까지 읽지 못하면 {@code null}. */
	private @Nullable List<WebhookDelivery> list(Instant from) {
		List<WebhookDelivery> seen = new ArrayList<>();
		String cursor = null;
		try {
			for (int page = 1; page <= MAX_PAGES; page++) {
				WebhookDeliveryPage deliveries = this.github.listAppHookDeliveries(cursor);
				boolean reachedOlder = false;
				for (WebhookDelivery delivery : deliveries.deliveries()) {
					if (delivery.deliveredAt().isBefore(from)) {
						reachedOlder = true;
					}
					else {
						seen.add(delivery);
					}
				}
				if (reachedOlder || deliveries.nextCursor() == null || deliveries.deliveries().isEmpty()) {
					return seen;
				}
				cursor = deliveries.nextCursor();
			}
			log.error("웹훅 전달 목록이 {}쪽을 넘어 끝까지 읽지 못했어요. 확인 지점을 넘기지 않아요: from={}", MAX_PAGES, from);
			return null;
		}
		catch (GithubApiUnavailableException ex) {
			// 6장 ⑥: 이 작업만 실패로 남긴다. 다음 실행이 같은 범위부터 다시 본다.
			log.error("웹훅 전달 목록을 읽지 못해 이번 누락 복구를 건너뛰어요. 확인 지점을 넘기지 않아요: from={}", from);
			return null;
		}
	}

	private static Map<String, List<WebhookDelivery>> byGuid(List<WebhookDelivery> deliveries) {
		Map<String, List<WebhookDelivery>> groups = new LinkedHashMap<>();
		for (WebhookDelivery delivery : deliveries) {
			groups.computeIfAbsent(delivery.guid(), guid -> new ArrayList<>()).add(delivery);
		}
		return groups;
	}

	/** GUID 하나의 전달들을 보고 요청할 차례로 남기거나 다시 요청할 차례로 돌린다. */
	private void review(List<WebhookDelivery> group, Instant expiredBefore, Tally tally) {
		String guid = group.getFirst().guid();
		String event = group.getFirst().event();
		if (GithubEvent.fromHeader(event).isEmpty() || group.stream().anyMatch(WebhookDelivery::succeeded)
				|| this.inboxRepository.existsBySourceAndDeliveryId(WebhookSource.GITHUB, guid)) {
			return;
		}
		Optional<Redelivery> existing = this.redeliveries.findByGuid(guid);
		if (existing.isPresent()) {
			reviewRequested(existing.get(), group, expiredBefore, tally);
			return;
		}
		Optional<WebhookDelivery> original = group.stream()
			.filter(delivery -> !delivery.redelivery())
			.min(Comparator.comparing(WebhookDelivery::deliveredAt));
		if (original.isEmpty()) {
			log.info("원래 전달이 볼 범위 밖이라 원래 전달 시각을 알 수 없어 재전송을 요청하지 않아요: guid={}, event={}", guid, event);
			return;
		}
		if (original.get().deliveredAt().isBefore(expiredBefore)) {
			// 볼 범위가 3일 안이라 보통은 앞에서 걸러진다. 범위 규칙이 바뀌어도 3일 규칙을 지키게 둔다.
			return;
		}
		if (this.redeliveries.insertPendingIfAbsent(guid, event, original.get().id(), original.get().deliveredAt(),
				this.clock.instant())) {
			log.info("받지 못한 웹훅 전달을 찾았어요. 재전송을 요청해요: guid={}, event={}, delivery={}, deliveredAt={}, status={}",
					guid, event, original.get().id(), original.get().deliveredAt(), original.get().statusCode());
			tally.queued++;
		}
	}

	/** 요청한 GUID에 마지막 요청 뒤의 실패한 재전송이 보이면 다시 요청할 차례로 돌린다. */
	private void reviewRequested(Redelivery redelivery, List<WebhookDelivery> group, Instant expiredBefore,
			Tally tally) {
		if (redelivery.status() != RedeliveryStatus.REQUESTED || redelivery.lastRequestedAt() == null) {
			return;
		}
		Instant requestedAfter = redelivery.lastRequestedAt().minus(CLOCK_TOLERANCE);
		boolean redeliveryFailed = group.stream()
			.anyMatch(delivery -> delivery.redelivery() && !delivery.deliveredAt().isBefore(requestedAfter));
		if (!redeliveryFailed) {
			return;
		}
		boolean giveUp = redelivery.requestCount() >= MAX_REQUESTS
				|| redelivery.originalDeliveredAt().isBefore(expiredBefore);
		if (!recordFailure(redelivery, giveUp, () -> this.redeliveries.markRedeliveryFailed(redelivery.id(),
				redelivery.requestCount(), giveUp, this.clock.instant()))) {
			return;
		}
		if (giveUp) {
			gaveUp(redelivery, "다시 온 전달도 실패했어요");
			tally.gaveUp++;
		}
		else {
			log.info("재전송한 전달도 실패해 다시 요청해요: guid={}, requests={}", redelivery.deliveryGuid(),
					redelivery.requestCount());
			tally.queued++;
		}
	}

	private void request(Tally tally) {
		for (Redelivery pending : this.redeliveries.findPending(MAX_REQUESTS_PER_RUN)) {
			if (this.inboxRepository.existsBySourceAndDeliveryId(WebhookSource.GITHUB, pending.deliveryGuid())) {
				// 조회한 뒤에 받았다. 워커가(DEAD면 관리자 재처리가) 처리하면서 RECEIVED로 바꾼다. 워커보다 먼저 처리를 마쳤으면 다음 실행이 바꾼다.
				continue;
			}
			Optional<Redelivery> claimed = this.redeliveries.claimForRequest(pending.id(), MAX_REQUESTS,
					this.clock.instant());
			if (claimed.isEmpty()) {
				continue;
			}
			Redelivery redelivery = claimed.get();
			try {
				this.github.redeliver(redelivery.githubDeliveryId());
				this.metrics.request(true);
				tally.accepted++;
			}
			catch (RuntimeException ex) {
				// GitHub 장애(GithubApiUnavailableException) 말고도(예: App JWT를 만들지 못함) 요청한 채로 남기지 않고 다시 요청할 차례로 돌린다.
				this.metrics.request(false);
				tally.failed++;
				boolean giveUp = redelivery.requestCount() >= MAX_REQUESTS;
				String error = switch (ex) {
					case GithubApiRejectedException rejected -> "GitHub가 재전송 요청을 거절했어요: status=" + rejected.status();
					case GithubApiUnavailableException unavailable -> "GitHub에 재전송을 요청하지 못했어요";
					default -> {
						log.error("웹훅 재전송 요청 중 예상하지 못한 오류가 났어요: guid={}", redelivery.deliveryGuid(), ex);
						yield "재전송 요청 중 예상하지 못한 오류: " + ex.getClass().getName();
					}
				};
				if (recordFailure(redelivery, giveUp, () -> this.redeliveries.recordRequestFailure(redelivery.id(),
						redelivery.requestCount(), error, giveUp, this.clock.instant())) && giveUp) {
					gaveUp(redelivery, error);
					tally.gaveUp++;
				}
			}
		}
	}

	/**
	 * 실패를 남긴다. 그만두는 것({@code GAVE_UP})이면 같은 트랜잭션에서 운영 채널 알림도 남긴다 (S24).
	 *
	 * @param write 바꾼 행 수를 돌려주는 조건부 쓰기
	 * @return 이 실행이 바꿨는지
	 */
	private boolean recordFailure(Redelivery redelivery, boolean giveUp, IntSupplier write) {
		return Boolean.TRUE.equals(this.transaction.execute(status -> {
			if (write.getAsInt() != 1) {
				return false;
			}
			if (giveUp) {
				raiseGaveUp(redelivery);
			}
			return true;
		}));
	}

	private void raiseGaveUp(Redelivery redelivery) {
		this.opsAlerts.gaveUp(redelivery.deliveryGuid(), redelivery.eventType(), redelivery.originalDeliveredAt());
	}

	private void gaveUp(Redelivery redelivery, String reason) {
		this.metrics.gaveUp();
		log.warn("웹훅 전달을 메우지 못해 더 재전송을 요청하지 않아요. 판정에 빠진 풀이가 있으면 이의로 고쳐요 "
				+ "(docs/ops/runbooks/webhook-replay.md): guid={}, event={}, deliveredAt={}, requests={}, reason={}",
				redelivery.deliveryGuid(), redelivery.eventType(), redelivery.originalDeliveredAt(),
				redelivery.requestCount(), reason);
	}

	/** 한 실행에서 센 수. */
	private static final class Tally {

		int queued;

		int accepted;

		int failed;

		int gaveUp;

	}

}
