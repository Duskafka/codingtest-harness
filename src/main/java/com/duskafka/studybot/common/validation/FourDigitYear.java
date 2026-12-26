package com.duskafka.studybot.common.validation;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.time.temporal.ChronoField;
import java.time.temporal.TemporalAccessor;

/**
 * 1~9999년의 날짜만 받는다. Java의 날짜는 약 ±10억 년까지 되지만 PostgreSQL은 그만큼 저장하지 못해서, 막지 않으면 쿼리에서 500이 된다. null은
 * 통과한다.
 */
@Documented
@Constraint(validatedBy = FourDigitYear.Validator.class)
@Target({ ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT, ElementType.METHOD })
@Retention(RetentionPolicy.RUNTIME)
public @interface FourDigitYear {

	String message() default "날짜는 1년부터 9999년까지만 쓸 수 있어요";

	Class<?>[] groups() default {};

	Class<? extends Payload>[] payload() default {};

	class Validator implements ConstraintValidator<FourDigitYear, TemporalAccessor> {

		@Override
		public boolean isValid(TemporalAccessor value, ConstraintValidatorContext context) {
			if (value == null) {
				return true;
			}
			int year = value.get(ChronoField.YEAR);
			return year >= 1 && year <= 9999;
		}

	}

}
