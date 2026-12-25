package com.duskafka.studybot.notification.web;

import com.duskafka.studybot.auth.LoginUser;
import com.duskafka.studybot.notification.share.ShareCards;
import com.duskafka.studybot.notification.share.ShareCards.ShareCard;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 공유 카드 API (api.md 4.4, S14 만들 것 6, S21 만들 것 3). 권한: 멤버. 응답 모양은 프론트(S16)가 쓰는 계약이라 S14·S21 PR 판단 기록에 '꼭 봐
 * 주세요'로 남긴다.
 */
@RestController
@RequiredArgsConstructor
class ShareCardController {

	private final ShareCards shareCards;

	/** {@code type}이 없거나 {@code today}·{@code weekly}가 아니면 400. 권한(404)을 먼저 본다. */
	@GetMapping("/api/studies/{studyId}/share-card")
	ShareCardResponse card(@AuthenticationPrincipal LoginUser loginUser, @PathVariable long studyId,
			@RequestParam(required = false) @Nullable String type) {
		return ShareCardResponse.from(this.shareCards.card(studyId, loginUser.userId(), type));
	}

	/**
	 * 공유 카드.
	 *
	 * @param type {@code today}나 {@code weekly}
	 * @param studyId 스터디 ID
	 * @param studyDay 오늘 스터디 일. {@code weekly}면 {@code null}
	 * @param periodStart {@code weekly}가 보여 주는 주의 월요일. {@code today}면 {@code null}
	 * @param periodEnd {@code weekly}가 보여 주는 주의 일요일. {@code today}면 {@code null}
	 * @param title 카드 제목 (예: {@code [코테 스터디] 11/20 인증 현황}, {@code [코테 스터디] 11/16~11/22 주간 정산})
	 * @param summary 요약 한 줄 (예: {@code 완료 5명 · 남음 2명 (민수, 지은) · 마감 24:00}, {@code 낼 돈 있음 2명 (민수, 지은)}). 금액은 방장이
	 * '공유 카드 벌금 금액 표시'를 켠 날만 있다
	 * @param notice 돈을 받거나 보내지 않는다는 안내. {@code weekly}와, 벌금 금액이 들어간 {@code today}에 있다. 없으면 {@code null}
	 * @param url 카드가 여는 화면의 절대 주소 (로그인한 멤버만 볼 수 있음)
	 * @param text '텍스트 복사'용: 제목, 요약, 안내(있을 때), {@code 현황 보기: 주소}나 {@code 정산 보기: 주소}
	 * @param counts {@code today}의 완료·남음·면제 수 (판정 대상이 아닌 멤버는 세지 않음). {@code weekly}면 {@code null}
	 * @param kakaoCallbackToken 카카오톡으로 공유할 때 {@code serverCallbackArgs}로 함께 보내는 서명한 토큰 (S29, 방장 공유율).
	 * 방장의 {@code today}에만 있다. 다른 멤버, {@code weekly}, 카카오 키가 없는 서버면 {@code null}
	 */
	record ShareCardResponse(String type, long studyId, @Nullable LocalDate studyDay, @Nullable LocalDate periodStart,
			@Nullable LocalDate periodEnd, String title, String summary, @Nullable String notice, String url, String text,
			ShareCards.@Nullable Counts counts, @Nullable String kakaoCallbackToken) {

		static ShareCardResponse from(ShareCard card) {
			return new ShareCardResponse(card.type(), card.studyId(), card.studyDay(), card.periodStart(), card.periodEnd(),
					card.title(), card.summary(), card.notice(), card.url(), card.text(), card.counts(),
					card.kakaoCallbackToken());
		}

	}

}
