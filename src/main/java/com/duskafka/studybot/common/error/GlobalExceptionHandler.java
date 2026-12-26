package com.duskafka.studybot.common.error;

import java.lang.annotation.Annotation;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.apache.tomcat.util.http.InvalidParameterException;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.MessageSource;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.context.support.DefaultMessageSourceResolvable;
import org.springframework.core.MethodParameter;
import org.springframework.core.annotation.MergedAnnotation;
import org.springframework.core.annotation.MergedAnnotations;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.web.firewall.RequestRejectedException;
import org.springframework.util.InvalidMimeTypeException;
import org.springframework.util.StringUtils;
import org.springframework.validation.FieldError;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.MatrixVariable;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * 모든 오류 응답을 RFC 9457 {@code application/problem+json}({@link ProblemDetail})으로 통일한다
 * (docs/spec/api.md 4.4, security.md 9.7).
 *
 * <ul>
 * <li>Spring MVC 예외(없는 경로 404, 형식 오류 400, 405 등)와 {@link org.springframework.web.ErrorResponseException}
 * (이 패키지의 {@link NotFoundException} 등)은 {@link ResponseEntityExceptionHandler}가 처리한다.</li>
 * <li>검증 실패(400)에는 {@code errors: [{field, message}]}를 더한다. 컨트롤러 반환값 검증 실패는 요청 오류가 아니라서
 * 처리하지 못한 예외와 같이 500으로 답한다.</li>
 * <li>해석할 수 없는 요청(깨진 파라미터·헤더)은 400으로 답한다. 로그에 남기지 않는다.</li>
 * <li>처리하지 못한 예외는 500으로 바꾸고, 응답에는 상태와 제목만 담는다. 예외 이름·메시지·스택은 서버 로그에만 남긴다.</li>
 * </ul>
 */
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

	private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

	/** 검증 실패 항목 목록을 담는 ProblemDetail 확장 속성 이름. */
	static final String ERRORS_PROPERTY = "errors";

	/** 바인딩 실패에 맞는 메시지가 없을 때 쓰는 문장. 검증 메시지 언어는 아직 정하지 않았다 (PR 열린 질문). */
	static final String INVALID_VALUE_MESSAGE = "Invalid value";

	/** 값이 비밀인 경로 변수의 이름. 초대 토큰({@code /api/invitations/{token}})이 이 이름이다. */
	private static final String SECRET_PATH_VARIABLE = "token";

	/** 요청에서 값을 읽는 이름을 정하는 애너테이션. 모두 {@code name}과 {@code value}가 서로 별칭이다. */
	private static final List<Class<? extends Annotation>> REQUEST_BINDING_ANNOTATIONS = List.of(RequestParam.class,
			PathVariable.class, RequestHeader.class, CookieValue.class, MatrixVariable.class, RequestPart.class);

	@Override
	protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
			HttpHeaders headers, HttpStatusCode status, WebRequest request) {
		Locale locale = request.getLocale();
		List<InvalidField> errors = new ArrayList<>();
		ex.getBindingResult()
			.getFieldErrors()
			.forEach(error -> errors.add(new InvalidField(error.getField(), resolveFieldError(error, locale))));
		ex.getBindingResult()
			.getGlobalErrors()
			.forEach(error -> errors.add(new InvalidField(null, resolve(error, locale))));
		ProblemDetail body = ex.getBody();
		body.setProperty(ERRORS_PROPERTY, errors);
		return handleExceptionInternal(ex, body, headers, status, request);
	}

	@Override
	protected ResponseEntity<Object> handleHandlerMethodValidationException(HandlerMethodValidationException ex,
			HttpHeaders headers, HttpStatusCode status, WebRequest request) {
		if (ex.isForReturnValue()) {
			// 반환값 검증 실패는 서버 쪽 버그다. 검증 내용은 로그에만 남기고 응답에는 싣지 않는다 (security.md 9.7).
			return handleUnexpected(ex, request);
		}
		Locale locale = request.getLocale();
		List<InvalidField> errors = new ArrayList<>();
		for (ParameterValidationResult result : ex.getParameterValidationResults()) {
			if (result instanceof ParameterErrors parameterErrors) {
				for (FieldError error : parameterErrors.getFieldErrors()) {
					errors.add(new InvalidField(error.getField(), resolveFieldError(error, locale)));
				}
				// 객체 전체 오류는 특정 필드가 아니다. handleMethodArgumentNotValid와 같이 field를 비운다.
				parameterErrors.getGlobalErrors()
					.forEach(error -> errors.add(new InvalidField(null, resolve(error, locale))));
			}
			else {
				for (MessageSourceResolvable error : result.getResolvableErrors()) {
					errors.add(new InvalidField(parameterName(result), resolve(error, locale)));
				}
			}
		}
		ex.getCrossParameterValidationResults()
			.forEach(error -> errors.add(new InvalidField(null, resolve(error, locale))));
		ProblemDetail body = ex.getBody();
		body.setProperty(ERRORS_PROPERTY, errors);
		return handleExceptionInternal(ex, body, headers, status, request);
	}

	/**
	 * 해석할 수 없는 요청: 깨졌거나 너무 많은 파라미터(Tomcat), 제어 문자가 든 헤더(Spring Security의 방화벽), 읽을 수 없는 Accept(Actuator).
	 * 컨트롤러나 Actuator가 값을 읽을 때 나는 예외라 {@link ResponseEntityExceptionHandler}가 다루지 않는다. 서버 오류가 아니니 400으로
	 * 답하고 로그에 남기지 않는다.
	 */
	@ExceptionHandler({ InvalidParameterException.class, RequestRejectedException.class, InvalidMimeTypeException.class })
	ResponseEntity<Object> handleMalformedRequest(Exception ex, WebRequest request) {
		ProblemDetail body = ProblemDetail.forStatus(HttpStatus.BAD_REQUEST);
		return handleExceptionInternal(ex, body, new HttpHeaders(), HttpStatus.BAD_REQUEST, request);
	}

	/** 처리하지 못한 예외. 응답에 내부 정보를 싣지 않는다 (security.md 9.7). */
	@ExceptionHandler(Exception.class)
	ResponseEntity<Object> handleUnexpected(Exception ex, WebRequest request) {
		log.error("처리하지 못한 예외: {}", pathForLog(request), ex);
		ProblemDetail body = ProblemDetail.forStatus(HttpStatus.INTERNAL_SERVER_ERROR);
		return handleExceptionInternal(ex, body, new HttpHeaders(), HttpStatus.INTERNAL_SERVER_ERROR, request);
	}

	/**
	 * 로그에 적을 요청 주소. 초대 토큰은 가입 권한이라 로그에 남기지 않는다 (infra.md 9.6 "로그에는 비밀을 넣지 않아요"). 토큰이 든 주소는
	 * 값 대신 매핑에 적은 모양({@code /api/invitations/{token}})을 적는다.
	 */
	private static String pathForLog(WebRequest request) {
		if (request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE,
				RequestAttributes.SCOPE_REQUEST) instanceof Map<?, ?> variables
				&& variables.containsKey(SECRET_PATH_VARIABLE)) {
			return "uri=" + request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE,
					RequestAttributes.SCOPE_REQUEST);
		}
		return request.getDescription(false);
	}

	/**
	 * 바인딩 실패(타입 변환 실패 등)의 기본 메시지에는 Java 타입 이름과 변환 예외 메시지가 들어 있다
	 * (예: "Failed to convert value of type 'java.lang.String' to required type 'int'; For input string: ...").
	 * 그래서 오류 코드({@code typeMismatch} 등)로 메시지를 찾고, 없으면 일반 문장을 쓴다.
	 */
	private String resolveFieldError(FieldError error, Locale locale) {
		if (!error.isBindingFailure()) {
			return resolve(error, locale);
		}
		return resolve(new DefaultMessageSourceResolvable(error.getCodes(), INVALID_VALUE_MESSAGE), locale);
	}

	private String resolve(MessageSourceResolvable error, Locale locale) {
		MessageSource messageSource = getMessageSource();
		if (messageSource != null) {
			return messageSource.getMessage(error, locale);
		}
		String message = error.getDefaultMessage();
		return message != null ? message : "";
	}

	/**
	 * 클라이언트가 보낸 이름. 바인딩 애너테이션에 적은 이름(예: {@code @RequestParam("page_size")})이 있으면 그걸 쓰고,
	 * 없으면 Java 파라미터 이름, 그것도 없으면 {@code argN}을 쓴다.
	 */
	private static String parameterName(ParameterValidationResult result) {
		MethodParameter parameter = result.getMethodParameter();
		String name = requestName(parameter);
		if (name == null) {
			name = parameter.getParameterName();
		}
		String base = name != null ? name : "arg" + parameter.getParameterIndex();
		if (result.getContainerIndex() != null) {
			return base + "[" + result.getContainerIndex() + "]";
		}
		if (result.getContainerKey() != null) {
			return base + "[" + result.getContainerKey() + "]";
		}
		return base;
	}

	private static @Nullable String requestName(MethodParameter parameter) {
		MergedAnnotations annotations = MergedAnnotations.from(parameter.getParameterAnnotations());
		for (Class<? extends Annotation> type : REQUEST_BINDING_ANNOTATIONS) {
			MergedAnnotation<? extends Annotation> annotation = annotations.get(type);
			if (annotation.isPresent()) {
				String name = annotation.getString("name");
				return StringUtils.hasText(name) ? name : null;
			}
		}
		return null;
	}

	/**
	 * 검증 실패 항목 하나.
	 * @param field 틀린 필드나 요청 파라미터 이름. 객체 전체나 여러 파라미터에 걸친 오류면 {@code null}
	 * @param message 틀린 이유
	 */
	public record InvalidField(@Nullable String field, String message) {
	}

}
