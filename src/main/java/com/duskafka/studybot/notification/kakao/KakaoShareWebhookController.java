package com.duskafka.studybot.notification.kakao;

import com.duskafka.studybot.common.error.BadRequestException;
import com.duskafka.studybot.common.error.NotFoundException;
import com.duskafka.studybot.common.error.UnauthorizedException;
import com.duskafka.studybot.common.inbox.InboxIntake;
import com.duskafka.studybot.common.inbox.InboxIntake.Receipt;
import com.duskafka.studybot.common.inbox.WebhookBodyReader;
import com.duskafka.studybot.common.inbox.WebhookBodyTooLargeException;
import com.duskafka.studybot.common.inbox.WebhookSource;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 카카오톡 공유 결과 웹훅 {@code POST /webhooks/kakao-share} (S29 만들 것 1, 5.9 '공유 결과 웹훅', api.md 4.4, 결정 제안서 022). 방장이 공유 카드를
 * 카카오톡으로 보내면 카카오가 알려 준다 (<a href="https://developers.kakao.com/docs/ko/kakaotalk-share/callback">카카오 문서</a>).
 *
 * <p>카카오는 본문에 서명하지 않는다. 헤더 {@code Authorization: KakaoAK (대표 어드민 키)}가 확인할 수 있는 전부라 본문을 읽기 전에 키부터 본다.
 * 카카오가 3초 안에 답을 바라서 수신함에 남기기만 하고, 세는 일은 수신함 워커가 한다 ({@link KakaoShareHandler}).
 *
 * <table>
 * <caption>응답 (위에서부터 먼저 맞는 줄)</caption>
 * <tr><th>상황</th><th>응답</th></tr>
 * <tr><td>서버에 키가 없음</td><td>404</td></tr>
 * <tr><td>헤더가 없거나 키가 다름</td><td>401</td></tr>
 * <tr><td>본문이 한도보다 큼</td><td>413</td></tr>
 * <tr><td>본문이 JSON 객체가 아님, 전달 ID가 없거나 너무 김</td><td>400</td></tr>
 * <tr><td>토큰이 없거나 맞지 않음, '나와의 채팅'에 보냄</td><td>204 (남기지 않음)</td></tr>
 * <tr><td>처음 받은 전달</td><td>202</td></tr>
 * <tr><td>이미 받은 전달</td><td>200</td></tr>
 * <tr><td>수신함에 저장하지 못함</td><td>503</td></tr>
 * </table>
 *
 * <p>본문에는 채팅방 종류와 채팅방 해시도 온다. 둘 다 저장하지 않는다. 받은 키, 토큰, 채팅방 해시는 로그와 응답에도 적지 않는다 (9.7, 9.8).
 */
@Slf4j
@RestController
@RequiredArgsConstructor
class KakaoShareWebhookController {

	/** 카카오가 웹훅마다 붙이는 ID. 수신함의 전달 ID로 쓴다. */
	private static final String DELIVERY_HEADER = "X-Kakao-Resource-ID";

	/** 콜백 인자의 이름. 화면이 보내는 이름({@code frontend/src/share/kakao.ts})과 같아야 한다. */
	private static final String TOKEN_ARGUMENT = "token";

	/** 수신함의 이벤트 이름. 카카오톡 공유 웹훅은 한 종류뿐이다. */
	private static final String EVENT_TYPE = "kakao-share";

	private static final String AUTHORIZATION_PREFIX = "KakaoAK ";

	/** 본문 한도. 토큰과 채팅방 종류·해시뿐이라 1KB도 되지 않는다. */
	private static final int MAX_BODY_BYTES = 16 * 1024;

	private static final int MAX_DELIVERY_ID_LENGTH = 200;

	/** 채팅방 종류({@code CHAT_TYPE}) 가운데 '나와의 채팅'. */
	private static final String MEMO_CHAT = "MemoChat";

	private final KakaoShareProperties properties;

	private final KakaoShareTokens tokens;

	private final InboxIntake inbox;

	private final JsonMapper jsonMapper;

	@PostMapping("/webhooks/kakao-share")
	ResponseEntity<Void> receiveShareResult(HttpServletRequest request,
			@RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) @Nullable String authorization,
			@RequestHeader(name = DELIVERY_HEADER, required = false) @Nullable String deliveryId) throws IOException {
		requireAdminKey(authorization);
		JsonNode body = readObject(request);
		if (deliveryId == null || deliveryId.isBlank() || deliveryId.length() > MAX_DELIVERY_ID_LENGTH) {
			throw badRequest(request, DELIVERY_HEADER + " 헤더가 없거나 너무 길어요");
		}
		if (MEMO_CHAT.equals(body.path("CHAT_TYPE").asString(""))) {
			return ignored(deliveryId, "나와의 채팅에 보냈어요");
		}
		Optional<SharedDay> shared = this.tokens.verify(body.path(TOKEN_ARGUMENT).asString(""));
		if (shared.isEmpty()) {
			return ignored(deliveryId, "토큰이 없거나 맞지 않아요");
		}
		Receipt receipt = this.inbox.receive(WebhookSource.KAKAO, deliveryId, EVENT_TYPE,
				this.jsonMapper.writeValueAsString(shared.get()));
		return receipt == Receipt.DUPLICATE ? ResponseEntity.ok().build() : ResponseEntity.accepted().build();
	}

	/** 카카오가 보낸 요청인지 본다. 받은 헤더 값은 로그에 남기지 않는다. */
	private void requireAdminKey(@Nullable String authorization) {
		if (!this.properties.enabled()) {
			throw new NotFoundException("카카오톡 공유 결과를 받지 않는 서버예요.");
		}
		byte[] expected = (AUTHORIZATION_PREFIX + this.properties.primaryAdminKey()).getBytes(StandardCharsets.UTF_8);
		if (authorization == null || !MessageDigest.isEqual(expected, authorization.getBytes(StandardCharsets.UTF_8))) {
			log.warn("카카오톡 공유 결과 웹훅을 401로 거절했어요. 어드민 키가 없거나 맞지 않아요");
			throw new UnauthorizedException("웹훅의 키가 없거나 맞지 않아요");
		}
	}

	private JsonNode readObject(HttpServletRequest request) throws IOException {
		try {
			JsonNode json = this.jsonMapper.readTree(readBody(request));
			if (json != null && json.isObject()) {
				return json;
			}
		}
		catch (JacksonException ex) {
			// 아래에서 400으로 답한다. 예외의 글에 본문이 섞여 있을 수 있어 원인으로도 넘기지 않는다
		}
		throw badRequest(request, "본문이 JSON 객체가 아니에요");
	}

	private static byte[] readBody(HttpServletRequest request) throws IOException {
		try {
			return WebhookBodyReader.read(request.getInputStream(), request.getContentLengthLong(), MAX_BODY_BYTES);
		}
		catch (WebhookBodyTooLargeException ex) {
			log.warn("카카오톡 공유 결과 웹훅을 413으로 거절했어요. 본문이 {}바이트를 넘어요", MAX_BODY_BYTES);
			throw ex;
		}
	}

	/** 키가 맞는데 모양이 틀렸으면 카카오의 요청이 문서와 다른 것일 수 있다. 운영자가 알 수 있게 까닭만 로그에 남긴다. 본문은 적지 않는다. */
	private static BadRequestException badRequest(HttpServletRequest request, String reason) {
		log.warn("카카오톡 공유 결과 웹훅을 400으로 거절했어요. {}: contentType={}", reason, request.getContentType());
		return new BadRequestException(reason);
	}

	/** 세지 않는 공유. 다시 보내도 달라지지 않으니 2XX로 답한다. */
	private static ResponseEntity<Void> ignored(String deliveryId, String reason) {
		log.info("카카오톡 공유 결과를 세지 않아요. {}: delivery={}", reason, deliveryId);
		return ResponseEntity.noContent().build();
	}

}
