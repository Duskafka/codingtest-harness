import { Link } from 'react-router';
import { formatStudyDay } from './ruleText';
import { dayMark, type MarkKind, type WeekDay } from './week';

/**
 * 출석부 칸에 찍는 도장 하나. 글자는 CSS가 그린다(styles.css .mark-*). 꾸밈이라 읽기 도구에는 감추니,
 * 결과 이름은 부르는 쪽이 따로 적는다.
 */
export function Mark({ kind }: { kind: MarkKind }) {
  if (kind === 'fail') {
    return (
      <svg className="mark-fail" viewBox="0 0 24 24" aria-hidden="true">
        <path d="M4.5 5.5C9 9 14.5 14.5 19.5 20M19 4C14.5 8.5 9 14 5 19.5" />
      </svg>
    );
  }
  return <span className={`mark mark-${kind}`} aria-hidden="true" />;
}

const columnClass = (base: string, day: WeekDay) => `${base}${day.shown ? ' week-shown' : ''}`;

/** 출석부의 머리줄: 요일과 날짜. 지난 날은 그날 상세로 간다. */
export function WeekHead({ studyId, week }: { studyId: number; week: readonly WeekDay[] }) {
  return (
    <nav className="week-head" aria-label="한 주 날짜">
      {week.map((day) => {
        const content = (
          <>
            <span>{day.weekday}</span> <span>{Number(day.date.slice(-2))}</span>
          </>
        );
        if (day.shown || !(day.past || day.today)) {
          return (
            <span key={day.date} className={columnClass('week-date', day)} aria-current={day.shown ? 'date' : undefined}>
              {content}
            </span>
          );
        }
        return (
          <Link
            key={day.date}
            className="week-date"
            to={day.today ? `/studies/${String(studyId)}/today` : `/studies/${String(studyId)}/days/${day.date}`}
          >
            {content}
          </Link>
        );
      })}
    </nav>
  );
}

/** 한 멤버의 월요일부터 일요일까지 일곱 칸. */
export function WeekCells({ week, userId }: { week: readonly WeekDay[]; userId: number }) {
  return (
    <div className="week-cells">
      {week.map((day) => (
        <WeekCell key={day.date} day={day} userId={userId} />
      ))}
    </div>
  );
}

function WeekCell({ day, userId }: { day: WeekDay; userId: number }) {
  const className = columnClass('week-cell', day);
  const date = formatStudyDay(day.date);
  if (day.failed) {
    return <span className={`${className} week-cell-unknown`} role="img" aria-label={`${date} 불러오지 못함`} />;
  }
  const member = day.day?.members.find((one) => one.userId === userId);
  if (day.day === undefined || member === undefined) {
    return day.restAhead ? (
      <span className={`${className} week-cell-rest`} role="img" aria-label={`${date} 쉬는 날`} />
    ) : (
      <span className={className} aria-hidden="true" />
    );
  }
  const { kind, count, label } = dayMark(member, day.day.dailyGoal);
  return (
    <span
      className={kind === 'rest' ? `${className} week-cell-rest` : className}
      role="img"
      aria-label={`${date} ${label}`}
      data-count={count ?? undefined}
    >
      {kind !== null && kind !== 'rest' ? <Mark kind={kind} /> : null}
    </span>
  );
}

/** 도장이 뜻하는 것. 드물게 나오는 두 표시(판정하지 않는 날, 받지 못한 날)는 이번 주에 있을 때만 적는다. */
export function WeekLegend({ week = [] }: { week?: readonly WeekDay[] }) {
  const skipped = week.some((one) => one.day?.members.some((member) => member.result == null && member.status === 'NOT_JUDGED'));
  return (
    <p className="week-legend">
      <span>
        <Mark kind="done" /> 성공
      </span>
      <span>
        <Mark kind="fail" /> 실패
      </span>
      <span>
        <Mark kind="ticket" /> 면제권
      </span>
      <span>
        <span className="legend-rest" aria-hidden="true" /> 쉬는 날
      </span>
      {skipped ? (
        <span>
          <Mark kind="skip" /> 판정하지 않는 날
        </span>
      ) : null}
      {week.some((one) => one.failed) ? <span>? 불러오지 못한 날</span> : null}
    </p>
  );
}
