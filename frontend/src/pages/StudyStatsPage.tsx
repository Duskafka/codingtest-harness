import { useState } from 'react';
import { useParams, useSearchParams } from 'react-router';
import { ApiError, type Schemas } from '../api/client';
import { useMe } from '../auth/useMe';
import { ErrorNotice, Loading, StaleNotice } from '../components/Notice';
import { RequireLogin } from '../components/RequireLogin';
import { platformName } from '../solves/solveText';
import { addMonths, formatMonth, weeksOf } from '../stats/month';
import { useStats, type Stats } from '../stats/queries';
import { resultLabel, type DayLabel } from '../studies/myDay';
import { Mark } from '../studies/WeekRoster';
import { resultMark } from '../studies/week';
import { parseStudyId, useStudyDetail } from '../studies/queries';
import { DAYS_OF_WEEK, formatStudyDay } from '../studies/ruleText';
import { StudyHeader } from '../studies/StudyHeader';
import { StudyNotFound } from '../studies/StudyNotFound';

type Study = Schemas['StudyDetailResponse'];
type CalendarDay = Schemas['CalendarDayResponse'];

const TITLE = '기록';

const NOT_JUDGED_LABELS: Record<NonNullable<CalendarDay['notJudgedReason']>, string> = {
  BEFORE_JUDGING: '가입 전',
  AFTER_LEAVING: '나간 뒤',
  OUTSIDE_SEASON: '기수 밖',
};

/**
 * 기록·통계 (화면 13, `/studies/{id}/stats`, 다른 멤버는 `?user={번호}`. 경로는 사람이 정함 2026-12-23 S26 세션): 스트릭, 한 달 달력,
 * 플랫폼 분포. 한 번에 한 사람 것만 보인다. 멤버끼리 견주거나 순위를 매기지 않는다 (product.md 2.4).
 */
export function StudyStatsPage() {
  return (
    <RequireLogin title={TITLE} reason="기록은 스터디 멤버만 볼 수 있어요. 먼저 로그인해요.">
      <StudyStats />
    </RequireLogin>
  );
}

function StudyStats() {
  const studyId = parseStudyId(useParams().studyId);
  const user = useSearchParams()[0].get('user');
  const detail = useStudyDetail(studyId ?? 0, studyId !== null);
  if (studyId === null || (detail.error instanceof ApiError && detail.error.status === 404)) {
    return <StudyNotFound title={TITLE} />;
  }
  if (detail.isLoadingError) {
    return (
      <section className="page">
        <h1>{TITLE}</h1>
        <ErrorNotice error={detail.error} fallback="스터디 정보를 불러오지 못했어요. 잠시 뒤 다시 열어 주세요." />
      </section>
    );
  }
  if (detail.data === undefined) {
    return <Loading />;
  }
  return (
    <section className="page stats">
      <StudyHeader study={detail.data} current={user === null ? 'stats' : 'member-stats'} />
      {/* 멤버를 바꾸면 앞 멤버의 달을 이어 쓰지 않게 새로 그린다 */}
      <MemberStats key={user} study={detail.data} user={user} />
    </section>
  );
}

function MemberStats({ study, user }: { study: Study; user: string | null }) {
  // 사용자 번호도 스터디 번호처럼 양의 정수다. 아니면 조회하지 않는다
  const userId = user === null ? null : parseStudyId(user);
  const valid = user === null || userId !== null;
  const [month, setMonth] = useState<string | null>(null);
  const stats = useStats(study.id, userId, null, valid);
  // 이번 달(null)이면 위와 같은 조회다
  const picked = useStats(study.id, userId, month, valid);
  const meId = useMe().data?.id;
  // 보던 멤버가 나가면 어느 달의 조회든 null(404)이 온다. 받아 둔 다른 달이 있어도 모두 감춘다: 지금 멤버의 기록만 보인다 (CodeRabbit 리뷰)
  if (!valid || stats.data === null || picked.data === null) {
    return (
      <p className="notice notice-error" role="alert">
        이 스터디의 멤버를 찾을 수 없어요.
      </p>
    );
  }
  if (stats.isLoadingError) {
    return <ErrorNotice error={stats.error} fallback="기록을 불러오지 못했어요. 잠시 뒤 다시 열어 주세요." />;
  }
  if (stats.data === undefined) {
    return <Loading />;
  }
  const { login, avatarUrl, currentStreak, longestStreak, platforms, calendar } = stats.data;
  return (
    <>
      {stats.isRefetchError ? (
        <StaleNotice
          text="기록을 새로 불러오지 못했어요. 아래는 마지막으로 받은 내용이라 지금과 다를 수 있어요."
          onRetry={() => {
            void stats.refetch();
          }}
          retrying={stats.isFetching}
        />
      ) : null}
      <div className="stats-owner">
        {avatarUrl != null ? (
          <img className="avatar" src={avatarUrl} alt="" width={32} height={32} />
        ) : (
          <span className="avatar avatar-empty" aria-hidden="true" />
        )}
        <span>
          <span className="member-login">{login}</span>
          {stats.data.userId === meId ? null : '의 기록'}
        </span>
        {stats.data.userId === meId ? <span className="badge">나</span> : null}
      </div>
      <section className="stack" aria-labelledby="streak-heading">
        <h2 id="streak-heading">스트릭</h2>
        <dl className="streaks">
          <div>
            <dt>지금</dt>
            <dd>{`${String(currentStreak)}일`}</dd>
          </div>
          <div>
            <dt>가장 긴</dt>
            <dd>{`${String(longestStreak)}일`}</dd>
          </div>
        </dl>
        <p className="muted">성공한 날을 세고, 실패하면 끊겨요. 쉬는 날, 면제권을 쓴 날, 기수 밖인 날은 건너뛰어요.</p>
      </section>
      <MonthCalendar current={calendar} month={month} onMonthChange={setMonth} picked={picked} />
      <Platforms platforms={platforms} />
    </>
  );
}

/**
 * 한 달 달력. 스트릭·플랫폼은 달과 상관없어서, 다른 달을 받지 못해도 이 칸에만 알린다.
 *
 * @param current 이번 달
 * @param month 고른 달. null이면 이번 달
 * @param picked 고른 달의 조회. null(404)은 부르는 쪽이 먼저 거른다
 */
function MonthCalendar({
  current,
  month,
  onMonthChange,
  picked,
}: {
  current: Stats['calendar'];
  month: string | null;
  onMonthChange: (month: string | null) => void;
  picked: ReturnType<typeof useStats>;
}) {
  const shown = month ?? current.month;
  const move = (months: number) => {
    const next = addMonths(shown, months);
    // 이번 달은 처음 받은 기록과 같은 조회다
    onMonthChange(next === current.month ? null : next);
  };
  return (
    <section className="stack" aria-labelledby="calendar-heading">
      <div className="section-head">
        <h2 id="calendar-heading">{formatMonth(shown)}</h2>
        <div className="actions">
          <button
            type="button"
            className="button button-quiet"
            onClick={() => {
              move(-1);
            }}
            disabled={shown <= current.firstMonth}
          >
            이전 달
          </button>
          <button
            type="button"
            className="button button-quiet"
            onClick={() => {
              move(1);
            }}
            disabled={shown >= current.month}
          >
            다음 달
          </button>
        </div>
      </div>
      {/* 이번 달은 위의 기록과 같은 조회라 그쪽 안내로 충분하다 */}
      {month !== null && picked.isRefetchError ? (
        <StaleNotice
          text={`${formatMonth(shown)} 기록을 새로 불러오지 못했어요. 아래는 마지막으로 받은 내용이라 지금과 다를 수 있어요.`}
          onRetry={() => {
            void picked.refetch();
          }}
          retrying={picked.isFetching}
        />
      ) : null}
      {picked.isLoadingError ? (
        <StaleNotice
          text={`${formatMonth(shown)} 기록을 불러오지 못했어요.`}
          onRetry={() => {
            void picked.refetch();
          }}
          retrying={picked.isFetching}
        />
      ) : picked.data == null ? (
        <Loading />
      ) : (
        <CalendarTable days={picked.data.calendar.days} today={picked.data.calendar.today} />
      )}
    </section>
  );
}

function CalendarTable({ days, today }: { days: CalendarDay[]; today: string }) {
  return (
    <>
      <table className="calendar" aria-labelledby="calendar-heading">
        <thead>
          <tr>
            {DAYS_OF_WEEK.map((day) => (
              <th key={day.value} scope="col">
                {day.label}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {weeksOf(days).map((week, index) => (
            <tr key={week.find((day) => day !== null)?.studyDay ?? index}>
              {week.map((day, weekday) =>
                day === null ? <td key={weekday} /> : <DayCell key={day.studyDay} day={day} isToday={day.studyDay === today} />,
              )}
            </tr>
          ))}
        </tbody>
      </table>
      {days.some((day) => day.notJudgedReason === 'BEFORE_JUDGING') ? (
        <p className="hint">가입한 다음 날부터, 기수 안의 날만 판정해요.</p>
      ) : null}
    </>
  );
}

/** 하루. 출석부와 같은 도장을 찍는다. 도장은 꾸밈이고, 결과 이름은 읽기 도구에 글자로 남긴다. 도장이 없는 날은 글자가 보인다. */
function DayCell({ day, isToday }: { day: CalendarDay; isToday: boolean }) {
  const { label, tone } = labelOf(day);
  const mark = day.result != null ? resultMark(day.result) : null;
  // 쉬는 날은 도장이 없고 빗금에 글자를 적는다
  const stamped = mark !== null && mark !== 'rest';
  return (
    <td
      className={`calendar-day-${mark ?? 'none'}${isToday ? ' calendar-today' : ''}`}
      aria-current={isToday ? 'date' : undefined}
    >
      <time dateTime={day.studyDay} aria-label={formatStudyDay(day.studyDay)}>
        {Number(day.studyDay.slice(-2))}
      </time>
      {stamped ? <Mark kind={mark} /> : null}
      <span className={stamped ? 'visually-hidden' : `calendar-mark calendar-${tone}`}>{label}</span>
    </td>
  );
}

function labelOf(day: CalendarDay): Pick<DayLabel, 'label' | 'tone'> {
  if (day.result != null) {
    return resultLabel(day.result);
  }
  return { label: day.notJudgedReason != null ? NOT_JUDGED_LABELS[day.notJudgedReason] : '판정 전', tone: 'neutral' };
}

/** 플랫폼 분포: 이 스터디에서 센 풀이 모두 (사람이 정함 2026-12-23 S26 세션 "분포는 누적"). */
function Platforms({ platforms }: { platforms: Stats['platforms'] }) {
  const total = platforms.reduce((sum, row) => sum + row.count, 0);
  return (
    <section className="stack" aria-labelledby="platform-heading">
      <h2 id="platform-heading">플랫폼</h2>
      {platforms.length === 0 ? (
        <div className="empty">
          <p>아직 이 스터디에서 센 풀이가 없어요.</p>
        </div>
      ) : (
        <>
          <ul className="platforms" aria-labelledby="platform-heading">
            {platforms.map((row) => (
              <li key={row.platform}>
                <span className="platform-name">{platformName(row.platform)}</span>
                <span>{`${String(row.count)}문제`}</span>
                <span className="muted">{`${String(Math.round((row.count / total) * 100))}%`}</span>
              </li>
            ))}
          </ul>
          <p className="muted">이 스터디에서 지금까지 센 풀이예요. 인정된 수동 인증도 들어가요.</p>
        </>
      )}
    </section>
  );
}
