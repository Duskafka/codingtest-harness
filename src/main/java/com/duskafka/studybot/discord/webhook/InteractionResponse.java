package com.duskafka.studybot.discord.webhook;

import com.duskafka.studybot.discord.command.CommandReply;
import com.duskafka.studybot.discord.command.StudyChoice;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * 상호작용의 첫 응답 (S30, <a href="https://docs.discord.com/developers/interactions/receiving-and-responding">디스코드 문서</a>). 요청의 응답
 * 본문으로 바로 답한다 (결정 제안서 023).
 *
 * <p>명령의 답은 모두 명령을 친 사람에게만 보이고({@link #EPHEMERAL}), 아무도 멘션하지 않는다 (9.7 '디스코드 게시물').
 *
 * @param type 응답 종류
 * @param data 응답의 내용. PONG에는 없다
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
record InteractionResponse(int type, @Nullable InteractionData data) {

	private static final int PONG = 1;

	private static final int CHANNEL_MESSAGE = 4;

	private static final int AUTOCOMPLETE_RESULT = 8;

	/** 글 안의 주소에 미리보기를 붙이지 않는다 (메시지 flags). 카드에 쓰면 카드까지 숨어서 글에만 쓴다. */
	private static final int SUPPRESS_EMBEDS = 1 << 2;

	/** 명령을 친 사람에게만 보인다 (메시지 flags). 첫 응답에서만 정할 수 있다. */
	private static final int EPHEMERAL = 1 << 6;

	/** 카드 왼쪽 줄의 색. 채널에 게시하는 현황 카드(S14)와 같다. */
	private static final int CARD_COLOR = 0x3B82F6;

	static InteractionResponse pong() {
		return new InteractionResponse(PONG, null);
	}

	static InteractionResponse message(CommandReply reply) {
		InteractionData data = switch (reply) {
			case CommandReply.Text text ->
				new InteractionData(text.content(), null, EPHEMERAL | SUPPRESS_EMBEDS, AllowedMentions.NOBODY, null);
			case CommandReply.Card card -> {
				InteractionEmbed embed = new InteractionEmbed(card.title(), card.url(), card.description(), CARD_COLOR);
				yield new InteractionData(null, List.of(embed), EPHEMERAL, AllowedMentions.NOBODY, null);
			}
		};
		return new InteractionResponse(CHANNEL_MESSAGE, data);
	}

	static InteractionResponse choices(List<StudyChoice> choices) {
		return new InteractionResponse(AUTOCOMPLETE_RESULT, new InteractionData(null, null, null, null, choices));
	}

	/**
	 * 응답의 내용. 메시지면 {@code choices}가 없고, 자동완성이면 {@code choices}만 있다.
	 *
	 * @param content 글
	 * @param embeds 카드
	 * @param flags 메시지 flags
	 * @param allowedMentions 멘션을 허용할 대상
	 * @param choices 자동완성 목록 (25개까지)
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record InteractionData(@Nullable String content, @Nullable List<InteractionEmbed> embeds, @Nullable Integer flags,
			@JsonProperty("allowed_mentions") @Nullable AllowedMentions allowedMentions,
			@Nullable List<StudyChoice> choices) {
	}

	/** 카드 (디스코드의 임베드). */
	record InteractionEmbed(String title, String url, String description, int color) {
	}

	/** 멘션을 허용할 종류. 늘 비운다. */
	record AllowedMentions(List<String> parse) {

		static final AllowedMentions NOBODY = new AllowedMentions(List.of());

	}

}
