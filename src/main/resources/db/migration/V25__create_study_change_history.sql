-- 방장이 규칙을 바꾸거나 방장을 넘길 때마다 한 줄씩 남기는 기록 (docs/spec/data-model.md 4.3, S05 후속). 원장과 이의에는 누가 언제 했는지가 남는데 이 둘에는
-- 없어서, 방장이 바뀐 뒤에는 누가 목표나 벌금을 바꿨는지 알 수 없었다. 더하기만 한다. 화면과 API에는 보이지 않는다.
-- 사용자 FK는 원장의 created_by와 같다. 계정을 삭제해도 사용자 행은 익명으로 남아서 기록도 익명으로 남는다 (5.16).
-- 이 테이블을 모르는 앱(전의 버전, 그 버전으로 롤백한 동안)이 한 것은 줄이 없다.

-- 스터디를 만들 때 첫 줄, 규칙을 저장해 값이 달라질 때마다 한 줄. 규칙 버전(study_rules)은 예정된 것을 지우고 다시 만들어서, 거기에는 누가 무엇을 바꿨는지 다 담지 못한다.
-- rules는 그때 방장이 저장한 규칙 전체다(study_rules의 열 이름). 앞 줄과 견주면 무엇을 바꿨는지 알 수 있다. 다만 줄이 없는 동안의 변경은 그다음 줄에서 바뀐 것으로 보인다. 예정된 변경을 취소한 것도 남는다.
CREATE TABLE studybot.study_rule_changes (
	id         BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
	study_id   BIGINT      NOT NULL REFERENCES studybot.studies (id),
	changed_by BIGINT      NOT NULL REFERENCES studybot.users (id),
	changed_at TIMESTAMPTZ NOT NULL,
	rules      JSONB       NOT NULL
);

CREATE INDEX study_rule_changes_study_ix ON studybot.study_rule_changes (study_id, id);

-- 앱에서 방장을 넘길 때마다 한 줄. 백업을 복원할 때 SQL이 새로 정한 방장은 줄이 없다.
CREATE TABLE studybot.study_owner_changes (
	id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
	study_id     BIGINT      NOT NULL REFERENCES studybot.studies (id),
	from_user_id BIGINT      NOT NULL REFERENCES studybot.users (id),
	to_user_id   BIGINT      NOT NULL REFERENCES studybot.users (id),
	changed_at   TIMESTAMPTZ NOT NULL,
	CONSTRAINT study_owner_changes_users_ck CHECK (from_user_id <> to_user_id)
);

CREATE INDEX study_owner_changes_study_ix ON studybot.study_owner_changes (study_id, id);
