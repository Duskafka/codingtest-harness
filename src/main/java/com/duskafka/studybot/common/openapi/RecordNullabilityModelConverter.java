package com.duskafka.studybot.common.openapi;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.core.converter.AnnotatedType;
import io.swagger.v3.core.converter.ModelConverter;
import io.swagger.v3.core.converter.ModelConverterContext;
import io.swagger.v3.core.util.Json;
import io.swagger.v3.oas.models.media.Schema;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * API 명세에 record의 null 여부를 적는다 (S16 만들 것 1). 프론트는 이 명세로 API 타입을 만든다 (frontend.md 7장, openapi-typescript).
 *
 * <p>swagger는 jspecify {@code @Nullable}(TYPE_USE 애너테이션이라 선언에서 보이지 않음)을 읽지 못하고, 검증 애너테이션이 없는 속성을
 * 모두 선택 항목으로 적는다. 그러면 프론트 타입이 응답의 모든 필드를 있을 수도 없을 수도 있다고 본다. 그래서 record의 구성 요소마다 이렇게
 * 적는다.
 * <ul>
 * <li>{@code @Nullable}이 없으면 required다. 응답은 늘 값이 있고, 요청은 빠지면 바인딩이나 검증이 거절한다.</li>
 * <li>{@code @Nullable}이 있고 swagger가 이미 required로 적지 않았으면(요청의 {@code @NotNull}이 없으면) null을 허용하는 선택 항목이다.
 * 요청에서는 빼도 되고, 응답에서는 {@code null}로 온다.</li>
 * </ul>
 *
 * <p>명세 메타데이터만 바꾼다. 요청·응답 처리와 관계없고, 명세 엔드포인트는 운영에서 꺼져 있다 (알려진 충돌 8번). springdoc은 이 타입의
 * 빈을 모델 변환기로 쓴다.
 */
@Component
class RecordNullabilityModelConverter implements ModelConverter {

	private static final String NULL_TYPE = "null";

	private static final String SCHEMA_REF_PREFIX = "#/components/schemas/";

	@Override
	public @Nullable Schema resolve(AnnotatedType type, ModelConverterContext context, Iterator<ModelConverter> chain) {
		Schema resolved = chain.hasNext() ? chain.next().resolve(type, context, chain) : null;
		if (resolved == null || type.getType() == null) {
			return resolved;
		}
		Class<?> raw = Json.mapper().constructType(type.getType()).getRawClass();
		if (!raw.isRecord()) {
			return resolved;
		}
		Schema model = modelOf(resolved, context);
		if (model != null && model.getProperties() != null) {
			describe(raw, model);
		}
		return resolved;
	}

	/** 변환 결과가 {@code $ref}면 정의된 모델을, 아니면 그 스키마를 돌려준다. */
	private static @Nullable Schema modelOf(Schema resolved, ModelConverterContext context) {
		String ref = resolved.get$ref();
		if (ref == null) {
			return resolved;
		}
		return ref.startsWith(SCHEMA_REF_PREFIX) ? context.getDefinedModels().get(ref.substring(SCHEMA_REF_PREFIX.length()))
				: null;
	}

	private static void describe(Class<?> record, Schema model) {
		Map<String, Schema> properties = model.getProperties();
		for (RecordComponent component : record.getRecordComponents()) {
			String name = jsonName(component);
			Schema property = properties.get(name);
			if (property == null) {
				continue;
			}
			boolean required = model.getRequired() != null && model.getRequired().contains(name);
			if (!component.getAnnotatedType().isAnnotationPresent(Nullable.class)) {
				if (!required) {
					model.addRequiredItem(name);
				}
			}
			else if (!required) {
				properties.put(name, allowNull(property));
			}
		}
	}

	private static String jsonName(RecordComponent component) {
		JsonProperty renamed = component.getAnnotation(JsonProperty.class);
		if (renamed == null) {
			Class<?> declaring = component.getDeclaringRecord();
			try {
				renamed = declaring.getDeclaredField(component.getName()).getAnnotation(JsonProperty.class);
			}
			catch (NoSuchFieldException ex) {
				renamed = null;
			}
		}
		return (renamed != null && !renamed.value().isEmpty()) ? renamed.value() : component.getName();
	}

	/**
	 * null을 허용하는 속성 (OpenAPI 3.1의 JSON Schema). 다른 모델을 가리키는 속성은 {@code anyOf: [모델, null]}로 감싸고, 타입이 있는 속성은
	 * 타입에 {@code "null"}을 더한다. 열거형이면 값 목록에도 null을 더한다.
	 */
	@SuppressWarnings("unchecked")
	private static Schema allowNull(Schema property) {
		if (property.get$ref() != null) {
			Schema nullType = new Schema<>();
			nullType.addType(NULL_TYPE);
			Schema wrapped = new Schema<>();
			wrapped.anyOf(List.of(property, nullType));
			return wrapped;
		}
		if (property.getTypes() != null && !property.getTypes().contains(NULL_TYPE)) {
			property.addType(NULL_TYPE);
		}
		if (property.getEnum() != null && !property.getEnum().contains(null)) {
			List<Object> values = new ArrayList<>(property.getEnum());
			values.add(null);
			property.setEnum(values);
		}
		return property;
	}

}
