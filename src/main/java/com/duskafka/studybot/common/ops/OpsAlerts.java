package com.duskafka.studybot.common.ops;

/**
 * 운영 채널 알림을 남기는 곳 (S24 만들 것 3, 결정 제안서 019). 모듈은 여기에 남기기만 하고, 디스코드로 보내는 일은 notification이 한다. 어느 모듈도
 * notification에 의존하지 않게 인터페이스를 common에 둔다 (결정 제안서 011과 같은 의존 역전).
 */
public interface OpsAlerts {

	/**
	 * 알림을 남긴다. 부르는 쪽에 트랜잭션이 있으면 거기에 들어가서, 그 트랜잭션이 되돌아가면 알림도 남지 않는다. 없으면 바로 커밋한다. 같은
	 * {@code dedupeKey}가 이미 있으면 아무것도 하지 않는다.
	 *
	 * @return 새로 남겼는지
	 */
	boolean raise(OpsAlert alert);

}
