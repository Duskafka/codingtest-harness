package com.duskafka.studybot.study.service;

import com.duskafka.studybot.common.time.StudyCalendar;
import com.duskafka.studybot.study.persistence.Season;
import com.duskafka.studybot.study.persistence.SeasonRepository;
import com.duskafka.studybot.study.persistence.StudyRule;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 기수 행을 오늘까지 이어 만든다 (R13, OD-07, 5.13). 판정 배치의 기수 준비({@code study.StudySeasons})와 닫기 예약({@link StudyClosingService})이
 * 함께 쓴다. 부르는 쪽이 스터디 행을 잠근다 (결정 제안서 006).
 */
@Component
@RequiredArgsConstructor
public class SeasonRows {

	private final SeasonRepository seasonRepository;

	/**
	 * 마지막 기수 행이 시작했으면(시작일 ≤ 오늘) 다음 기수 행을 예정으로 만든다. 마지막 행의 시작일이 오늘보다 뒤가 될 때까지 되풀이한다. 서버가 기수
	 * 길이보다 오래 꺼져 있었어도 판정할 날마다 기수 행이 있게 하려는 것이다. 시작일은 마지막 행의 끝 + 1(OD-07), 길이는 그 시작일에 적용되는 규칙
	 * 버전(다음 기수부터 적용하는 변경 포함, R2)이다.
	 *
	 * @return 스터디의 기수 행 전부, 번호 순서. 기수가 하나도 없으면 비어 있다
	 */
	public List<Season> extendThrough(long studyId, List<StudyRule> rules, LocalDate today, Instant now) {
		List<Season> seasons = new ArrayList<>(this.seasonRepository.findByStudyIdOrderBySeqAsc(studyId));
		if (seasons.isEmpty()) {
			return seasons;
		}
		Season last = seasons.getLast();
		while (!last.getStartDay().isAfter(today)) {
			LocalDate start = last.getEndDay().plusDays(1);
			last = this.seasonRepository
				.save(new Season(studyId, last.getSeq() + 1, start, endDayOf(start, rules), now));
			seasons.add(last);
		}
		return seasons;
	}

	/** 그날 시작하는 기수의 끝 날짜. 길이는 그 시작일에 적용되는 규칙 버전이다 (R2, 5.13 '경계일 계산은 StudyCalendar 한 곳에서'). */
	static LocalDate endDayOf(LocalDate startDay, List<StudyRule> rules) {
		return StudyCalendar.seasonEndDay(startDay, StudyTimeline.ruleOn(rules, startDay).getSeasonLengthDays());
	}

}
