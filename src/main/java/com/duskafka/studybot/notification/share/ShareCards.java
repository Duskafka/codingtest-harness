package com.duskafka.studybot.notification.share;

import com.duskafka.studybot.common.error.BadRequestException;
import com.duskafka.studybot.common.error.ConflictException;
import com.duskafka.studybot.common.error.NotFoundException;
import com.duskafka.studybot.ledger.WeeklySettlements;
import com.duskafka.studybot.ledger.WeeklySettlements.WeeklySettlement;
import com.duskafka.studybot.notification.card.Cards;
import com.duskafka.studybot.notification.card.Cards.StatusCard;
import com.duskafka.studybot.notification.card.Cards.WeeklyCard;
import com.duskafka.studybot.notification.kakao.KakaoShareTokens;
import com.duskafka.studybot.notification.link.PublicLinks;
import com.duskafka.studybot.progress.StudyDayBoards;
import com.duskafka.studybot.progress.StudyDayBoards.StudyDayBoard;
import com.duskafka.studybot.study.SharedFineAmounts;
import com.duskafka.studybot.study.StudyAccess;
import com.duskafka.studybot.study.StudyMode;
import com.duskafka.studybot.study.StudyProfiles;
import com.duskafka.studybot.study.StudyProfiles.StudyProfile;
import java.time.LocalDate;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * 공유 카드 (S14 만들 것 6, S21 만들 것 3, api.md 4.4 {@code GET /api/studies/{id}/share-card?type=today|weekly}, 5.9). 방장이 카카오톡 공유(S16)나 '텍스트
 * 복사'로 단톡방에 보낼 내용이다.
 *
 * <ul>
 * <li>권한: 멤버. 멤버가 아니면 404다 (T19). {@code type} 검사보다 먼저 한다.</li>
 * <li>혼자 쓰기 스터디는 공유가 없어 409 {@code SOLO_STUDY_NO_SHARING}이다 (R15, 사람이 정함 2026-11-28 "둘 다 거절").</li>
 * <li>{@code type}은 {@value #TODAY}와 {@value #WEEKLY}를 받는다. 그 밖이면 400이다. {@value #WEEKLY}는 가장 최근 주간 정산이고, 아직 없으면
 * 404 {@code WEEKLY_SETTLEMENT_NOT_FOUND}다.</li>
 * <li>벌금 금액은 기본으로 빼고 방장이 켠 날만 넣는다 (5.9, {@link SharedFineAmounts}).</li>
 * <li>방장의 {@value #TODAY} 카드에는 카카오톡 공유 결과를 셀 토큰을 넣는다 (S29, {@link KakaoShareTokens}). 다른 멤버의 카드와
 * {@value #WEEKLY} 카드에는 없다.</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
public class ShareCards {

	public static final String TODAY = "today";

	public static final String WEEKLY = "weekly";

	private final StudyAccess studyAccess;

	private final StudyProfiles studyProfiles;

	private final StudyDayBoards boards;

	private final WeeklySettlements weeklySettlements;

	private final SharedFineAmounts sharedFineAmounts;

	private final PublicLinks links;

	private final KakaoShareTokens kakaoTokens;

	/** 공유 카드. */
	public ShareCard card(long studyId, long userId, @Nullable String type) {
		boolean owner = this.studyAccess.requireMember(studyId, userId).isOwner();
		StudyProfile profile = this.studyProfiles.of(studyId);
		if (profile.mode() == StudyMode.SOLO) {
			throw new ConflictException("SOLO_STUDY_NO_SHARING", "혼자 쓰기 스터디는 공유 기능이 없어요.");
		}
		if (TODAY.equals(type)) {
			return today(profile, owner);
		}
		if (WEEKLY.equals(type)) {
			return weekly(profile);
		}
		throw new BadRequestException("type은 today나 weekly만 받아요.");
	}

	private ShareCard today(StudyProfile profile, boolean owner) {
		StudyDayBoard board = this.boards.of(profile.studyId(), null);
		StatusCard card = Cards.status(profile.name(), board,
				this.sharedFineAmounts.perFailureOn(profile.studyId(), board.studyDay()), profile.zoneId(),
				this.links.today(profile.studyId()));
		return new ShareCard(TODAY, profile.studyId(), board.studyDay(), null, null, card.title(), card.summary(),
				card.notice(), card.url(), card.text(), new Counts(card.done(), card.remaining(), card.exempt()),
				owner ? this.kakaoTokens.issue(profile.studyId(), board.studyDay()) : null);
	}

	private ShareCard weekly(StudyProfile profile) {
		WeeklySettlement settlement = this.weeklySettlements.latest(profile.studyId())
			.orElseThrow(() -> new NotFoundException("WEEKLY_SETTLEMENT_NOT_FOUND", "아직 주간 정산이 없어요."));
		WeeklyCard card = Cards.weekly(profile.name(), settlement, this.sharedFineAmounts.shownNow(profile.studyId()),
				this.links.settlement(profile.studyId()));
		return new ShareCard(WEEKLY, profile.studyId(), null, settlement.periodStart(), settlement.periodEnd(),
				card.title(), card.summary(), card.notice(), card.url(), card.text(), null, null);
	}

	/**
	 * 공유 카드 하나.
	 *
	 * @param type 카드 종류 ({@value #TODAY}, {@value #WEEKLY})
	 * @param studyId 스터디 ID
	 * @param studyDay 오늘 카드가 보여 주는 스터디 일. 주간 카드면 {@code null}
	 * @param periodStart 주간 카드가 보여 주는 주의 월요일. 오늘 카드면 {@code null}
	 * @param periodEnd 주간 카드가 보여 주는 주의 일요일. 오늘 카드면 {@code null}
	 * @param title 제목
	 * @param summary 요약 한 줄
	 * @param notice 돈을 말하는 카드의 안내. 없으면 {@code null}
	 * @param url 카드가 여는 화면 (절대 주소)
	 * @param text '텍스트 복사'용
	 * @param counts 오늘 카드의 수. 주간 카드면 {@code null}
	 * @param kakaoCallbackToken 방장의 오늘 카드를 카카오톡으로 공유할 때 함께 보내는 토큰 (S29). 다른 멤버, 주간 카드, 카카오 키가
	 * 없는 서버면 {@code null}
	 */
	public record ShareCard(String type, long studyId, @Nullable LocalDate studyDay, @Nullable LocalDate periodStart,
			@Nullable LocalDate periodEnd, String title, String summary, @Nullable String notice, String url, String text,
			@Nullable Counts counts, @Nullable String kakaoCallbackToken) {

		public ShareCard {
			Objects.requireNonNull(type, "type");
			Objects.requireNonNull(title, "title");
			Objects.requireNonNull(summary, "summary");
			Objects.requireNonNull(url, "url");
			Objects.requireNonNull(text, "text");
		}

	}

	/** 오늘 카드의 완료·남음·면제 수. */
	public record Counts(int done, int remaining, int exempt) {

	}

}
