-- 카카오톡 공유 결과 (docs/spec/data-model.md 4.3 `kakao_share_days`, processes 5.9, S29). 앱 테이블은 studybot 스키마에 둔다 (결정 제안서 004).
-- 무엇을 남기고 무엇을 남기지 않는지는 결정 제안서 022에 있다.

-- 방장이 오늘 카드를 카카오톡으로 공유한 스터디와 날. 행이 있으면 그날 공유한 것이고, 몇 번 공유했든 한 행이다. 방장 공유율(10.1)의
-- 분자가 된다. study_day는 웹훅을 받은 날이 아니라 카드가 보여 준 스터디 일이다. 누가 어느 채팅방에 보냈는지는 남기지 않는다 (9.8). 지우지
-- 않는다.
CREATE TABLE studybot.kakao_share_days (
	study_id  BIGINT NOT NULL REFERENCES studybot.studies (id),
	study_day DATE   NOT NULL,
	PRIMARY KEY (study_id, study_day)
);
