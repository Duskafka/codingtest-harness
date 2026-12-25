package com.duskafka.studybot.discord.command;

import java.util.Objects;

/** 명령의 답. 모두 명령을 친 사람에게만 보인다 (단계 문서 만들 것 4, S30 PR 판단 기록). 디스코드의 모양으로 바꾸는 것은 webhook 패키지가 한다. */
public sealed interface CommandReply {

	/** 글로만 된 답 (안내, 결과, 거절). */
	record Text(String content) implements CommandReply {

		public Text {
			Objects.requireNonNull(content, "content");
		}

	}

	/**
	 * 제목을 누르면 화면이 열리는 카드 하나 (디스코드의 임베드).
	 *
	 * @param title 제목
	 * @param url 제목을 누르면 열 주소
	 * @param description 본문
	 */
	record Card(String title, String url, String description) implements CommandReply {

		public Card {
			Objects.requireNonNull(title, "title");
			Objects.requireNonNull(url, "url");
			Objects.requireNonNull(description, "description");
		}

	}

}
