package com.duskafka.studybot.progress.service;

import com.duskafka.studybot.progress.JudgmentResult;
import com.duskafka.studybot.progress.MemberDayProgress;
import com.duskafka.studybot.progress.persistence.MemberDayRepository;
import com.duskafka.studybot.progress.persistence.MyMemberDayRow;
import com.duskafka.studybot.study.MyStudyDays;
import com.duskafka.studybot.study.MyStudyDays.MyStudyDay;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 내 스터디 목록과 스터디마다 오늘 내 상태 ({@code GET /api/studies}, api.md 4.4, S16 PR #44 스펙 변경 제안 1). 목록 API는 오늘 상태를
 * 아는 progress가 맡는다 (사람이 정함 2026-12-01 "목록 API를 progress 웹으로 옮김", progress → study, architecture.md 4.2).
 *
 * <p>상태는 오늘 현황과 같은 규칙({@link MemberDayProgress#evaluate})으로 정한다. 쿼리 수는 스터디 수와 관계없다: 목록과 그날
 * 맥락({@link MyStudyDays}) 다음에 내 멤버 일과 내 스트릭({@link Streaks}, S26)을 한 번씩 읽는다. 오늘 현황처럼 한 스냅샷에서 읽도록 {@code REPEATABLE_READ}다.
 */
@Service
@RequiredArgsConstructor
public class MyStudyTodayService {

	private final MyStudyDays myStudyDays;

	private final MemberDayRepository memberDays;

	private final Streaks streaks;

	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
	public Page<MyStudyToday> page(long userId, int page, int size) {
		Page<MyStudyDay> days = this.myStudyDays.page(userId, page, size);
		if (days.isEmpty()) {
			return days.map(day -> todayOf(day, null, Streak.NONE));
		}
		List<MyStudyDay> content = days.getContent();
		LocalDate from = content.stream().map(MyStudyDay::studyDay).min(Comparator.naturalOrder()).orElseThrow();
		LocalDate to = content.stream().map(MyStudyDay::studyDay).max(Comparator.naturalOrder()).orElseThrow();
		Map<Key, MyMemberDayRow> rows = this.memberDays
			.findMyDayRows(userId, content.stream().map(MyStudyDay::studyId).toList(), from, to)
			.stream()
			.collect(Collectors.toMap(row -> new Key(row.studyId(), row.studyDay()), Function.identity()));
		Map<Long, Streak> streaks = this.streaks.of(userId,
				content.stream().collect(Collectors.toMap(MyStudyDay::studyId, MyStudyDay::judgedFrom)));
		return days.map(day -> todayOf(day, rows.get(new Key(day.studyId(), day.studyDay())),
				streaks.getOrDefault(day.studyId(), Streak.NONE)));
	}

	private static MyStudyToday todayOf(MyStudyDay day, @Nullable MyMemberDayRow row, Streak streak) {
		int solvedCount = row == null ? 0 : row.solvedCount();
		boolean exemptionUsed = row != null && row.exemptionUsedAt() != null;
		MemberDayProgress progress = MemberDayProgress.evaluate(day.judged(), day.restDay(), day.dailyGoal(), solvedCount,
				exemptionUsed);
		return new MyStudyToday(day, progress, solvedCount, row == null ? null : row.result(), streak.current());
	}

	private record Key(long studyId, LocalDate studyDay) {
	}

	/**
	 * 내 스터디 하나와 오늘 내 상태.
	 *
	 * @param study 스터디와 오늘의 맥락
	 * @param progress 오늘 상태와 면제 까닭
	 * @param solvedCount 오늘 센 문제 수
	 * @param result 판정 결과. 판정 전이면 {@code null}
	 * @param currentStreak 이 스터디에서 내 지금 스트릭 (S26)
	 */
	public record MyStudyToday(MyStudyDay study, MemberDayProgress progress, int solvedCount,
			@Nullable JudgmentResult result, int currentStreak) {
	}

}
