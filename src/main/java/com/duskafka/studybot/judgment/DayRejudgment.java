package com.duskafka.studybot.judgment;

import com.duskafka.studybot.study.JudgingDay;
import com.duskafka.studybot.study.JudgingDays;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 특정 스터디·날짜 다시 판정 (관리자 도구, S15 만들 것 5, 5.17 '결과 있는 행은 건너뜀'). 판정 배치가 이미 지나간 날(진행 지점 이하)에서
 * 결과가 빈 멤버 일만 그날의 규칙·대상·기수로 판정한다. 배치가 어떤 멤버의 판정에 실패해 멈췄다가 다른 실행이 넘어간 경우 같은 빈칸을
 * 손으로 채운다.
 *
 * <p>판정 배치와 같은 {@link MemberJudge}를 멤버마다 따로 트랜잭션으로 부른다. 결과가 있는 멤버 일은 잠근 뒤 건너뛰니 다시 불러도
 * 안전하다 (5.10 '주의할 것'). 진행 지점은 움직이지 않으므로 결과 알림({@code DAILY_RESULT})을 다시 만들지 않는다 (결정 제안서 010).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DayRejudgment {

	private final JudgingDays judgingDays;

	private final MemberJudge memberJudge;

	/**
	 * @throws com.duskafka.studybot.common.error.NotFoundException 없는 스터디
	 * @throws com.duskafka.studybot.common.error.ConflictException {@code DAY_NOT_JUDGED_YET}: 판정 배치가 아직 그날까지 오지 않음
	 */
	public RejudgeSummary rejudge(long studyId, LocalDate studyDay) {
		JudgingDay day = this.judgingDays.judgedDay(studyId, studyDay);
		int judged = 0;
		int alreadyJudged = 0;
		int failed = 0;
		for (long userId : day.targetUserIds()) {
			try {
				if (this.memberJudge.judge(day, userId).isPresent()) {
					judged++;
				}
				else {
					alreadyJudged++;
				}
			}
			catch (RuntimeException ex) {
				log.error("다시 판정하다 실패했어요: study={}, day={}, user={}", studyId, studyDay, userId, ex);
				failed++;
			}
		}
		log.info("다시 판정했어요: study={}, day={}, 판정 {}명, 이미 판정 {}명, 실패 {}명", studyId, studyDay, judged,
				alreadyJudged, failed);
		return new RejudgeSummary(studyId, studyDay, judged, alreadyJudged, failed);
	}

}
