package com.duskafka.studybot.progress;

import com.duskafka.studybot.progress.persistence.MemberDayRepository;
import com.duskafka.studybot.progress.persistence.MemberDayRepository.UserCount;
import com.duskafka.studybot.study.SettledSeasons.SeasonMember;
import com.duskafka.studybot.study.SettledSeasons.SettledSeason;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 한 기수에 쌓인 기록: 총 풀이 수와 가장 긴 스트릭 (기수 요약, S27 만들 것 4, 5.13). notification이 부른다 (notification → progress,
 * architecture.md 4.2). 권한 검사는 하지 않는다.
 *
 * <p>저장하지 않고 읽을 때마다 멤버 일로 센다. 판정이 고쳐져도(5.17 다시 판정) 따로 맞출 값이 없다 (통계와 같은 까닭, S26).
 */
@Component
@RequiredArgsConstructor
public class SeasonRecords {

	private final MemberDayRepository memberDays;

	/**
	 * @param members 그 기수에 판정받은 날이 있는 사람. 사람마다 {@link SeasonMember#judgedFrom}부터 센다: 다시 가입하면 처음부터다 (3.1)
	 */
	@Transactional(readOnly = true)
	public SeasonRecord of(long studyId, SettledSeason season, List<SeasonMember> members) {
		Map<Long, Integer> counted = this.memberDays
			.findLongestStreaks(studyId, members.stream().map(SeasonMember::userId).toArray(Long[]::new),
					members.stream().map(SeasonMember::judgedFrom).toArray(LocalDate[]::new), season.endDay())
			.stream()
			.collect(Collectors.toMap(UserCount::getUserId, row -> Math.toIntExact(row.getCount())));
		return new SeasonRecord(this.memberDays.sumSolved(studyId, season.startDay(), season.endDay()),
				members.stream()
					.collect(Collectors.toMap(SeasonMember::userId, member -> counted.getOrDefault(member.userId(), 0))));
	}

	/**
	 * 한 기수의 기록.
	 *
	 * @param totalSolves 기수의 날에 센 풀이 수의 합 (R5). 인정된 수동 인증은 들어가고 확인 대기는 빠진다
	 * @param longestStreaks 사람마다 그 기수 안에서 가장 긴 스트릭. 다른 기수로 이어지는 날은 세지 않는다 (사람이 정함 2026-12-24 S27 세션 "그 기수 안의 날만")
	 */
	public record SeasonRecord(long totalSolves, Map<Long, Integer> longestStreaks) {

		public SeasonRecord {
			longestStreaks = Map.copyOf(longestStreaks);
		}

	}

}
