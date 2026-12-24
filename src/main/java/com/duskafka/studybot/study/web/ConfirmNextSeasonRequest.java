package com.duskafka.studybot.study.web;

import com.duskafka.studybot.study.persistence.ContinuationAnswer;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/**
 * {@code POST /api/studies/{id}/seasons/next/confirm} 요청 (api.md 4.4, R13 '이어가기 확인', S27). 둘 다 있어야 한다.
 *
 * @param seasonSeq 끝나 가는 기수의 번호. 스터디 상세의 {@code continuation.seasonSeq}를 그대로 보낸다. 오래 열어 둔 화면이 다음 기수의 질문에 답하는
 * 일을 막는다
 * @param answer {@code CONTINUE}(이어가기) / {@code STOP}(그만)
 */
record ConfirmNextSeasonRequest(@NotNull @Positive Integer seasonSeq, @NotNull ContinuationAnswer answer) {
}
