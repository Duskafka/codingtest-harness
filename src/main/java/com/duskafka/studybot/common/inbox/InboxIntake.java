package com.duskafka.studybot.common.inbox;

/**
 * 확인한 웹훅을 수신함에 남기는 곳 (5.3 P2, architecture.md 4.2, 결정 제안서 022). 수신함({@code webhook_inbox})은 github 모듈에 있고
 * 카카오톡 공유 결과(S29)의 웹훅 주소는 notification 모듈에 있는데, 두 모듈 사이에는 화살표가 없다. 그래서 여기 인터페이스를 두고 github이
 * 구현한다.
 *
 * <p>보낸 곳이 맞는지는 부르는 쪽이 먼저 확인한다 (GitHub는 서명, 카카오는 헤더의 키). 남긴 뒤에는 수신함 워커가 처리하고 실패하면 다시
 * 시도한다.
 */
public interface InboxIntake {

	/** 받은 결과. */
	enum Receipt {

		/** 새 전달이라 수신함에 남겼다. 처리는 워커가 한다. */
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

}
