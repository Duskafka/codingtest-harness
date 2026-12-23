package com.duskafka.studybot.progress.service;

import com.duskafka.studybot.progress.persistence.MemberDayRepository;
import com.duskafka.studybot.progress.persistence.MemberDayRepository.StreakRow;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 스트릭을 센다 (domain-rules 3.1, S26). 내 스터디 목록과 통계가 같은 계산을 쓴다.
 *
 * <p>저장하지 않고 조회할 때마다 멤버 일의 판정 결과로 센다. 판정이 바뀌어도(R4 자동 정정, R11 이의, 5.17 다시 판정) 따로 고칠 값이 없다
 * (architecture.md 4.2 '진실의 원천은 DB 상태'). DB가 세어 스터디마다 한 줄만 받는다 (9.4 Supabase egress).
 */
@Component
@RequiredArgsConstructor
class Streaks {

	private final MemberDayRepository memberDays;

	/**
	 * @param judgedFromByStudy 스터디마다 지금 멤버십이 판정을 시작하는 날. 이날부터 센다: 다시 가입하면 지금 스트릭도 가장 긴 스트릭도 처음부터다. 나간 날
	 * 바로 다시 가입해도 같다 (사람이 정함 2026-12-23 S26 세션 "둘 다 처음부터")
	 * @return 넘긴 스터디마다 스트릭
	 */
	Map<Long, Streak> of(long userId, Map<Long, LocalDate> judgedFromByStudy) {
		List<Map.Entry<Long, LocalDate>> studies = List.copyOf(judgedFromByStudy.entrySet());
		Map<Long, Streak> counted = this.memberDays
			.findStreaks(userId, studies.stream().map(Map.Entry::getKey).toArray(Long[]::new),
					studies.stream().map(Map.Entry::getValue).toArray(LocalDate[]::new))
			.stream()
			.collect(Collectors.toMap(StreakRow::getStudyId,
					row -> new Streak(Math.toIntExact(row.getCurrent()), Math.toIntExact(row.getLongest()))));
		return studies.stream()
			.collect(Collectors.toMap(Map.Entry::getKey, study -> counted.getOrDefault(study.getKey(), Streak.NONE)));
	}

}
