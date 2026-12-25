import { queryOptions, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useRef, useState } from 'react';
import { api, unwrap, type Schemas } from '../api/client';
import { browser } from '../browser';
import { ErrorNotice } from '../components/Notice';
import { formatInstant } from '../studies/ruleText';

type LinkStatus = Schemas['DiscordLinkResponse'];
type IssuedCode = Schemas['DiscordLinkCodeResponse'];

/** 코드를 쓸 수 있는 시간 (서버 DiscordLinkService.CODE_LIFETIME과 같음). 만료 시각과 견주지 않고 받은 때부터 세서, 이 기기의 시계가 틀려도 된다. */
const CODE_MINUTES = 10;

/** 코드를 보여 주는 동안 연결됐는지 확인하는 간격. 연결은 디스코드에서 끝나서 화면이 스스로 알 수 없다. */
const LINK_POLL_INTERVAL_MS = 3000;

/**
 * 내 연결 상태. 로그아웃하면 'me'로 시작하는 다른 조회처럼 지워진다 (RootLayout). 다른 탭에서 계정이 바뀌었을 때 앞 사람의 값을 보이지
 * 않게 사람마다 따로 둔다.
 */
const discordLinkQuery = (userId: number) =>
  queryOptions({
    queryKey: ['me', 'discord-link', userId],
    queryFn: async () => unwrap(await api.GET('/api/me/discord-link')),
  });

/**
 * 디스코드 명령 (화면 10, S30): 1회용 코드로 디스코드 계정을 연결하고 해제한다 (5.15). 디스코드 명령을 쓰지 않는 서버에서는 보이지 않는다.
 * 그 서버라도 이미 연결했으면 해제할 수 있게 보여 준다 (9.8 '연결 해제 시 삭제').
 */
export function DiscordLinkSection({ userId }: { userId: number }) {
  const status = useQuery(discordLinkQuery(userId));
  const link = status.data;
  // 쓰지 않는 서버에서 칸이 잠깐 보였다 사라지지 않게, 상태를 알기 전에는 아무것도 보여 주지 않는다
  if (status.isPending || (link !== undefined && !link.available && link.linkedAt == null)) {
    return null;
  }
  return (
    <section className="settings-section" aria-labelledby="discord-heading">
      <h2 id="discord-heading">디스코드 명령</h2>
      {link === undefined ? (
        <div className="stack">
          <ErrorNotice error={status.error} fallback="디스코드 연결 상태를 불러오지 못했어요." />
          <div className="actions">
            <button
              type="button"
              className="button button-quiet"
              onClick={() => {
                void status.refetch();
              }}
              disabled={status.isFetching}
            >
              다시 불러오기
            </button>
          </div>
        </div>
      ) : link.linkedAt != null ? (
        <Linked key={userId} userId={userId} available={link.available} linkedAt={link.linkedAt} />
      ) : (
        // 받은 코드는 이 칸이 들고 있다. 연결되면 칸이 사라져 코드도 함께 버려지고, 사람이 바뀌면 key로 새로 만든다
        <NotLinked key={userId} userId={userId} />
      )}
    </section>
  );
}

function NotLinked({ userId }: { userId: number }) {
  const queryClient = useQueryClient();
  const [code, setCode] = useState<IssuedCode | null>(null);
  const [expired, setExpired] = useState(false);
  useQuery({ ...discordLinkQuery(userId), refetchInterval: code === null ? false : LINK_POLL_INTERVAL_MS });
  useEffect(() => {
    if (code === null) {
      return;
    }
    const timer = setTimeout(() => {
      setCode(null);
      setExpired(true);
      // 마지막으로 확인한 뒤에 연결했을 수 있다
      void queryClient.invalidateQueries({ queryKey: discordLinkQuery(userId).queryKey });
    }, CODE_MINUTES * 60_000);
    return () => {
      clearTimeout(timer);
    };
  }, [code, queryClient, userId]);
  const issue = useMutation({
    mutationFn: async () => unwrap(await api.POST('/api/me/discord-link/code')),
    onSuccess: (issued) => {
      setCode(issued);
      setExpired(false);
    },
    // 다른 탭에서 이미 연결했거나 명령이 꺼진 것일 수 있다
    onError: () => queryClient.invalidateQueries({ queryKey: discordLinkQuery(userId).queryKey }),
  });
  if (code !== null) {
    return <LinkCode issued={code} />;
  }
  return (
    <div className="stack">
      <p className="muted">디스코드에서 /현황, /면제를 쓰려면 계정을 연결해요.</p>
      {expired ? (
        <p className="notice notice-warn" role="status">
          코드가 만료됐어요. 새로 받아 주세요.
        </p>
      ) : null}
      {issue.isError ? <ErrorNotice error={issue.error} fallback="연결 코드를 받지 못했어요. 다시 눌러 주세요." /> : null}
      <div className="actions">
        <button
          type="button"
          className="button button-primary"
          onClick={() => {
            issue.mutate();
          }}
          disabled={issue.isPending}
        >
          연결 코드 받기
        </button>
      </div>
    </div>
  );
}

/** 받은 코드와 디스코드에서 할 일. */
function LinkCode({ issued }: { issued: IssuedCode }) {
  const [copied, setCopied] = useState<boolean | null>(null);
  const codeInput = useRef<HTMLInputElement>(null);
  return (
    <div className="invite-box">
      <label htmlFor="discord-link-code">연결 코드</label>
      <div className="copy-row copy-row-code">
        <input
          id="discord-link-code"
          ref={codeInput}
          readOnly
          value={issued.code}
          onFocus={(event) => {
            event.target.select();
          }}
        />
        <button
          type="button"
          className="button button-quiet"
          onClick={() => {
            void browser.copyText(issued.code).then((ok) => {
              setCopied(ok);
              if (!ok) {
                codeInput.current?.focus();
                codeInput.current?.select();
              }
            });
          }}
        >
          {copied === true ? '복사했어요' : '코드 복사'}
        </button>
      </div>
      {copied === false ? (
        <p className="notice notice-warn" role="alert">
          복사하지 못했어요. 코드 칸을 눌러 선택한 뒤 직접 복사해 주세요.
        </p>
      ) : null}
      <p>
        {`${String(CODE_MINUTES)}분 안에 디스코드에서 `}
        <code>{`/연결 코드:${issued.code}`}</code>를 입력해 주세요.
      </p>
      <p className="hint">
        {`${formatInstant(issued.expiresAt)}까지 한 번만 쓸 수 있어요. 연결되면 이 화면이 저절로 바뀌어요. 다른 사람에게 알려 주지 마세요.`}
      </p>
    </div>
  );
}

function Linked({ userId, available, linkedAt }: { userId: number; available: boolean; linkedAt: string }) {
  const queryClient = useQueryClient();
  const { queryKey } = discordLinkQuery(userId);
  const unlink = useMutation({
    mutationFn: async () => {
      unwrap(await api.DELETE('/api/me/discord-link'));
    },
    onSuccess: async () => {
      // 해제하기 전에 보낸 조회가 늦게 와서 연결된 상태로 되돌리지 않게 한다
      await queryClient.cancelQueries({ queryKey });
      queryClient.setQueryData<LinkStatus>(queryKey, { available, linkedAt: null });
    },
  });
  return (
    <div className="stack">
      <p className="notice notice-good" role="status">
        디스코드 계정을 연결했어요.
      </p>
      <p className="muted">
        {available
          ? '디스코드에서 /현황, /면제를 쓸 수 있어요. 답은 나에게만 보여요.'
          : '지금은 디스코드 명령을 쓸 수 없어요. 연결은 해제할 수 있어요.'}
      </p>
      <p className="hint">{`${formatInstant(linkedAt)}에 연결했어요. 해제하면 저장해 둔 디스코드 사용자 ID를 지워요.`}</p>
      {unlink.isError ? <ErrorNotice error={unlink.error} fallback="연결을 해제하지 못했어요. 다시 눌러 주세요." /> : null}
      <div className="actions">
        <button
          type="button"
          className="button button-quiet"
          onClick={() => {
            unlink.mutate();
          }}
          disabled={unlink.isPending}
        >
          연결 해제
        </button>
      </div>
    </div>
  );
}
