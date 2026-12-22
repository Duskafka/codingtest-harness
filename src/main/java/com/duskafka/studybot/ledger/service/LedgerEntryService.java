package com.duskafka.studybot.ledger.service;

import com.duskafka.studybot.auth.UserDirectory;
import com.duskafka.studybot.common.error.BadRequestException;
import com.duskafka.studybot.common.error.ConflictException;
import com.duskafka.studybot.common.error.NotFoundException;
import com.duskafka.studybot.ledger.persistence.LedgerEntry;
import com.duskafka.studybot.ledger.persistence.LedgerEntryRepository;
import com.duskafka.studybot.study.SeasonPenalty;
import com.duskafka.studybot.study.StudyAccess;
import com.duskafka.studybot.study.StudyPenalties;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 방장의 납부·보증금·환급 기록 (S20 만들 것 4, R10, 5.11). 실제 돈은 다루지 않고 방장이 확인한 것을 적기만 한다 (D6).
 *
 * <p>같은 요청을 두 번 보내도 줄은 하나다. 화면이 만든 {@code Idempotency-Key}가 원장의 UNIQUE 키가 된다.
 */
@Service
@RequiredArgsConstructor
public class LedgerEntryService {

	/** 이미 쓴 {@code Idempotency-Key}로 다른 내용을 보냄 (409 {@code code}). */
	public static final String KEY_REUSED_CODE = "IDEMPOTENCY_KEY_REUSED";

	/** 기수의 벌금 방식에 맞지 않는 종류 (409 {@code code}). */
	public static final String PENALTY_TYPE_MISMATCH_CODE = "PENALTY_TYPE_MISMATCH";

	/** 아직 시작하지 않은 기수 (409 {@code code}). */
	public static final String SEASON_NOT_STARTED_CODE = "SEASON_NOT_STARTED";

	static final String KEY_REUSED_DETAIL = "이 요청은 이미 다른 내용으로 기록돼 있어요. 원장 기록을 먼저 확인하고, 새로 주고받은 돈일 때만 브라우저에서 화면을 새로 고친 뒤 다시 기록해 주세요.";

	static final String SEASON_NOT_STARTED_DETAIL = "아직 시작하지 않은 기수에는 기록할 수 없어요. 벌금 방식이 시작 전까지 바뀔 수 있어서예요.";

	static final String PENALTY_TYPE_MISMATCH_DETAIL = "이 기수의 벌금 방식에는 맞지 않는 기록이에요.";

	static final String SEASON_NOT_FOUND_DETAIL = "기수를 찾을 수 없어요.";

	static final String ZERO_AMOUNT_DETAIL = "0원은 기록할 수 없어요.";

	static final String CORRECTION_MEMO_DETAIL = "음수 금액은 잘못 적은 기록을 바로잡을 때 써요. 메모에 이유를 적어 주세요.";

	private final LedgerEntryRepository entries;

	private final StudyAccess studyAccess;

	private final StudyPenalties studyPenalties;

	private final UserDirectory userDirectory;

	private final LedgerLines ledgerLines;

	private final Clock clock;

	/**
	 * 원장에 방장의 기록 한 줄을 남긴다. 한 트랜잭션이다.
	 *
	 * <ol>
	 * <li>방장인지 본다. 멤버가 아니면 404, 방장이 아니면 403.</li>
	 * <li>같은 키의 줄이 이미 있으면 내용이 같을 때 그 줄을 돌려주고, 다르면 409 {@value #KEY_REUSED_CODE}. 처음 기록한 뒤 기수나 멤버가 달라졌어도
	 * 다시 보낸 요청의 답이 바뀌지 않게 다른 확인보다 먼저 본다.</li>
	 * <li>금액 0과 메모 없는 음수는 400, 이 스터디에 없는 기수나 멤버였던 적이 없는 사람은 404, 시작하지 않은 기수와 벌금 방식에 맞지 않는 종류는
	 * 409.</li>
	 * <li>줄을 넣는다. 같은 키가 동시에 들어왔으면 하나만 들어가고, 진 쪽은 2와 같이 답한다.</li>
	 * </ol>
	 *
	 * @param key 화면이 만든 {@code Idempotency-Key}
	 */
	@Transactional
	public Recorded record(long studyId, long ownerId, UUID key, NewLedgerEntry entry) {
		// 탈퇴한 사용자가 새 기록을 남기지 않게 한다. 계정 삭제와 겹치면 삭제가 끝날 때까지 기다렸다가 401 (S15 후속).
		this.userDirectory.requireActive(ownerId);
		this.studyAccess.requireOwner(studyId, ownerId);
		String idempotencyKey = key.toString();
		List<SeasonPenalty> seasons = this.studyPenalties.seasonsOf(studyId);
		Optional<LedgerEntry> earlier = this.entries.findByIdempotencyKey(idempotencyKey);
		if (earlier.isPresent()) {
			return replay(earlier.get(), entry, studyId, ownerId, seasons);
		}
		check(studyId, entry, seasons);
		boolean inserted = this.entries.insertIfAbsent(studyId, entry.seasonId(), entry.userId(),
				entry.type().entryType().name(), entry.amount(), null, null, entry.memo(), ownerId, this.clock.instant(),
				idempotencyKey) == 1;
		LedgerEntry saved = this.entries.findByIdempotencyKey(idempotencyKey)
			.orElseThrow(() -> new IllegalStateException("넣은 원장 줄을 찾지 못했어요"));
		return inserted ? new Recorded(line(saved, seasons), true) : replay(saved, entry, studyId, ownerId, seasons);
	}

	private Recorded replay(LedgerEntry earlier, NewLedgerEntry entry, long studyId, long ownerId,
			List<SeasonPenalty> seasons) {
		if (!entry.matches(earlier, studyId, ownerId)) {
			throw new ConflictException(KEY_REUSED_CODE, KEY_REUSED_DETAIL);
		}
		return new Recorded(line(earlier, seasons), false);
	}

	private void check(long studyId, NewLedgerEntry entry, List<SeasonPenalty> seasons) {
		if (entry.amount() == 0) {
			throw new BadRequestException(ZERO_AMOUNT_DETAIL);
		}
		if (entry.amount() < 0 && entry.memo() == null) {
			throw new BadRequestException(CORRECTION_MEMO_DETAIL);
		}
		SeasonPenalty season = seasons.stream()
			.filter(row -> row.seasonId() == entry.seasonId())
			.findFirst()
			.orElseThrow(() -> new NotFoundException(SEASON_NOT_FOUND_DETAIL));
		if (this.studyAccess.membersEver(studyId).stream().noneMatch(member -> member.userId() == entry.userId())) {
			throw new NotFoundException(LedgerQueryService.MEMBER_NOT_FOUND_DETAIL);
		}
		if (!season.started()) {
			throw new ConflictException(SEASON_NOT_STARTED_CODE, SEASON_NOT_STARTED_DETAIL);
		}
		if (!entry.type().fits(season.penaltyType())) {
			throw new ConflictException(PENALTY_TYPE_MISMATCH_CODE, PENALTY_TYPE_MISMATCH_DETAIL);
		}
	}

	private LedgerLine line(LedgerEntry entry, List<SeasonPenalty> seasons) {
		return this.ledgerLines.of(List.of(entry), seasons).getFirst();
	}

	/**
	 * 기록 결과.
	 *
	 * @param line 원장 줄
	 * @param created 이번에 새로 넣었는지. 같은 키로 이미 넣은 줄이면 거짓이다
	 */
	public record Recorded(LedgerLine line, boolean created) {

	}

}
