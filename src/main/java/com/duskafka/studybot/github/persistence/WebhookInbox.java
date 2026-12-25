package com.duskafka.studybot.github.persistence;

import com.duskafka.studybot.common.inbox.WebhookSource;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * 웹훅 수신함의 한 행 (data-model.md 4.3 {@code webhook_inbox}, 5.3).
 *
 * <p>행은 {@link WebhookInboxRepository#insertIfAbsent}가 한 문장으로 만든다 (같은 전달이 동시에 와도 한 행만 남게).
 * 이 엔티티는 처리 결과를 남길 때만 쓴다. 처리 실패는 처리 트랜잭션이 롤백된 뒤 {@link WebhookInboxRepository#recordFailure}로 남긴다.
 *
 * <p>{@code payload} 컬럼은 매핑하지 않는다. 처리기는 요청에서 읽은 본문을 받고, 엔티티로 payload를 읽거나 쓸 일이 없다.
 * JSONB를 엔티티에 매핑하면 Hibernate의 JSON 변환기(Jackson 버전)에 기대게 된다 (S06 PR 판단 기록).
 */
@Entity
@Table(name = "webhook_inbox")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class WebhookInbox {

	/** {@code last_error}에 남기는 최대 글자 수. 긴 메시지는 잘라서 남긴다. */
	public static final int LAST_ERROR_MAX_LENGTH = 2000;

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Enumerated(EnumType.STRING)
	@Column(name = "source", nullable = false, updatable = false)
	private WebhookSource source;

	@Column(name = "delivery_id", nullable = false, updatable = false)
	private String deliveryId;

	/** 이벤트 이름. GitHub는 {@code X-GitHub-Event} 값 그대로다 (예: {@code push}). */
	@Column(name = "event_type", nullable = false, updatable = false)
	private String eventType;

	/** 받은 시각. push의 풀이 인정 시각이다 (D5, 5.3 'push 처리 순서' 6). */
	@Column(name = "received_at", nullable = false, updatable = false)
	private Instant receivedAt;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false)
	private WebhookInboxStatus status;

	/** 처리를 시도한 횟수 (워커의 시도와 관리자 재처리를 모두 센다). 6번째 실패에 DEAD가 된다 (S18). */
	@Column(name = "attempts", nullable = false)
	private int attempts;

	/** 다음 재시도 시각. FAILED일 때만 있다. 워커는 이 시각이 지난 FAILED 행을 다시 가져간다 (S18). */
	@Column(name = "next_attempt_at")
	private @Nullable Instant nextAttemptAt;

	@Column(name = "last_error")
	private @Nullable String lastError;

	/** 처리를 마친 시각 (PROCESSED, IGNORED). 실패하면 비어 있다. */
	@Column(name = "processed_at")
	private @Nullable Instant processedAt;

	/** 처리했다. 처리를 기다리는(RECEIVED·FAILED) 행이나 관리자가 다시 처리하는 DEAD 행에서 부른다. */
	public void markProcessed(Instant at) {
		finish(WebhookInboxStatus.PROCESSED, Objects.requireNonNull(at, "at"));
	}

	/** 처리할 것이 없어 무시했다. {@link #markProcessed}와 같은 상태에서 부른다. */
	public void markIgnored(Instant at) {
		finish(WebhookInboxStatus.IGNORED, Objects.requireNonNull(at, "at"));
	}

	/**
	 * 처리할 수 없어 더 시도하지 않는다 (DEAD). 처리를 기다리는 행의 원본이 이미 지워졌을 때 워커가 부른다 (S18). 시도 횟수를 하나 올린다.
	 * 처리하다 실패해 DEAD가 되는 것은 처리 트랜잭션이 롤백된 뒤라 {@link WebhookInboxRepository#recordFailure}로 남긴다.
	 */
	public void markDead(String error) {
		Objects.requireNonNull(error, "error");
		if (this.status != WebhookInboxStatus.RECEIVED && this.status != WebhookInboxStatus.FAILED) {
			throw new IllegalStateException("DEAD는 처리를 기다리는 행에만 남길 수 있어요: " + this.status);
		}
		this.status = WebhookInboxStatus.DEAD;
		this.attempts++;
		this.nextAttemptAt = null;
		this.lastError = truncateError(error);
	}

	/** {@code last_error}에 남길 모양으로 자른다 ({@link #LAST_ERROR_MAX_LENGTH}자까지). */
	public static String truncateError(String error) {
		return error.length() > LAST_ERROR_MAX_LENGTH ? error.substring(0, LAST_ERROR_MAX_LENGTH) : error;
	}

	/**
	 * 처리 결과를 남긴다. 처리를 기다리는 행(RECEIVED, 다음 시도 시각이 된 FAILED)은 워커가, FAILED·DEAD 행은 관리자 재처리가 부른다 (S18).
	 * 이미 끝난 행(PROCESSED·IGNORED)에서 부르면 버그다. 시도 횟수를 올리고 다음 시도 시각과 오류를 지운다.
	 */
	private void finish(WebhookInboxStatus result, Instant at) {
		if (this.status == WebhookInboxStatus.PROCESSED || this.status == WebhookInboxStatus.IGNORED) {
			throw new IllegalStateException("이미 처리를 마친 행이에요: " + this.status);
		}
		this.status = result;
		this.attempts++;
		this.processedAt = at;
		this.nextAttemptAt = null;
		this.lastError = null;
	}

}
