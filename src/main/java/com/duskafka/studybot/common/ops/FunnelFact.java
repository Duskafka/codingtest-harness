package com.duskafka.studybot.common.ops;

/** 전환 깔때기를 세는 데 쓰는, 사람마다 하나인 시각 (product 2.5 '전환 깔때기', S24). 모두 지우지 않고 남아 있는 행으로만 안다. */
public enum FunnelFact {

	/** 처음 로그인한 시각. 탈퇴한 사람은 없다. */
	LOGGED_IN,

	/** 스터디에 처음 가입한 시각. */
	JOINED,

	/** GitHub 레포를 처음 연결한 시각. */
	REPO_LINKED,

	/** 자동 인증(GitHub·복구) 풀이가 처음 인정된 시각. */
	FIRST_AUTO_SOLVE,

	/** 마지막 풀이 기록의 시각 (수동·확인 대기 포함, 취소·거부된 것 제외). 7일 유지에 쓴다. */
	LAST_SOLVE,

	/** 지금 있는 푸시 구독 중 처음 만든 시각. */
	PUSH_ALLOWED

}
