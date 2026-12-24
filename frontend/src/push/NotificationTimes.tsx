import { queryOptions, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState, type SyntheticEvent } from 'react';
import { api, unwrap, type Schemas } from '../api/client';
import { ErrorNotice, Loading } from '../components/Notice';

type Settings = Schemas['NotificationSettingsResponse'];
type SettingsRequest = Schemas['NotificationSettingsRequest'];

/** 두 번째 알림을 마감 몇 분 전에 둘 수 있는지 (서버 검증과 같음, S28). */
const MIN_MINUTES = 10;
const MAX_MINUTES = 180;

/**
 * 켤 때 채워 주는 값. 저장하기 전에는 아무것도 바뀌지 않는다. 방해 금지를 자정부터 두는 까닭은, 마감이 자정인 스터디(기본)의 두 번째 알림이
 * 23:00에 가서다. 23:00부터 막으면 마감 뒤에 끝나서, 둘 다 켠 사람은 두 번째 알림을 한 번도 받지 못한다.
 */
const SUGGESTED = { minutes: '60', start: '00:00', end: '07:00' };

/** 입력칸의 값. 켜고 끄기와 값을 따로 두어, 잠깐 껐다 켜도 정하던 값이 남는다. */
interface Form {
  secondOn: boolean;
  minutes: string;
  quietOn: boolean;
  start: string;
  end: string;
}

/**
 * 내 알림 설정. 로그아웃하면 'me'로 시작하는 다른 조회처럼 지워진다 (RootLayout). 다른 탭에서 계정이 바뀌었을 때 앞 사람의 값을 보이지
 * 않게 사람마다 따로 둔다.
 */
const notificationSettingsQuery = (userId: number) =>
  queryOptions({
    queryKey: ['me', 'notification-settings', userId],
    queryFn: async () => unwrap(await api.GET('/api/me/notification-settings')),
  });

function formOf(settings: Settings): Form {
  const quiet = settings.quietHours ?? null;
  return {
    secondOn: settings.secondReminderMinutes != null,
    minutes: settings.secondReminderMinutes != null ? String(settings.secondReminderMinutes) : SUGGESTED.minutes,
    quietOn: quiet !== null,
    start: quiet?.start ?? SUGGESTED.start,
    end: quiet?.end ?? SUGGESTED.end,
  };
}

/** 화면에서 켠 것만 서로 비교한다. 꺼 둔 칸의 값은 보내지 않으니 달라도 바뀐 것이 아니다. */
function sameSettings(a: Form, b: Form): boolean {
  return (
    a.secondOn === b.secondOn &&
    (!a.secondOn || a.minutes === b.minutes) &&
    a.quietOn === b.quietOn &&
    (!a.quietOn || (a.start === b.start && a.end === b.end))
  );
}

function requestOf(form: Form): SettingsRequest {
  return {
    secondReminderMinutes: form.secondOn ? Number(form.minutes) : null,
    quietHours: form.quietOn ? { start: form.start, end: form.end } : null,
  };
}

/**
 * 보내기 전에 알 수 있는 잘못. 없으면 null이다. 범위와 시작·끝은 서버도 400으로 막는다. 소수와 빈 칸은 여기서만 막는다. 서버는 다른 정수
 * 값처럼 소수점 아래를 버리고 빈 문자열은 꺼짐으로 받는다.
 */
function problemOf(form: Form): string | null {
  const minutes = Number(form.minutes);
  if (form.secondOn && !(Number.isInteger(minutes) && minutes >= MIN_MINUTES && minutes <= MAX_MINUTES)) {
    return `두 번째 알림은 마감 ${String(MIN_MINUTES)}~${String(MAX_MINUTES)}분 전으로 정해 주세요.`;
  }
  if (form.quietOn && (form.start === '' || form.end === '')) {
    return '방해 금지 시간의 시작과 끝을 모두 정해 주세요.';
  }
  if (form.quietOn && form.start === form.end) {
    return '방해 금지 시간의 시작과 끝은 달라야 해요.';
  }
  return null;
}

/**
 * 알림 시간 (화면 10, S28): 두 번째 알림과 방해 금지 시간. 기기가 아니라 사람마다 한 벌이고 내 모든 스터디에 적용한다.
 * 그래서 이 브라우저가 알림을 받을 수 없어도 정할 수 있다.
 */
export function NotificationTimes({ userId }: { userId: number }) {
  const settings = useQuery(notificationSettingsQuery(userId));
  return (
    <section className="settings-section" aria-labelledby="times-heading">
      <h2 id="times-heading">알림 시간</h2>
      <p className="muted">내가 받는 알림에만 적용해요. 내 모든 스터디와 모든 기기에 함께 적용해요.</p>
      {settings.isPending ? <Loading /> : null}
      {settings.isError && settings.data === undefined ? (
        <div className="stack">
          <ErrorNotice error={settings.error} fallback="알림 시간 설정을 불러오지 못했어요." />
          <div className="actions">
            <button
              type="button"
              className="button button-quiet"
              onClick={() => {
                void settings.refetch();
              }}
              disabled={settings.isFetching}
            >
              다시 불러오기
            </button>
          </div>
        </div>
      ) : null}
      {settings.data !== undefined ? <TimesForm key={userId} userId={userId} saved={formOf(settings.data)} /> : null}
    </section>
  );
}

/** 사람이 바뀌면 부르는 쪽이 key로 새로 만든다. 앞 사람이 고치던 값을 지금 사람의 설정으로 저장하지 않게 한다. */
function TimesForm({ userId, saved }: { userId: number; saved: Form }) {
  const queryClient = useQueryClient();
  const { queryKey } = notificationSettingsQuery(userId);
  // 고치기 시작한 뒤의 값. 고치지 않았으면 null이고 서버에서 받은 값을 보여 준다. 고치는 중에 다시 받아도 덮지 않는다
  const [draft, setDraft] = useState<Form | null>(null);
  const [problem, setProblem] = useState<string | null>(null);
  const form = draft ?? saved;
  const save = useMutation({
    mutationFn: async (body: SettingsRequest) => unwrap(await api.PUT('/api/me/notification-settings', { body })),
    onSuccess: async (updated) => {
      // 저장하기 전에 보낸 조회가 늦게 와서 옛 값으로 되돌리지 않게 한다
      await queryClient.cancelQueries({ queryKey });
      queryClient.setQueryData(queryKey, updated);
      setDraft(null);
    },
  });
  const update = (changed: Partial<Form>) => {
    setDraft({ ...form, ...changed });
    setProblem(null);
    save.reset();
  };
  const submit = (event: SyntheticEvent<HTMLFormElement>) => {
    event.preventDefault();
    const found = problemOf(form);
    setProblem(found);
    if (found === null) {
      save.mutate(requestOf(form));
    }
  };
  return (
    <form className="form" onSubmit={submit} noValidate>
      <fieldset className="form-lock" disabled={save.isPending}>
        <div className="field">
          <div className="choice-row">
            <label>
              <input
                type="checkbox"
                checked={form.secondOn}
                onChange={(event) => {
                  update({ secondOn: event.target.checked });
                }}
              />{' '}
              두 번째 알림 받기
            </label>
          </div>
          <p className="hint">마감 전 알림을 받고도 아직 남아 있으면 마감이 더 가까울 때 한 번 더 알려요.</p>
        </div>
        {form.secondOn ? (
          <div className="field">
            <label htmlFor="second-minutes">두 번째 알림 시각(마감 몇 분 전)</label>
            <input
              id="second-minutes"
              type="number"
              inputMode="numeric"
              min={MIN_MINUTES}
              max={MAX_MINUTES}
              value={form.minutes}
              onChange={(event) => {
                update({ minutes: event.target.value });
              }}
            />
            <p className="hint">
              {`${String(MIN_MINUTES)}~${String(MAX_MINUTES)}. 첫 알림보다 늦을 때만 가요. 첫 알림 시각은 스터디마다 방장이 정해요.`}
            </p>
          </div>
        ) : null}
        <div className="field">
          <div className="choice-row">
            <label>
              <input
                type="checkbox"
                checked={form.quietOn}
                onChange={(event) => {
                  update({ quietOn: event.target.checked });
                }}
              />{' '}
              방해 금지 시간 쓰기
            </label>
          </div>
          <p className="hint">이 시간에는 알림을 보내지 않고, 끝나면 보내요.</p>
        </div>
        {form.quietOn ? (
          <div className="stack">
            <div className="time-range">
              <div className="field">
                <label htmlFor="quiet-start">시작</label>
                <input
                  id="quiet-start"
                  type="time"
                  step={60}
                  value={form.start}
                  onChange={(event) => {
                    update({ start: event.target.value });
                  }}
                />
              </div>
              <div className="field">
                <label htmlFor="quiet-end">끝</label>
                <input
                  id="quiet-end"
                  type="time"
                  step={60}
                  value={form.end}
                  onChange={(event) => {
                    update({ end: event.target.value });
                  }}
                />
              </div>
            </div>
            <p className="hint">
              스터디마다 그 스터디의 시간대로 세요. 끝이 시작보다 이르면 다음 날이에요. 이 시간에 걸린 마감 전 알림과 방장이
              받는 현황 공유 알림은, 방해 금지가 마감 전에 끝나지 않으면 오지 않아요.
            </p>
          </div>
        ) : null}
        {problem !== null ? (
          <p className="notice notice-error" role="alert">
            {problem}
          </p>
        ) : null}
        {save.isError && problem === null ? (
          <ErrorNotice error={save.error} fallback="알림 시간을 저장하지 못했어요. 잠시 뒤 다시 눌러 주세요." />
        ) : null}
        {save.isSuccess ? (
          <p className="notice notice-good" role="status">
            알림 시간을 저장했어요.
          </p>
        ) : null}
        <div className="actions">
          <button type="submit" className="button button-primary" disabled={save.isPending || sameSettings(form, saved)}>
            알림 시간 저장
          </button>
        </div>
      </fieldset>
    </form>
  );
}
