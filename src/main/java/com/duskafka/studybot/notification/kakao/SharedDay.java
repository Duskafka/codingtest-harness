package com.duskafka.studybot.notification.kakao;

import java.time.LocalDate;

/**
 * 방장이 오늘 카드를 카카오톡으로 공유한 스터디와 날. 수신함에는 이 둘만 남는다 (9.8 '최소 수집', 결정 제안서 022).
 *
 * @param studyDay 카드가 보여 준 스터디 일. 웹훅을 받은 날이 아니다
 */
record SharedDay(long studyId, LocalDate studyDay) {
}
