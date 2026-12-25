package com.duskafka.studybot.notification;

import com.duskafka.studybot.notification.link.PublicLinkProperties;
import java.net.URI;
import java.time.LocalDate;
import java.util.Locale;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 화면 경로를 운영 도메인의 절대 주소로 바꾼다 (S14). 카카오톡 공유·텍스트 복사·디스코드 임베드는 앱 밖에서 열리니 절대 주소가 필요하다 (5.9 '카드
 * 예시' {@code https://(도메인)/studies/12/today}). 화면 경로는 S16이 정하기 전이라 웹 푸시 payload(S13)와 같은 모양으로 둔다. 디스코드 명령의
 * 답(S30)도 discord 모듈에서 쓴다 (discord → notification, architecture.md 4.2).
 *
 * <p>기동할 때 주소를 검사한다: https, 사용자 정보·쿼리·조각 없음, 경로는 비었거나 {@code /}. 틀리면 앱이 뜨지 않는다.
 */
@Component
@EnableConfigurationProperties(PublicLinkProperties.class)
public class PublicLinks {

	private final String origin;

	PublicLinks(PublicLinkProperties properties) {
		this.origin = originOf(properties.publicBaseUrl());
	}

	static String originOf(URI uri) {
		if (uri == null || !uri.isAbsolute() || !"https".equals(uri.getScheme().toLowerCase(Locale.ROOT))
				|| uri.getHost() == null || uri.getRawUserInfo() != null || uri.getRawQuery() != null
				|| uri.getRawFragment() != null || (uri.getRawPath() != null && !uri.getRawPath().isEmpty()
						&& !"/".equals(uri.getRawPath()))) {
			throw new IllegalStateException(
					"studybot.app.public-base-url은 경로 없는 https 주소여야 해요 (예: https://studybot.example)");
		}
		return "https://" + uri.getRawAuthority().toLowerCase(Locale.ROOT);
	}

	/** 오늘 현황 화면. */
	public String today(long studyId) {
		return this.origin + todayPath(studyId);
	}

	/** 특정 날 상세 화면. */
	public String day(long studyId, LocalDate studyDay) {
		return this.origin + dayPath(studyId, studyDay);
	}

	/** 정산 화면 (S21 주간 정산 카드). */
	public String settlement(long studyId) {
		return this.origin + settlementPath(studyId);
	}

	/** 화면 14의 그 기수 요약 (S27 디스코드 게시). */
	public String season(long studyId, int seq) {
		return this.origin + seasonPath(studyId, seq);
	}

	/** 화면 10 알림 설정. 디스코드 계정을 잇는 코드를 여기서 받는다 (S30). */
	public String notificationSettings() {
		return this.origin + "/notifications";
	}

	/** 오늘 현황 화면 경로 (같은 출처, 웹 푸시 payload). */
	public static String todayPath(long studyId) {
		return "/studies/" + studyId + "/today";
	}

	/** 특정 날 상세 화면 경로 (같은 출처, 웹 푸시 payload). */
	public static String dayPath(long studyId, LocalDate studyDay) {
		return "/studies/" + studyId + "/days/" + studyDay;
	}

	/** 정산 화면 경로 (같은 출처, 웹 푸시 payload). */
	public static String settlementPath(long studyId) {
		return "/studies/" + studyId + "/settlement";
	}

	/** 이의함 화면 경로 (같은 출처, 웹 푸시 payload, S22). */
	public static String appealsPath(long studyId) {
		return "/studies/" + studyId + "/appeals";
	}

	/** 화면 14 경로: 이어가기와 가장 최근 기수 요약 (같은 출처, 웹 푸시 payload, S27). */
	public static String seasonPath(long studyId) {
		return "/studies/" + studyId + "/season";
	}

	/** 화면 14의 그 기수 요약 경로 (같은 출처, 웹 푸시 payload, S27). */
	public static String seasonPath(long studyId, int seq) {
		return seasonPath(studyId) + "?seq=" + seq;
	}

	/** 스터디 설정 화면 경로 (같은 출처, 웹 푸시 payload). */
	public static String settingsPath(long studyId) {
		return "/studies/" + studyId + "/settings";
	}

}
