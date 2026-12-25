import { useMutation, useQuery, type UseQueryResult } from '@tanstack/react-query';
import type { Schemas } from '../api/client';
import { useMe } from '../auth/useMe';
import { ErrorNotice, Loading } from '../components/Notice';
import { RequireLogin } from '../components/RequireLogin';
import { DiscordLinkSection } from '../discord/DiscordLinkSection';
import { deviceName } from '../push/deviceName';
import { NotificationTimes } from '../push/NotificationTimes';
import { pushDevice } from '../push/pushDevice';
import { DENIED_TEXT, EnableFailureNotice, IosHomeScreenSteps } from '../push/PushNotices';
import { mySubscriptionsQuery, usePushDevice, useRemoveSubscription } from '../push/usePushDevice';
import { formatInstant } from '../studies/ruleText';

type DeviceList = Schemas['PagedModelSubscriptionItemResponse'];

/**
 * 알림 설정 (화면 10, `/notifications`, 경로는 사람이 정함 2026-12-14): 이 기기의 푸시 허용, iPhone 홈 화면 안내, 기기 안 테스트 알림,
 * 두 번째 알림과 방해 금지 시간(S28), 알림을 받는 기기 목록과 해제 (2.6 화면 10, 5.8, api.md 4.4 '웹 푸시 구독'),
 * 디스코드 명령에 쓸 계정 연결(S30, 5.15, 위치는 사람이 정함 2026-12-25 "화면 10에 섹션").
 */
export function NotificationSettingsPage() {
  return (
    <RequireLogin title="알림 설정" reason="알림 설정은 로그인해야 볼 수 있어요.">
      <NotificationSettings />
    </RequireLogin>
  );
}

function NotificationSettings() {
  const me = useMe();
  if (!me.data) {
    return null;
  }
  return <Settings userId={me.data.id} />;
}

function Settings({ userId }: { userId: number }) {
  // 내 구독 목록은 이 화면이 받는다. usePushDevice는 같은 캐시를 보고 '이 기기'가 서버에 있는지 가른다
  const devices = useQuery(mySubscriptionsQuery);
  const device = usePushDevice(userId);
  return (
    <section className="page settings notifications">
      <h1>알림 설정</h1>
      <p className="muted">아직 못 푼 날의 마감 전 알림과 규칙 변경 같은 스터디 알림을 이 기기로 받아요.</p>
      <ThisDevice userId={userId} device={device} />
      <NotificationTimes userId={userId} />
      <DeviceListSection userId={userId} devices={devices} thisDeviceId={device.stored?.subscriptionId ?? null} />
      <DiscordLinkSection userId={userId} />
    </section>
  );
}

function ThisDevice({ userId, device }: { userId: number; device: ReturnType<typeof usePushDevice> }) {
  const test = useMutation({ mutationFn: () => pushDevice.showTestNotification() });
  const turnOff = useRemoveSubscription(userId);
  const stored = device.stored;
  return (
    <section className="settings-section" aria-labelledby="this-device-heading">
      <h2 id="this-device-heading">이 기기</h2>
      {device.readFailed ? (
        <div className="stack">
          <p className="notice notice-error" role="alert">
            이 기기의 알림 상태를 읽지 못했어요. 잠시 뒤 다시 시도해 주세요.
          </p>
          <div className="actions">
            <button type="button" className="button button-quiet" onClick={device.retryRead}>
              다시 시도
            </button>
          </div>
        </div>
      ) : device.state === 'checking' ? (
        <Loading label="이 기기를 확인하는 중…" />
      ) : null}
      {device.state === 'default' || device.state === 'ready' ? (
        <div className="stack">
          <p className="muted">
            {device.state === 'default'
              ? '알림을 허용하면 이 기기로 알림을 받아요. 브라우저가 허용할지 물어요.'
              : '알림은 허용돼 있지만 이 기기를 아직 알림 받을 기기로 등록하지 않았어요.'}
          </p>
          <EnableFailureNotice failure={device.failure} />
          {device.keyFailed ? (
            <div className="stack">
              <p className="notice notice-error" role="alert">
                알림 설정을 불러오지 못했어요. 잠시 뒤 다시 시도해 주세요.
              </p>
              <div className="actions">
                <button type="button" className="button button-quiet" onClick={device.retryKey}>
                  다시 시도
                </button>
              </div>
            </div>
          ) : null}
          <div className="actions">
            <button type="button" className="button button-primary" onClick={device.start} disabled={!device.canStart}>
              {device.starting ? '등록하는 중…' : device.state === 'default' ? '알림 허용' : '알림 받기'}
            </button>
          </div>
        </div>
      ) : null}
      {device.state === 'subscribed' && stored !== null ? (
        <div className="stack">
          <p className="notice notice-good" role="status">
            이 기기는 알림을 받고 있어요.
          </p>
          <div className="actions">
            <button
              type="button"
              className="button button-quiet"
              onClick={() => {
                test.mutate();
              }}
              disabled={test.isPending || turnOff.isPending}
            >
              테스트 알림 보내기
            </button>
            <button
              type="button"
              className="button button-quiet"
              onClick={() => {
                turnOff.mutate(stored.subscriptionId);
              }}
              disabled={turnOff.isPending}
            >
              이 기기 알림 끄기
            </button>
          </div>
          {test.isSuccess ? (
            <p className="hint" role="status">
              이 기기에 테스트 알림을 띄웠어요. 서버를 거치지 않는 알림이에요. 보이지 않으면 기기의 알림 설정(방해 금지 모드 등)을 확인해 주세요.
            </p>
          ) : null}
          {test.isError ? (
            <p className="notice notice-error" role="alert">
              테스트 알림을 띄우지 못했어요. 브라우저의 알림 권한을 확인해 주세요.
            </p>
          ) : null}
          {turnOff.isError ? (
            <p className="notice notice-error" role="alert">
              이 기기 알림을 끄지 못했어요. 잠시 뒤 다시 눌러 주세요.
            </p>
          ) : null}
        </div>
      ) : null}
      {device.state === 'denied' ? <p className="notice notice-warn">{DENIED_TEXT}</p> : null}
      {device.state === 'ios-browser' ? (
        <div className="stack">
          <p className="notice notice-warn">
            iPhone·iPad에서는 홈 화면에 추가한 studybot에서만 알림을 받을 수 있어요 (iOS 16.4 이상).
          </p>
          <IosHomeScreenSteps />
        </div>
      ) : null}
      {device.state === 'ios-update' ? (
        <p className="notice notice-warn">
          이 기기에서는 알림을 받을 수 없어요. iOS 16.4 이상으로 업데이트한 뒤 홈 화면의 studybot에서 다시 열어 주세요.
        </p>
      ) : null}
      {device.state === 'unsupported' ? (
        <p className="notice notice-warn">
          이 브라우저는 알림을 받을 수 없어요. Chrome·Edge·Firefox·Safari 최신 버전으로 열어 주세요.
        </p>
      ) : null}
      {device.state !== 'ios-browser' ? (
        <details className="ios-help">
          <summary>iPhone·iPad에서 받으려면</summary>
          <p className="muted">iOS 16.4 이상에서 홈 화면에 추가한 studybot으로만 알림을 받을 수 있어요.</p>
          <IosHomeScreenSteps />
        </details>
      ) : null}
    </section>
  );
}

function DeviceListSection({
  userId,
  devices,
  thisDeviceId,
}: {
  userId: number;
  devices: UseQueryResult<DeviceList>;
  thisDeviceId: number | null;
}) {
  const remove = useRemoveSubscription(userId);
  return (
    <section className="settings-section" aria-labelledby="devices-heading">
      <h2 id="devices-heading">알림을 받는 기기</h2>
      {devices.isPending ? <Loading /> : null}
      {devices.isError && devices.data === undefined ? (
        <div className="stack">
          <ErrorNotice error={devices.error} fallback="기기 목록을 불러오지 못했어요." />
          <div className="actions">
            <button
              type="button"
              className="button button-quiet"
              onClick={() => {
                void devices.refetch();
              }}
              disabled={devices.isFetching}
            >
              다시 불러오기
            </button>
          </div>
        </div>
      ) : null}
      {devices.data?.content.length === 0 ? (
        <p className="muted">알림을 받는 기기가 없어요.</p>
      ) : null}
      {devices.data !== undefined && devices.data.content.length > 0 ? (
        <ul className="member-list" aria-label="알림을 받는 기기">
          {devices.data.content.map((item) => (
            <li key={item.id} className="member device">
              <div className="member-main">
                <div className="member-head">
                  <span className="member-login">{deviceName(item.userAgent)}</span>
                  {item.id === thisDeviceId ? <span className="badge">이 기기</span> : null}
                </div>
                <div className="member-facts muted">
                  <span>{`등록 ${formatInstant(item.createdAt)}`}</span>
                  <span>
                    {item.lastSuccessAt
                      ? `마지막으로 받음 ${formatInstant(item.lastSuccessAt)}`
                      : '아직 받은 알림이 없어요'}
                  </span>
                </div>
              </div>
              <button
                type="button"
                className="button button-quiet"
                onClick={() => {
                  remove.mutate(item.id);
                }}
                disabled={remove.isPending}
              >
                해제
              </button>
            </li>
          ))}
        </ul>
      ) : null}
      {devices.data !== undefined && devices.data.page.totalElements > devices.data.content.length ? (
        <p className="hint">{`기기가 많아 앞의 ${String(devices.data.content.length)}대만 보여요 (모두 ${String(devices.data.page.totalElements)}대).`}</p>
      ) : null}
      {remove.isError ? (
        <p className="notice notice-error" role="alert">
          해제하지 못했어요. 잠시 뒤 다시 눌러 주세요.
        </p>
      ) : null}
      <p className="hint">해제한 기기는 알림을 받지 않아요. 그 기기에서 알림 설정을 다시 열어 알림 받기를 누르면 다시 받아요.</p>
    </section>
  );
}
