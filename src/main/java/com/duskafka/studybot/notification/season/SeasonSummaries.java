package com.duskafka.studybot.notification.season;

import com.duskafka.studybot.common.error.NotFoundException;
import com.duskafka.studybot.ledger.SeasonSettlements;
import com.duskafka.studybot.ledger.SeasonSettlements.SeasonSettlement;
import com.duskafka.studybot.progress.SeasonRecords;
import com.duskafka.studybot.progress.SeasonRecords.SeasonRecord;
import com.duskafka.studybot.study.SettledSeasons;
import com.duskafka.studybot.study.SettledSeasons.SeasonMember;
import com.duskafka.studybot.study.SettledSeasons.SeasonTurnout;
import com.duskafka.studybot.study.SettledSeasons.SettledSeason;
import com.duskafka.studybot.study.StudyAccess;
import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 정산이 확정된 기수의 요약: 완주율, 총 풀이 수, 가장 긴 스트릭, 정산 (S27 만들 것 4·5, R13, 5.13). 웹 푸시·디스코드 게시·화면 14가 같은 값을 쓴다.
 *
 * <p>저장하지 않고 읽을 때 study·progress·ledger의 값을 모은다. 그래서 S27을 배포하기 전에 확정된 기수도 볼 수 있다. 정산만 확정할 때 남긴 스냅샷이다
 * (5.11).
 */
@Component
@RequiredArgsConstructor
public class SeasonSummaries {

	private static final String NOT_FOUND_CODE = "SEASON_SUMMARY_NOT_FOUND";

	private static final String NOT_FOUND_DETAIL = "아직 정산이 확정된 기수가 없거나, 그 기수의 정산이 확정되지 않았어요.";

	private final StudyAccess studyAccess;

	private final SettledSeasons settledSeasons;

	private final SeasonRecords records;

	private final SeasonSettlements settlements;

	/** 방금 정산을 확정한 기수의 요약 ({@code SeasonSettled}를 받은 트랜잭션 안에서 부른다). */
	@Transactional(readOnly = true)
	public Optional<SeasonSummary> of(long studyId, long seasonId) {
		return find(studyId, season -> season.seasonId() == seasonId);
	}

	/** 이날 끝난 기수의 요약. 정산이 확정되지 않았으면 빈 값이다. 기수의 날은 겹치지 않아 하나뿐이다. */
	@Transactional(readOnly = true)
	public Optional<SeasonSummary> endedOn(long studyId, LocalDate endDay) {
		return find(studyId, season -> season.endDay().equals(endDay));
	}

	/**
	 * 멤버가 보는 기수 요약 (화면 14).
	 *
	 * @param viewerId 보는 사람. 지금 멤버가 아니면 404
	 * @param seq 기수 번호. {@code null}이면 가장 최근에 확정된 기수
	 * @throws NotFoundException 정산이 확정된 그 기수가 없을 때 {@code SEASON_SUMMARY_NOT_FOUND}
	 */
	@Transactional(readOnly = true)
	public SeasonSummaryView view(long studyId, long viewerId, @Nullable Integer seq) {
		this.studyAccess.requireMember(studyId, viewerId);
		List<SettledSeason> settled = this.settledSeasons.of(studyId);
		int index = seq == null ? settled.size() - 1 : indexOf(settled, seq);
		if (index < 0) {
			throw new NotFoundException(NOT_FOUND_CODE, NOT_FOUND_DETAIL);
		}
		SeasonSummary summary = summarize(studyId, settled.get(index));
		return new SeasonSummaryView(summary, summary.longestStreaks().get(viewerId),
				this.settlements.startingOn(studyId, summary.startDay()).orElse(null),
				index > 0 ? settled.get(index - 1).seq() : null,
				index + 1 < settled.size() ? settled.get(index + 1).seq() : null);
	}

	private static int indexOf(List<SettledSeason> settled, int seq) {
		return settled.stream().map(SettledSeason::seq).toList().indexOf(seq);
	}

	private Optional<SeasonSummary> find(long studyId, Predicate<SettledSeason> wanted) {
		return this.settledSeasons.of(studyId).stream().filter(wanted).findFirst().map(season -> summarize(studyId, season));
	}

	private SeasonSummary summarize(long studyId, SettledSeason season) {
		SeasonTurnout turnout = this.settledSeasons.turnoutOf(studyId, season);
		SeasonRecord seasonRecord = this.records.of(studyId, season, turnout.members());
		return new SeasonSummary(studyId, season.seq(), season.startDay(), season.endDay(), turnout.starters(),
				turnout.completers(), seasonRecord.totalSolves(), seasonRecord.longestStreaks(), turnout.members());
	}

	/**
	 * 기수 요약의 숫자.
	 *
	 * @param studyId 스터디 ID
	 * @param seq 기수 번호
	 * @param startDay 첫 스터디 일
	 * @param endDay 마지막 스터디 일 (포함)
	 * @param starters 첫날에 멤버였던 사람 수
	 * @param completers 그중 완주한 사람 수
	 * @param totalSolves 기수 동안 센 풀이 수
	 * @param longestStreaks 사람마다 그 기수 안에서 가장 긴 스트릭. 그 기수에 판정받은 날이 없는 사람은 없다
	 * @param members 그 기수에 판정받은 날이 있는 사람
	 */
	public record SeasonSummary(long studyId, int seq, LocalDate startDay, LocalDate endDay, int starters, int completers,
			long totalSolves, Map<Long, Integer> longestStreaks, List<SeasonMember> members) {

		public SeasonSummary {
			Objects.requireNonNull(startDay, "startDay");
			Objects.requireNonNull(endDay, "endDay");
			longestStreaks = Map.copyOf(longestStreaks);
			members = List.copyOf(members);
		}

		/** 완주율(%), 반올림. 첫날 멤버가 없으면 0이다. */
		public int completionPercent() {
			return this.starters == 0 ? 0 : Math.toIntExact(Math.round(100.0 * this.completers / this.starters));
		}

		/** 스터디의 가장 긴 스트릭. 누구의 것인지는 말하지 않는다 (사람이 정함 2026-12-23 PR #136 "각자 자기 것 + 최고값은 숫자만"). */
		public int longestStreak() {
			return this.longestStreaks.isEmpty() ? 0 : Collections.max(this.longestStreaks.values());
		}

	}

	/**
	 * 한 멤버가 보는 기수 요약.
	 *
	 * @param summary 요약의 숫자
	 * @param myLongestStreak 보는 사람의 가장 긴 스트릭. 그 기수에 판정받은 날이 없으면 {@code null}
	 * @param settlement 기수 정산. 남긴 것이 없으면 {@code null}
	 * @param previousSeq 요약을 볼 수 있는 앞 기수의 번호. 없으면 {@code null}
	 * @param nextSeq 요약을 볼 수 있는 다음 기수의 번호. 없으면 {@code null}
	 */
	public record SeasonSummaryView(SeasonSummary summary, @Nullable Integer myLongestStreak,
			@Nullable SeasonSettlement settlement, @Nullable Integer previousSeq, @Nullable Integer nextSeq) {

		public SeasonSummaryView {
			Objects.requireNonNull(summary, "summary");
		}

	}

}
