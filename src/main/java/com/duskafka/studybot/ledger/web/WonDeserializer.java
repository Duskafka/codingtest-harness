package com.duskafka.studybot.ledger.web;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.deser.std.StdDeserializer;

/**
 * 원 단위 정수만 받는다 (5.11 '금액은 원 단위 정수', S20 수용 기준 '정수가 아니면 400'). Jackson의 기본 변환은 {@code 1000.5}의 소수점 아래를
 * 버리고 {@code "1000"} 같은 문자열도 정수로 바꿔서, 돈의 기록에 쓰지 않는다.
 */
class WonDeserializer extends StdDeserializer<Integer> {

	WonDeserializer() {
		super(Integer.class);
	}

	@Override
	public Integer deserialize(JsonParser parser, DeserializationContext context) {
		if (parser.currentToken() != JsonToken.VALUE_NUMBER_INT) {
			return context.reportInputMismatch(this, "금액은 원 단위 정수여야 해요");
		}
		return parser.getIntValue();
	}

}
