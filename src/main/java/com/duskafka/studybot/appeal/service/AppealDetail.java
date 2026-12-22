package com.duskafka.studybot.appeal.service;

import com.duskafka.studybot.verification.ReceivedSolve;
import java.util.List;

/**
 * 이의 하나의 상세.
 *
 * @param view 목록과 같은 값
 * @param receivedSolves 판정 정정이면 신청자가 그날과 다음 날에 GitHub으로 보낸 풀이, 받은 순서 (복구 근거, S22 만들 것 9). 반대면 비어 있다
 */
public record AppealDetail(AppealView view, List<ReceivedSolve> receivedSolves) {

	public AppealDetail {
		receivedSolves = List.copyOf(receivedSolves);
	}

}
