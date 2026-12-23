package com.duskafka.studybot.study;

/** 한 멤버의 스터디 일을 판정하지 않는 까닭 (통계의 달력, S26). 멤버가 아니었던 날이 먼저고 그다음이 기수 밖이다. */
public enum NotJudgedReason {

	/** 가입하기 전이거나, 기수 안에서 가입했지만 판정을 시작하기 전(가입한 날, R14). 나갔다가 다시 가입한 날도 같다. */
	BEFORE_JUDGING,

	/** 탈퇴하거나 내보내진 뒤, 다시 가입하기 전 (R14). */
	AFTER_LEAVING,

	/** 멤버였지만 기수 밖 (R9). 1기를 시작하기 전(그때 가입한 날 포함)과 스터디를 닫은 뒤도 그렇다. */
	OUTSIDE_SEASON

}
