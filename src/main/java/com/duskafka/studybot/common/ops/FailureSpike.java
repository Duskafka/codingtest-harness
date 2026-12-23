package com.duskafka.studybot.common.ops;

/** 실패율 급증의 기준 (9.9): 그날 {@value #MIN_TOTAL}건 이상이고 절반 이상 실패 (사람이 정함 2026-12-23 S24 세션 "10건 이상, 50%"). */
public final class FailureSpike {

	/** 이보다 적으면 비율이 높아도 급증으로 보지 않는다. */
	public static final int MIN_TOTAL = 10;

	private FailureSpike() {
	}

	public static boolean isSpike(long failed, long total) {
		return total >= MIN_TOTAL && failed * 2 >= total;
	}

}
