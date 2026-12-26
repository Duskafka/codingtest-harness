package com.duskafka.studybot.discord.command;

import com.duskafka.studybot.common.error.BadRequestException;
import com.duskafka.studybot.common.error.NotFoundException;
import com.duskafka.studybot.progress.MyStudies;
import com.duskafka.studybot.progress.MyStudies.MyStudy;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * {@code /현황}과 {@code /면제}가 어느 스터디에 하는 명령인지 고른다 (5.15 '명령 인자로 내 스터디 중 하나를 골라요').
 *
 * <ul>
 * <li>스터디 칸에 글자를 치면 내 스터디만 이름으로 보인다. 고르면 칸에 스터디 ID가 들어간다.</li>
 * <li>칸을 비우면 하는 스터디가 하나일 때 그것이다. 여럿이면 고르라고 한다. 닫힌 스터디는 하는 스터디가 하나도 없을 때만 센다 (사람이 정함 2026-12-25, PR #149
 * 열린 질문 2 "빼고 세기").</li>
 * <li>ID는 사용자가 직접 칠 수도 있다. 내 스터디가 아니면 없는 스터디와 같은 말로 거절한다 (T19). 이름을 쳤으면 비슷한 것을 짐작하지 않고 목록에서 고르라고
 * 한다. 면제권을 엉뚱한 스터디에 쓰지 않기 위해서다.</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
class StudyPicker {

	/** 스터디를 고르는 칸의 이름. */
	static final String OPTION = "스터디";

	/** 디스코드가 자동완성에 받는 가장 많은 줄 수. */
	private static final int MAX_CHOICES = 25;

	/** 디스코드가 자동완성 이름에 받는 가장 긴 길이. */
	private static final int MAX_CHOICE_NAME = 100;

	private static final Pattern STUDY_ID = Pattern.compile("[0-9]{1,18}");

	private final MyStudies myStudies;

	private final LinkedUsers linkedUsers;

	/** 명령을 할 스터디. 고를 수 없으면 4xx 예외이고 그 {@code detail}이 답이 된다. */
	MyStudy choose(long userId, SlashCommand command) {
		List<MyStudy> mine = this.myStudies.of(userId);
		String chosen = command.option(OPTION);
		if (!chosen.isEmpty()) {
			return chosen(mine, chosen);
		}
		if (mine.isEmpty()) {
			throw new BadRequestException("참여 중인 스터디가 없어요. 웹에서 스터디를 만들거나 초대 링크로 들어가 주세요.");
		}
		List<MyStudy> open = mine.stream().filter(study -> !study.closed()).toList();
		List<MyStudy> counted = open.isEmpty() ? mine : open;
		if (counted.size() > 1) {
			throw new BadRequestException("내 스터디가 여럿이에요. `" + OPTION + "` 칸에서 하나를 골라 주세요.");
		}
		return counted.getFirst();
	}

	private static MyStudy chosen(List<MyStudy> mine, String chosen) {
		if (!STUDY_ID.matcher(chosen).matches()) {
			throw new BadRequestException("`" + OPTION + "` 칸은 글자를 치면 뜨는 목록에서 골라 주세요.");
		}
		long studyId = Long.parseLong(chosen);
		return mine.stream()
			.filter(study -> study.studyId() == studyId)
			.findFirst()
			.orElseThrow(() -> new NotFoundException("스터디를 찾을 수 없어요."));
	}

	/**
	 * 스터디 칸에 보여 줄 목록: 이름에 친 글자가 들어 있는 내 스터디. 닫힌 스터디는 뒤에 온다. 연결하지 않은 사람에게는 비어 있다. 명령을 보내면 연결 방법을
	 * 안내한다.
	 */
	List<StudyChoice> choices(long discordUserId, String typed) {
		List<MyStudy> mine = this.linkedUsers.find(discordUserId).map(this.myStudies::of).orElse(List.of());
		Map<String, Long> sameNames = mine.stream()
			.collect(Collectors.groupingBy(MyStudy::name, Collectors.counting()));
		String wanted = typed.strip().toLowerCase(Locale.ROOT);
		return mine.stream()
			.filter(study -> study.name().toLowerCase(Locale.ROOT).contains(wanted))
			.sorted(Comparator.comparing(MyStudy::closed))
			.limit(MAX_CHOICES)
			.map(study -> new StudyChoice(label(study, sameNames.get(study.name()) > 1), Long.toString(study.studyId())))
			.toList();
	}

	/** 이름이 겹치면 ID를, 닫혔으면 닫혔다고 덧붙인다. 넘치면 이름을 자르고 덧붙인 것은 남긴다. */
	private static String label(MyStudy study, boolean sameName) {
		String suffix = (sameName ? " (#" + study.studyId() + ")" : "") + (study.closed() ? " (닫힘)" : "");
		String name = study.name();
		int room = MAX_CHOICE_NAME - suffix.length();
		if (name.length() > room) {
			int end = room - 1;
			// 이모지처럼 char 두 개로 된 글자의 가운데를 자르지 않는다
			name = name.substring(0, Character.isHighSurrogate(name.charAt(end - 1)) ? end - 1 : end) + "…";
		}
		return name + suffix;
	}

}
