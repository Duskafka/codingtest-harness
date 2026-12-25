-- 디스코드 계정 연결 (docs/spec/data-model.md 4.3 `discord_links`, processes 5.15, S30). 앱 테이블은 studybot 스키마에 둔다 (결정 제안서 004).

-- 디스코드 사용자와 이어진 사용자. 디스코드 명령(/현황, /면제)을 친 사람이 누구인지 여기서 찾는다. 한 사용자는 디스코드 계정 하나에, 한 디스코드
-- 계정은 한 사용자에게만 이어진다. 디스코드 사용자 ID는 개인정보라(9.8) 연결을 해제하거나 계정을 삭제하면 행을 지운다.
CREATE TABLE studybot.discord_links (
	user_id         BIGINT PRIMARY KEY REFERENCES studybot.users (id),
	discord_user_id BIGINT      NOT NULL,
	linked_at       TIMESTAMPTZ NOT NULL,
	CONSTRAINT discord_links_discord_user_uk UNIQUE (discord_user_id)
);

-- 웹에서 받아 디스코드의 /연결에 넣는 1회용 코드. 사람마다 하나이고, 새로 받으면 앞의 것을 덮어쓴다. 코드 원문은 저장하지 않고 SHA-256 해시만 둔다.
-- 연결하면 지운다. 만료된 행은 다음에 받을 때 덮어쓰거나 연결·해제·계정 삭제 때 지운다.
CREATE TABLE studybot.discord_link_codes (
	user_id    BIGINT PRIMARY KEY REFERENCES studybot.users (id),
	code_hash  BYTEA       NOT NULL,
	expires_at TIMESTAMPTZ NOT NULL,
	CONSTRAINT discord_link_codes_hash_uk UNIQUE (code_hash),
	CONSTRAINT discord_link_codes_hash_ck CHECK (octet_length(code_hash) = 32)
);
