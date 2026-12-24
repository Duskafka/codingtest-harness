package com.duskafka.studybot.notification.season;

import com.duskafka.studybot.study.StudyContinuations;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 이어가기 질문 생성 (S27 만들 것 1, 5.13). 스케줄은 {@link SeasonQuestionSchedule}이 건다 (1분마다, ShedLock).
 *
 * <p>스터디마다 트랜잭션 하나로 만들고, 한 스터디의 오류는 다른 스터디를 막지 않는다 (마감 전 알림과 같은 방식). 진행 지점은 두지 않는다. 질문 기간 내내 아직
 * 답하지 않은 멤버를 보고 이미 만든 질문은 {@code dedupe_key}로 거른다. 그래서 서버가 꺼져 있었거나, 닫기 예약을 취소했거나, 방장을 위임해 새로 물을 사람이
 * 생겨도 따로 할 일이 없다.
 *
 * <p>지표: {@code studybot.notification.season-question.errors}(스터디마다 생성에 실패한 수).
 */
@Slf4j
@Component
public class SeasonQuestionGenerator {

	private final StudyContinuations continuations;

	private final SeasonQuestionWriter writer;

	private final Counter errorCounter;

	SeasonQuestionGenerator(StudyContinuations continuations, SeasonQuestionWriter writer, MeterRegistry meterRegistry) {
		this.continuations = continuations;
		this.writer = writer;
		this.errorCounter = Counter.builder("studybot.notification.season-question.errors")
			.description("이어가기 질문 생성에 실패한 스터디 수")
			.register(meterRegistry);
	}

	/**
	 * 활성 스터디마다 질문을 만든다.
	 *
	 * @return 새로 넣은 알림 수
	 */
	public int run() {
		int created = 0;
		for (long studyId : this.continuations.activeStudyIds()) {
			try {
				created += askStudy(studyId);
			}
			catch (RuntimeException ex) {
				log.error("이어가기 질문을 만들지 못했어요: study={}", studyId, ex);
				this.errorCounter.increment();
			}
		}
		if (created > 0) {
			log.info("이어가기 질문: {}개 만듦", created);
		}
		return created;
	}

	/**
	 * 스터디 하나의 질문을 만든다.
	 *
	 * @return 새로 넣은 알림 수
	 */
	public int askStudy(long studyId) {
		return this.writer.ask(studyId);
	}

}
