package com.duskafka.studybot.study.persistence;

/** 다음 기수를 이어갈지에 대한 멤버의 응답 (R13 '이어가기 확인', S27). 답하지 않은 멤버는 응답이 없고 이어간다. */
public enum ContinuationAnswer {

	/** 이어가기. */
	CONTINUE,

	/** 그만. 마지막 날이 끝나는 순간 탈퇴한다 (R14 '이어가기에서 그만한 멤버'). */
	STOP

}
