package com.duskafka.studybot.github.inbox;

/** 수신함 행 하나를 처리해 본 결과 ({@link InboxProcessor#process}). */
public enum InboxOutcome {

	/** 처리했다 (PROCESSED). */
	PROCESSED,

	/** 처리할 것이 없어 무시했다 (IGNORED). */
	IGNORED,

	/** 실패해서 다음 시도 시각을 정했다 (FAILED). */
	FAILED,

	/** 실패가 한도를 넘어 더 시도하지 않는다 (DEAD). */
	DEAD,

	/** 가져가지 않았다: 처리할 상태가 아니거나, 다음 시도 시각 전이거나, 다른 워커가 잡고 있다. */
	SKIPPED,

	/** 처리에 실패했는데 실패도 남기지 못했다. 행은 그대로 남아 다음 실행이 다시 가져간다. */
	UNRECORDED

}
