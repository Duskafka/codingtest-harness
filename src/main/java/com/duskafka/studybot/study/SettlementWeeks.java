package com.duskafka.studybot.study;

import com.duskafka.studybot.auth.UserDirectory;
import com.duskafka.studybot.common.error.NotFoundException;
import com.duskafka.studybot.common.time.SettlementWeek;
import com.duskafka.studybot.study.persistence.Season;
import com.duskafka.studybot.study.persistence.SeasonRepository;
import com.duskafka.studybot.study.persistence.Study;
import com.duskafka.studybot.study.persistence.StudyRepository;
import com.duskafka.studybot.study.persistence.StudyStatus;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 주간 정산을 만들 스터디와 주를 고른다 (S21 만들 것 1, 5.11). ledger가 부른다 (ledger → study, architecture.md 4.2). 금액 계산과 스냅샷은
 * ledger가 한다.
 */
@Component
@RequiredArgsConstructor
public class SettlementWeeks {

	private final StudyRepository studyRepository;

	private final SeasonRepository seasonRepository;

	private final UserDirectory userDirectory;

	private final Clock clock;

	/** 닫힌 스터디를 어디까지 볼지 (일). 가장 최근 주의 첫날은 지금부터 14일 남짓 전이다: 월요일 09:00 직전에는 지지난주를 본다. */
	private static final int CLOSED_WITHIN_DAYS = 16;

	/** 주간 정산을 볼 스터디: 활성 스터디와, 방장의 예약으로 얼마 전에 닫힌 스터디(마지막 주가 남아 있을 수 있음, S23), ID 순서. */
	@Transactional(readOnly = true)
	public List<Long> activeStudyIds() {
		LocalDate today = this.clock.instant().atZone(ZoneOffset.UTC).toLocalDate();
		return this.studyRepository.findIdsToSettle(today.minusDays(CLOSED_WITHIN_DAYS));
	}

	/**
	 * 지금 주간 정산을 만들 수 있는 주. 없으면 빈 값이다. 이미 만들었는지는 보지 않는다.
	 *
	 * <ul>
	 * <li>주는 월요일 09:00이 지난 가장 최근 주 하나다 ({@link SettlementWeek#latestAt}). 오래 밀렸어도 지난 주들을 하나씩 만들지 않는다.
	 * 스냅샷은 만든 시점의 값이라 지난 주를 뒤늦게 만들면 그 주의 값이 아니다.</li>
	 * <li>그 주 일요일까지 판정했어야 한다({@code last_judged_day}). 판정이 밀렸으면 끝난 뒤에 만든다 (사람이 정함 2026-12-22 S21 세션
	 * "스터디 일 월~일, 판정 끝나면").</li>
	 * <li>1기가 그 주 뒤에 시작하면 없다.</li>
	 * <li>방장의 예약으로 닫힌 스터디는 닫히는 날이 든 주까지다. 그 주는 일요일이 아니라 닫히는 날까지 판정했으면 된다 (사람이 정함 2026-12-23 S23
	 * 세션 "마지막 주까지 만듦"). 계정 삭제로 닫힌 스터디는 없다.</li>
	 * </ul>
	 */
	@Transactional(readOnly = true)
	public Optional<DueWeek> due(long studyId) {
		return dueOf(this.studyRepository.findById(studyId)
			.orElseThrow(() -> new NotFoundException(StudyAccess.NOT_FOUND_DETAIL)));
	}

	/**
	 * {@link #due}와 같지만 스터디 행을 잠그고 본다. 겹친 실행을 한 줄로 세우고, 정산하는 동안 기수 만들기·스터디 닫기가 끼어들지 못하게 한다 (결정
	 * 제안서 006). 스냅샷을 넣는 트랜잭션 안에서 부른다.
	 *
	 * <p>방장에게 알림 행을 넣으면 FK가 방장의 사용자 행을 잡는다. 계정 삭제(사용자 행 → 스터디 행)와 교착하지 않게 방장의 사용자 행을 스터디 행보다
	 * 먼저 잡는다 (결정 제안서 011 '잠금'). 그 사이 방장이 바뀌었으면 빈 값이고 다음 실행이 만든다. 닫힌 뒤 혼자 남은 방장이 계정을 삭제했으면 알릴
	 * 사람도 볼 사람도 없으니 빈 값이다 (S23).
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public Optional<DueWeek> lockDue(long studyId) {
		long ownerUserId = this.studyRepository.findOwnerId(studyId)
			.orElseThrow(() -> new NotFoundException(StudyAccess.NOT_FOUND_DETAIL));
		boolean ownerActive = this.userDirectory.holdActive(ownerUserId);
		return dueOf(this.studyRepository.findByIdForUpdate(studyId)
			.orElseThrow(() -> new NotFoundException(StudyAccess.NOT_FOUND_DETAIL)))
			.filter(due -> ownerActive && due.ownerUserId() == ownerUserId);
	}

	private Optional<DueWeek> dueOf(Study study) {
		boolean closed = study.getStatus() == StudyStatus.CLOSED;
		LocalDate closingDay = study.getClosingDay();
		SettlementWeek week = SettlementWeek.latestAt(this.clock.instant(), study.zoneId());
		if (closed && (closingDay == null || closingDay.isBefore(week.startDay()))) {
			return Optional.empty();
		}
		LocalDate lastJudged = study.getLastJudgedDay();
		// 예약으로 닫힌 스터디는 닫히는 날까지 모두 판정했다
		if (!closed && (lastJudged == null || lastJudged.isBefore(week.endDay()))) {
			return Optional.empty();
		}
		List<Season> seasons = this.seasonRepository.findByStudyIdOrderBySeqAsc(study.getId());
		if (seasons.stream().noneMatch(season -> season.isStartedOn(week.endDay()))) {
			return Optional.empty();
		}
		return Optional.of(new DueWeek(study.getId(), study.getName(), study.getMode(), study.getOwnerId(), week));
	}

	/**
	 * 주간 정산을 만들 스터디와 주.
	 *
	 * @param studyId 스터디 ID
	 * @param studyName 스터디 이름 (알림 문구)
	 * @param mode 스터디 모드. 혼자 쓰기는 공유가 없다 (R15)
	 * @param ownerUserId 방장 사용자 ID
	 * @param week 다루는 주
	 */
	public record DueWeek(long studyId, String studyName, StudyMode mode, long ownerUserId, SettlementWeek week) {

		public DueWeek {
			Objects.requireNonNull(studyName, "studyName");
			Objects.requireNonNull(mode, "mode");
			Objects.requireNonNull(week, "week");
		}

	}

}
