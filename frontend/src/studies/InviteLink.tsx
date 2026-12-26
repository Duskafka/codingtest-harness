import { useMutation } from '@tanstack/react-query';
import { useRef, useState } from 'react';
import { api, unwrap } from '../api/client';
import { browser } from '../browser';
import { ErrorNotice } from '../components/Notice';
import { invitePath } from '../invite/pendingInvite';
import { createInvitationKey } from './queries';
import { formatInstant } from './ruleText';

/**
 * 초대 링크 만들기와 복사 (POST /api/studies/{id}/invitations, 방장). 토큰 원문은 만든 응답에만 있어 지금만 보인다.
 * 스터디를 만든 직후 화면(화면 3)과 스터디 설정(화면 9)이 함께 쓴다 (사람이 정함 2026-12-06 "만든 직후 화면 + 설정(묶음 5)").
 */
export function InviteLink({
  studyId,
  timeZone,
  disabled = false,
  onCreated,
}: {
  studyId: number;
  timeZone: string;
  disabled?: boolean;
  onCreated?: () => void;
}) {
  const [copied, setCopied] = useState<boolean | null>(null);
  const urlInput = useRef<HTMLInputElement>(null);
  const invite = useMutation({
    mutationKey: createInvitationKey(studyId),
    mutationFn: async () =>
      unwrap(await api.POST('/api/studies/{studyId}/invitations', { params: { path: { studyId } } })),
  });
  if (!invite.isSuccess) {
    return (
      <div className="invite-box">
        <p>초대 링크를 만들어 스터디 카톡방에 공유해요.</p>
        <button
          type="button"
          className="button button-primary"
          onClick={() => {
            invite.mutate(undefined, { onSuccess: onCreated });
          }}
          disabled={disabled || invite.isPending}
        >
          초대 링크 만들기
        </button>
        {invite.isError ? <ErrorNotice error={invite.error} fallback="초대 링크를 만들지 못했어요. 다시 눌러 주세요." /> : null}
      </div>
    );
  }
  const url = `${window.location.origin}${invitePath(invite.data.token)}`;
  return (
    <div className="invite-box">
      <label htmlFor="invite-url">초대 링크</label>
      <div className="copy-row">
        <input
          id="invite-url"
          ref={urlInput}
          readOnly
          value={url}
          onFocus={(event) => {
            event.target.select();
          }}
        />
        <button
          type="button"
          className="button button-quiet"
          onClick={() => {
            // 보안 연결이 아니거나 권한이 없으면 클립보드를 쓸 수 없다. 그때는 칸을 선택해 두고 직접 복사하라고 알린다 (CodeRabbit 리뷰)
            void browser.copyText(url).then((ok) => {
              setCopied(ok);
              if (!ok) {
                urlInput.current?.focus();
                urlInput.current?.select();
              }
            });
          }}
        >
          {copied === true ? '복사했어요' : '링크 복사'}
        </button>
      </div>
      {copied === false ? (
        <p className="notice notice-warn" role="alert">
          복사하지 못했어요. 링크 칸을 눌러 선택한 뒤 직접 복사해 주세요.
        </p>
      ) : null}
      <p className="hint">
        {formatInstant(invite.data.expiresAt, timeZone)}까지, {String(invite.data.maxUses)}명까지 쓸 수 있어요. 이 링크는 지금만 보여요. 잃어버리면
        새로 만들어요.
      </p>
    </div>
  );
}
