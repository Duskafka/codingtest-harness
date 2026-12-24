package com.duskafka.studybot.study.persistence;

import com.duskafka.studybot.study.StudyMode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Objects;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** 스터디 (data-model.md 4.3 {@code studies}). 시간대는 만들 때 정하고 바꾸지 않는다 (5.1). */
@Entity
@Table(name = "studies")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Study {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "name", nullable = false)
	private String name;

	@Enumerated(EnumType.STRING)
	@Column(name = "mode", nullable = false)
	private StudyMode mode;

	@Column(name = "owner_id", nullable = false)
	private Long ownerId;

	/** 스터디 시간대 ID (예: {@code Asia/Seoul}). {@link #zoneId()}로 읽는다. */
	@Getter(AccessLevel.NONE)
	@Column(name = "timezone", nullable = false)
	private String timezone;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false)
	private StudyStatus status;

	/** 판정 배치의 진행 지점 (S12, 5.10). */
	@Column(name = "last_judged_day")
	private @Nullable LocalDate lastJudgedDay;

	/** 알림 생성의 진행 지점 (S13, 5.8). */
	@Column(name = "last_reminded_day")
	private @Nullable LocalDate lastRemindedDay;

	/**
	 * 닫히는 날 (S23, V19). 방장이 닫기를 예약한 스터디 일이고, 판정 배치가 이날을 판정한 뒤 {@link StudyStatus#CLOSED}로 바꾼다 (R14).
	 * 예약하지 않았으면 비어 있다. {@code CLOSED}인데 비어 있으면 계정 삭제로 닫힌 스터디다 (5.16).
	 */
	@Column(name = "closing_day")
	private @Nullable LocalDate closingDay;

	@Column(name = "created_at", nullable = false)
	private Instant createdAt;

	public Study(String name, StudyMode mode, long ownerId, ZoneId zoneId, Instant createdAt) {
		this.name = Objects.requireNonNull(name, "name");
		this.mode = Objects.requireNonNull(mode, "mode");
		this.ownerId = ownerId;
		this.timezone = Objects.requireNonNull(zoneId, "zoneId").getId();
		this.status = StudyStatus.ACTIVE;
		this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
	}

	public ZoneId zoneId() {
		return ZoneId.of(this.timezone);
	}

	public void rename(String newName) {
		this.name = Objects.requireNonNull(newName, "newName");
	}

	/**
	 * 스터디를 바로 닫는다. 계정 삭제로 마지막 활성 멤버가 나갈 때만 부른다 (5.16, R14). 닫힌 스터디는 판정 배치·마감 전 알림·초대 수락에서
	 * 빠진다. 닫기를 예약해 둔 스터디면 예약을 지운다: 남은 날을 판정하지 않으니 예약으로 닫힌 것이 아니다. 이미 예약으로 닫힌 스터디면 그대로 둬서
	 * 기수 정산 확정이 이어진다 (S23).
	 */
	public void closeNow() {
		if (this.status == StudyStatus.CLOSED) {
			return;
		}
		this.status = StudyStatus.CLOSED;
		this.closingDay = null;
	}

	/** 닫기를 예약한다. 판정 배치가 이날을 판정한 뒤 닫는다 (R14, S23). 기수 행도 함께 고쳐야 한다 ({@link Season#endOn}). */
	public void scheduleClosing(LocalDate day) {
		this.closingDay = Objects.requireNonNull(day, "day");
	}

	/** 닫기 예약을 취소한다. */
	public void cancelClosing() {
		this.closingDay = null;
	}

	/**
	 * 이날 이 스터디가 끝났는지: {@code CLOSED}이거나 닫히는 날이 지났다. 닫히는 날이 끝난 뒤 판정 배치가 돌 때까지는 {@code ACTIVE}지만 새 풀이도
	 * 변경도 받지 않으니 닫힌 것과 같게 본다 (S23).
	 *
	 * @param today 규칙 버전을 반영해 센 오늘(스터디 일)
	 */
	public boolean isOverOn(LocalDate today) {
		return this.status == StudyStatus.CLOSED || (this.closingDay != null && today.isAfter(this.closingDay));
	}

	/**
	 * 이번 기수 다음에 기수가 더 있는지. 닫기를 예약했거나 닫힌 스터디는 이번 기수가 마지막이다 (R13, R14). 다음 기수 행은 판정 배치가 만들어서 늦을 수
	 * 있으니 행이 있는지로 보지 않는다 (S27).
	 */
	public boolean hasNextSeason() {
		return this.status == StudyStatus.ACTIVE && this.closingDay == null;
	}

	/** 이날 끝난 기수 다음에 기수가 있었는지. 이날이 닫히는 날이면 그 기수가 마지막이다 (R14, 이어가기율, S27). */
	public boolean hadSeasonAfter(LocalDate seasonEndDay) {
		return this.closingDay == null || this.closingDay.isAfter(seasonEndDay);
	}

	/** 방장을 바꾼다. 멤버십의 역할도 함께 바꿔야 한다 ({@link Membership#promoteToOwner()}). */
	public void changeOwner(long newOwnerId) {
		this.ownerId = newOwnerId;
	}

}
