package com.duskafka.studybot.common.inbox;

/**
 * GitHub가 아닌 곳에서 온 웹훅의 처리기 (architecture.md 4.2, 결정 제안서 022). 그 소스를 맡은 모듈이 구현해 스프링 빈으로 두면, 수신함
 * 워커와 관리자 재처리(github 모듈)가 소스로 찾아 부른다. 소스 하나에 처리기는 하나다 (둘이면 앱이 뜨지 않는다). GitHub 웹훅은 이벤트마다
 * 처리기가 따로 있어 여기에 들지 않는다.
 *
 * <p>지킬 것
 * <ul>
 * <li>수신함 행을 잠근 트랜잭션 안에서 불린다. 처리기가 바꾼 DB 상태와 수신함 상태({@link HandlingResult})는 함께 커밋되거나 함께
 * 롤백된다. 행 잠금과 DB 연결을 잡고 있으니 느린 외부 호출을 하지 않는다.</li>
 * <li>실패는 예외로 알린다. 그러면 워커가 다시 시도하고, 한도를 넘으면 {@code DEAD}로 두고 운영 채널에 알린다 (5.3 P2).</li>
 * <li>같은 행으로 다시 불려도 결과가 같게 만든다.</li>
 * </ul>
 */
public interface InboxHandler {

	/** 맡는 소스. */
	WebhookSource source();

	/** 웹훅 하나를 처리한다. 위 '지킬 것'을 따른다. */
	HandlingResult handle(InboxDelivery delivery);

}
