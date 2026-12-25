package com.duskafka.studybot.discord.link;

import com.duskafka.studybot.auth.UserDirectory;
import com.duskafka.studybot.auth.UserProfile;
import com.duskafka.studybot.common.error.BadRequestException;
import com.duskafka.studybot.common.error.ConflictException;
import com.duskafka.studybot.discord.config.DiscordCommandsProperties;
import com.duskafka.studybot.notification.PublicLinks;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 디스코드 계정 연결 (S30 만들 것 3, 5.15). 웹에서 1회용 코드를 받고({@link #issueCode}) 디스코드의 {@code /연결}에 넣으면({@link #link})
 * 이어진다. 그 뒤 명령을 친 디스코드 사용자가 누구인지 {@link #userOf}로 찾는다.
 *
 * <ul>
 * <li>한 사용자는 디스코드 계정 하나에, 한 디스코드 계정은 한 사용자에게만 이어진다. 이미 이어져 있으면 저절로 바꾸지 않고 해제부터 하게 한다. 다른 사람의
 * 연결이 모르는 사이 끊기지 않게 하려는 것이다.</li>
 * <li>코드는 받은 사용자에게만 이어진다. {@value #CODE_MINUTES}분 뒤 만료되고 한 번만 쓸 수 있다. 사람마다 하나이고 새로 받으면 앞의 것은 못 쓴다.</li>
 * <li>해제하면 행을 지운다 (9.8 '디스코드 사용자 ID'). 계정 삭제 때도 지운다 ({@link DiscordAccountDeletion}).</li>
 * </ul>
 *
 * <p><b>잠금 순서:</b> 사용자 행 → 코드 행 → 연결 행. {@link #link}와 {@link #unlink}가 코드 행을 먼저 지워서, 연결하는 중에 해제하면 연결이 끝난 뒤
 * 그 연결까지 지운다.
 */
@Service
@RequiredArgsConstructor
public class DiscordLinkService {

	private static final int CODE_MINUTES = 10;

	/** 코드가 만료되기까지의 시간. */
	static final Duration CODE_LIFETIME = Duration.ofMinutes(CODE_MINUTES);

	/** 이미 디스코드 계정을 이은 사용자가 코드를 받으려 할 때의 409 {@code code}. */
	public static final String ALREADY_LINKED_CODE = "DISCORD_ALREADY_LINKED";

	/** 디스코드 명령을 쓰지 않는 서버(공개키 없음)에서 코드를 받으려 할 때의 409 {@code code}. */
	public static final String COMMANDS_DISABLED_CODE = "DISCORD_COMMANDS_DISABLED";

	private final DiscordCommandsProperties properties;

	private final DiscordLinkRepository repository;

	private final LinkCodes codes;

	private final UserDirectory userDirectory;

	private final PublicLinks links;

	private final Clock clock;

	/** 이 디스코드 사용자와 이어진 사용자. */
	@Transactional(readOnly = true)
	public Optional<Long> userOf(long discordUserId) {
		return this.repository.findUser(discordUserId);
	}

	/** 화면 10에 보여 줄 연결 상태. */
	@Transactional(readOnly = true)
	public LinkStatus statusOf(long userId) {
		return new LinkStatus(this.properties.enabled(), this.repository.findLinkedAt(userId).orElse(null));
	}

	/**
	 * 새 코드를 준다. 앞에 받은 코드는 쓸 수 없게 된다.
	 *
	 * @throws ConflictException 명령을 쓰지 않는 서버({@value #COMMANDS_DISABLED_CODE}), 이미 이은 사용자({@value #ALREADY_LINKED_CODE})
	 */
	@Transactional
	public IssuedCode issueCode(long userId) {
		if (!this.properties.enabled()) {
			throw new ConflictException(COMMANDS_DISABLED_CODE, "지금은 디스코드 명령을 쓸 수 없어요.");
		}
		this.userDirectory.requireActive(userId);
		if (this.repository.findLinkedAt(userId).isPresent()) {
			throw new ConflictException(ALREADY_LINKED_CODE, "이미 디스코드 계정을 연결했어요. 바꾸려면 먼저 해제해 주세요.");
		}
		String code = this.codes.newCode();
		Instant expiresAt = this.clock.instant().plus(CODE_LIFETIME);
		this.repository.replaceCode(userId, this.codes.hashOf(code).orElseThrow(), expiresAt);
		return new IssuedCode(code, expiresAt);
	}

	/**
	 * 코드를 받은 사용자에게 이 디스코드 계정을 잇는다. 부르는 쪽 트랜잭션 안에서 부르고, 거절(예외)이면 그 트랜잭션을 되돌려야 한다. 그래야 거절된 코드가 그대로
	 * 남아 다시 쓸 수 있다. 코드가 왜 맞지 않는지(없음, 만료, 이미 씀)는 나누어 알리지 않는다.
	 *
	 * @param typedCode 사람이 디스코드에 친 글자
	 * @return 이어진 사용자
	 * @throws BadRequestException 쓸 수 없는 코드
	 * @throws ConflictException 이 디스코드 계정이나 코드를 받은 사용자가 이미 이어져 있음
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public UserProfile link(long discordUserId, String typedCode) {
		Instant now = this.clock.instant();
		byte[] codeHash = this.codes.hashOf(typedCode).orElseThrow(this::invalidCode);
		long userId = this.repository.findCodeOwner(codeHash, now).orElseThrow(this::invalidCode);
		// 사용자 행을 먼저 잡는다. 그사이 계정을 삭제했거나 다른 사람이 같은 코드를 먼저 썼으면 여기서 거절된다
		if (!this.userDirectory.holdActive(userId) || !this.repository.useCode(userId, codeHash, now)) {
			throw invalidCode();
		}
		if (!this.repository.insertLink(userId, discordUserId, now)) {
			throw new ConflictException("이 디스코드 계정이나 코드를 받은 계정이 이미 연결돼 있어요. 바꾸려면 웹에서 먼저 해제해 주세요: "
					+ this.links.notificationSettings());
		}
		return this.userDirectory.profilesOf(List.of(userId)).getFirst();
	}

	/** 연결을 해제한다. 아직 쓰지 않은 코드도 지운다. 이은 적이 없어도 성공이다. */
	@Transactional
	public void unlink(long userId) {
		this.repository.deleteCode(userId);
		this.repository.deleteLink(userId);
	}

	private BadRequestException invalidCode() {
		return new BadRequestException(
				"코드가 맞지 않거나 만료됐어요. 웹에서 새 코드를 받아 주세요: " + this.links.notificationSettings());
	}

	/**
	 * 연결 상태.
	 *
	 * @param available 디스코드 명령을 쓰는 서버인지
	 * @param linkedAt 이은 시각. 잇지 않았으면 {@code null}
	 */
	public record LinkStatus(boolean available, @Nullable Instant linkedAt) {
	}

	/**
	 * 받은 코드. 한 번만 보여 준다. 로그에 남지 않게 {@link #toString}에는 코드가 없다.
	 *
	 * @param code 보여 줄 코드 ({@code ABCD-2345})
	 * @param expiresAt 만료 시각
	 */
	public record IssuedCode(String code, Instant expiresAt) {

		public IssuedCode {
			Objects.requireNonNull(code, "code");
			Objects.requireNonNull(expiresAt, "expiresAt");
		}

		@Override
		public String toString() {
			return "IssuedCode[expiresAt=" + this.expiresAt + "]";
		}

	}

}
