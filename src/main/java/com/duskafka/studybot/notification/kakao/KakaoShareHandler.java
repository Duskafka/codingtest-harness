package com.duskafka.studybot.notification.kakao;

import com.duskafka.studybot.common.inbox.HandlingResult;
import com.duskafka.studybot.common.inbox.InboxDelivery;
import com.duskafka.studybot.common.inbox.InboxHandler;
import com.duskafka.studybot.common.inbox.WebhookSource;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * 수신함의 카카오톡 공유 결과를 '공유한 날'로 남긴다 ({@code kakao_share_days}, S29 만들 것 3, 결정 제안서 022). 방장 공유율(10.1)의 분자가
 * 된다.
 *
 * <p>스터디와 날마다 한 행이다. 같은 날 몇 번, 몇 곳에 공유했든, 카카오가 같은 결과를 다른 전달 ID로 다시 보냈든 하루로 센다. 서버에 키가
 * 없어도 둔다. 키를 빼기 전에 받은 행을 마저 처리한다.
 */
@Component
@RequiredArgsConstructor
class KakaoShareHandler implements InboxHandler {

	private final JdbcClient jdbc;

	private final JsonMapper jsonMapper;

	@Override
	public WebhookSource source() {
		return WebhookSource.KAKAO;
	}

	@Override
	public HandlingResult handle(InboxDelivery delivery) {
		SharedDay shared = this.jsonMapper.treeToValue(delivery.payload(), SharedDay.class);
		this.jdbc.sql("""
				insert into studybot.kakao_share_days (study_id, study_day) values (:studyId, :studyDay)
				on conflict (study_id, study_day) do nothing
				""").param("studyId", shared.studyId()).param("studyDay", shared.studyDay()).update();
		return HandlingResult.PROCESSED;
	}

}
