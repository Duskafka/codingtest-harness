package com.duskafka.studybot.common.inbox;

/**
 * 확인한 웹훅을 수신함에 남기는 곳 (5.3 P2, architecture.md 4.2, 결정 제안서 022). 수신함({@code webhook_inbox})은 github 모듈에 있고
 * 카카오톡 공유 결과(S29)의 웹훅 주소는 notification 모듈에 있는데, 두 모듈 사이에는 화살표가 없다. 그래서 여기 인터페이스를 두고 github이
 * 구현한다.
 *
 * <p>보낸 곳이 맞는지는 부르는 쪽이 먼저 확인한다 (GitHub와 디스코드는 서명, 카카오는 헤더의 키). {@link #receive}로 남긴 뒤에는 수신함 워커가
 * 처리하고 실패하면 다시 시도한다. 디스코드 명령은 3초 안에 결과로 답해야 해서 요청 안에서 처리하고 {@link #recordHandled}로 남긴다 (결정 제안서
 * 023).
 */
public interface InboxIntake {

	/** 받은 결과. */
	enum Receipt {

		/** 새 전달이라 수신함에 남겼다. */
		ACCEPTED,

		/** 이미 받은 전달이라 아무것도 하지 않았다. */
		DUPLICATE

	}

	/**
	 * 웹훅 하나를 {@code RECEIVED}로 남긴다. 부르는 쪽 트랜잭션과 따로 커밋한다. 저장하지 못하면(DB 장애) 503이 되는 예외를 던진다.
	 *
	 * @param deliveryId 보낸 곳이 준 전달 ID. {@code (source, deliveryId)}가 같은 것은 한 번만 남는다 (T2)
	 * @param eventType 이벤트 이름
	 * @param payloadJson 남길 JSON 문서. 부르는 쪽이 JSON인지 먼저 확인한다
	 */
	Receipt receive(WebhookSource source, String deliveryId, String eventType, String payloadJson);

	/**
	 * 요청 안에서 바로 처리하는 웹훅 하나를 {@code PROCESSED}로 남긴다 (S30 디스코드 명령, 결정 제안서 023). {@link #receive}와 달리 <b>부르는 쪽
	 * 트랜잭션에 들어간다</b>. 그래서 처리한 일과 이 기록이 함께 커밋되거나 함께 되돌아간다. 트랜잭션이 없으면 예외다. 워커는 이 행을 처리하지 않는다.
	 *
	 * <p>처리하기 전에 먼저 부른다. 같은 전달을 처리하는 다른 트랜잭션이 있으면 끝날 때까지 기다린다. {@link Receipt#DUPLICATE}면 이미 처리한 전달이라
	 * 부르는 쪽은 아무것도 바꾸지 않아야 한다.
	 *
	 * @param payloadJson 남길 JSON 문서. 다시 처리하는 데 쓰지 않으니 꼭 필요한 것만 남긴다
	 */
	Receipt recordHandled(WebhookSource source, String deliveryId, String eventType, String payloadJson);

}
