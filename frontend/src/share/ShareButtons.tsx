import { useMutation, useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { api, unwrap } from '../api/client';
import { browser } from '../browser';
import { ErrorNotice } from '../components/Notice';
import { shareCardQueryKey, type ShareCardType } from '../studies/queries';
import { kakaoKey, kakaoTextTemplate } from './kakao';

/** 카카오톡 공유가 미리 받아 둔 공유 카드를 다시 받는 간격. 화면을 보는 동안의 간격이다 (탭이 뒤에 있으면 멈춘다, 쿼리 기본값). */
const SHARE_CARD_REFRESH_MS = 60_000;
/**
 * 카카오톡으로 보낼 수 있는 공유 카드의 나이 한도. 받은 지 이보다 오래된 카드는 보내지 않고 새로 받는다
 * (탭이 뒤에 있었거나 기기가 잠들었던 뒤). 다시 받는 간격의 두 배라 화면을 보는 동안에는 버튼이 꺼지지 않는다.
 */
const SHARE_CARD_MAX_AGE_MS = 2 * SHARE_CARD_REFRESH_MS;

/**
 * 공유 버튼(방장, 2.6 화면 6의 오늘 현황과 화면 11의 주간 정산). 카카오 키가 있으면 카카오톡 공유를 앞에, '공유 문구 복사'를 뒤에 둔다.
 * 키가 없으면 복사만 보인다 (5.9 '텍스트 복사', 사람이 정함 2026-12-16 "저장소 변수").
 */
export function ShareButtons({ studyId, type }: { studyId: number; type: ShareCardType }) {
  const key = kakaoKey();
  return (
    <div className="share">
      {key === null ? null : <KakaoShare studyId={studyId} type={type} appKey={key} />}
      <ShareCopy studyId={studyId} type={type} />
    </div>
  );
}

/**
 * 카카오톡 공유 (5.9, S16 만들 것 5). 방장이 알림 → 이 버튼 → 단톡방 선택, 세 번 안에 끝낸다.
 * PC의 카카오 SDK는 누른 그 자리에서 공유 팝업을 열어야 막히지 않는다. 그래서 공유 카드와 SDK를 이 칸이 보일 때 미리 받고,
 * 누르면 기다리지 않고 보낸다. 미리 받은 카드가 오래된 현황이 되지 않게, 화면을 보는 동안 1분마다 다시 받는다
 * (탭이 뒤에 있으면 멈추고 돌아오면 받는다, 쿼리 기본값). 방장이 면제권을 쓰거나 취소해도 다시 받는다.
 * 받은 지 2분이 넘은 카드는 보내지 않는다. 알림을 누르면 열어 둔 이 창으로 돌아오므로(sw.js) 그 카드는 몇 시간 전 것일 수 있다.
 * 받지 못하면 버튼을 끄고 문구 복사를 안내한다.
 */
function KakaoShare({ studyId, type, appKey }: { studyId: number; type: ShareCardType; appKey: string }) {
  const [openFailed, setOpenFailed] = useState(false);
  const sdk = useQuery({
    queryKey: ['kakao-sdk', appKey],
    queryFn: () => browser.loadKakao(appKey),
    staleTime: Infinity,
    gcTime: Infinity,
    // 막힌 스크립트는 다시 해도 막혀 있다. 창으로 돌아오면 다시 받는다
    retry: false,
  });
  const card = useQuery({
    queryKey: shareCardQueryKey(studyId, type),
    queryFn: async () => ({
      card: unwrap(
        await api.GET('/api/studies/{studyId}/share-card', { params: { path: { studyId }, query: { type } } }),
      ),
      // 받은 시각. 카드의 나이를 화면의 시계(browser.now)로 잰다. 쿼리의 dataUpdatedAt은 Date.now로 적혀 시계가 둘이 된다
      receivedAt: browser.now(),
    }),
    // SDK를 불러오지 못하면 버튼을 켤 수 없으니 카드도 더 받지 않는다
    enabled: !sdk.isError,
    refetchInterval: SHARE_CARD_REFRESH_MS,
    // 카드의 나이는 그릴 때 잰다. 읽은 값이 바뀔 때만 다시 그리는 기본값이면 탭으로 돌아와 다시 받기 시작할 때 그리지 않아 버튼이 켜진 채 남는다
    notifyOnChangeProps: 'all',
  });
  const fresh = card.data !== undefined && browser.now() - card.data.receivedAt <= SHARE_CARD_MAX_AGE_MS;
  // 다시 받기가 실패한 카드는 옛 현황이라 보내지 않는다
  const ready = sdk.data !== undefined && fresh && !card.isError;
  return (
    <>
      <button
        type="button"
        className="button button-kakao"
        disabled={!ready}
        onClick={() => {
          if (sdk.data === undefined || card.data === undefined) {
            return;
          }
          // 화면을 다시 그리기 전에 눌렀을 수 있다(기기가 잠들었다 깬 직후 등). 누른 때 다시 재고, 오래됐으면 새로 받는다
          if (browser.now() - card.data.receivedAt > SHARE_CARD_MAX_AGE_MS) {
            void card.refetch({ cancelRefetch: false });
            return;
          }
          try {
            sdk.data.Share.sendDefault(kakaoTextTemplate(card.data.card));
            setOpenFailed(false);
          } catch {
            setOpenFailed(true);
          }
        }}
      >
        카카오톡으로 공유
      </button>
      {sdk.isError ? <p className="hint">카카오톡 공유를 불러오지 못했어요. 공유 문구를 복사해 주세요.</p> : null}
      {openFailed ? (
        <p className="hint" role="status">
          카카오톡 공유를 열지 못했어요. 공유 문구를 복사해 주세요.
        </p>
      ) : null}
      {card.isError ? (
        <div className="stack">
          <ErrorNotice error={card.error} fallback="공유 카드를 받지 못했어요. 다시 받아 주세요." />
          <div className="actions">
            <button
              type="button"
              className="button button-quiet"
              onClick={() => {
                void card.refetch();
              }}
              disabled={card.isFetching}
            >
              공유 카드 다시 받기
            </button>
          </div>
        </div>
      ) : null}
    </>
  );
}

/**
 * '공유 문구 복사'. 공유 카드의 `text`(5.9 '카드 예시')를 클립보드에 넣는다. 누를 때마다 지금 카드를 새로 받는다.
 * 카카오톡 공유가 안 되는 환경(오픈채팅방이 대상에 없는 경우 등, H-06)의 기본 경로다.
 */
function ShareCopy({ studyId, type }: { studyId: number; type: ShareCardType }) {
  const [manual, setManual] = useState<string | null>(null);
  const share = useMutation({
    mutationFn: async () => {
      const card = unwrap(
        await api.GET('/api/studies/{studyId}/share-card', { params: { path: { studyId }, query: { type } } }),
      );
      return { text: card.text, copied: await browser.copyText(card.text) };
    },
    onMutate: () => {
      setManual(null);
    },
    onSuccess: ({ text, copied }) => {
      // 보안 연결이 아니거나 권한이 없으면 클립보드를 쓸 수 없다. 그때는 칸을 보여 줘서 직접 복사하게 한다
      setManual(copied ? null : text);
    },
  });
  return (
    <>
      <button
        type="button"
        className="button button-quiet"
        onClick={() => {
          share.mutate();
        }}
        disabled={share.isPending}
      >
        공유 문구 복사
      </button>
      {share.isSuccess && share.data.copied ? (
        <p className="hint" role="status">
          복사했어요. 카톡방에 붙여 넣어 주세요.
        </p>
      ) : null}
      {manual !== null ? (
        <div className="field share-manual">
          <label htmlFor="share-text">공유 문구</label>
          <textarea
            id="share-text"
            readOnly
            rows={4}
            value={manual}
            onFocus={(event) => {
              event.target.select();
            }}
          />
          <p className="hint">칸을 눌러 선택한 뒤 복사해 주세요.</p>
        </div>
      ) : null}
      {share.isError ? <ErrorNotice error={share.error} fallback="공유 문구를 받지 못했어요. 다시 눌러 주세요." /> : null}
    </>
  );
}
