package com.duskafka.studybot.verification;

import java.util.Optional;

/**
 * 받은 push 원본에서 커밋 하나의 메시지와 바뀐 파일 경로를 찾는다. 확인 대기를 다시 분석할 때 쓴다 (S15, 5.4 '만들 것'). 풀이 기록에는
 * 메시지와 경로 전체를 남기지 않으므로(R16 '필요한 필드만') 웹훅 원본에서 읽는다. 원본은 github가 가지고 있어 github가 구현한다 (github →
 * verification, architecture.md 4.2).
 */
public interface CommitContents {

	/**
	 * @param inboxId 풀이 기록이 가리키는 수신함 행
	 * @param commitSha 커밋 SHA
	 * @return 그 커밋 (메시지, 더한 파일 다음 고친 파일). 원본을 이미 비웠거나(14일이 지남 R16, 하루에 남기는 한도를 넘김) 그 커밋이 없으면 빈 값
	 */
	Optional<GithubCommit> find(long inboxId, String commitSha);

}
