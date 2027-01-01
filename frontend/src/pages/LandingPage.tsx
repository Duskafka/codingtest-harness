import { Link, useLocation, useSearchParams } from 'react-router';
import { LOGIN_URL } from '../api/client';
import { accountDeletedResult } from '../auth/accountDeleted';
import { ExternalLink } from '../components/ExternalLink';
import type { MarkKind } from '../studies/week';
import { Mark, WeekLegend } from '../studies/WeekRoster';
import { DAYS_OF_WEEK } from '../studies/ruleText';

/** 로그인할 때 GitHub에서 받는 정보 (product.md 2.5 전환 깔때기 '랜딩에 받는 정보 표시', 화면 1). */
export const RECEIVED_INFO = 'GitHub ID·이름·프로필 사진';

/** 랜딩 (화면 1, product.md 2.6): 한 줄 소개, 로그인, 받는 정보, 개인정보처리방침 링크. 표지 아래에 출석부의 예시를 둔다. */
export function LandingPage() {
  const [searchParams] = useSearchParams();
  const deleted = accountDeletedResult(useLocation().state);
  return (
    <section className="landing">
      <div className="landing-cover">
        <div className="name-label">
          <h1 className="landing-title">풀기만 하면 인증·알림·정산은 봇이 하는 코딩테스트 스터디 서비스</h1>
        </div>
        {deleted !== null ? (
          <div className="notice notice-good stack" role="status">
            <p>계정을 삭제했어요.</p>
            {deleted.manualRemovalUrl !== null ? (
              <p>
                GitHub에 studybot 앱이 남아 있을 수 있어요. 확인하고 직접 지워 주세요.{' '}
                <ExternalLink href={deleted.manualRemovalUrl}>GitHub에서 앱 지우기</ExternalLink>
              </p>
            ) : null}
          </div>
        ) : null}
        {searchParams.has('login_error') ? (
          <p className="notice notice-error" role="alert">
            GitHub로 로그인하지 못했어요. 다시 시도해 주세요.
          </p>
        ) : null}
        <a className="button button-cover button-large" href={LOGIN_URL}>
          GitHub로 로그인
        </a>
        <p className="landing-consent">
          받는 정보: {RECEIVED_INFO}뿐이에요. <Link to="/privacy">개인정보처리방침</Link>
        </p>
      </div>
      <ExampleWeek />
      <ol className="landing-steps" aria-label="하루 흐름">
        <li>어느 플랫폼에서든 풀고 GitHub에 커밋하면 자동으로 인증해요.</li>
        <li>마감 전에는 아직 못 푼 사람에게만 알려요.</li>
        <li>마감 뒤에는 매일 판정해요. 방장은 공유 버튼만 눌러요.</li>
      </ol>
    </section>
  );
}

/** 출석부(화면 6)가 어떻게 보이는지 알리는 예시. 실제 스터디의 자료가 아니라 여기 적은 값이다. 토요일이 오늘, 일요일이 쉬는 날이다. */
const EXAMPLE: readonly { name: string; days: readonly (MarkKind | null)[]; count?: string }[] = [
  { name: '지우', days: ['done', 'done', 'done', 'done', 'done', 'done'] },
  { name: '민재', days: ['done', 'fail', 'done', 'done', 'done', null], count: '1/2' },
  { name: '서연', days: ['done', 'done', 'ticket', 'done', 'done', 'done'] },
  { name: '도윤', days: ['fail', 'done', 'done', 'fail', 'done', null] },
];
const EXAMPLE_TODAY = 5;
const EXAMPLE_MARKS: Record<MarkKind, string> = { done: '성공', fail: '실패', ticket: '면제권', rest: '쉬는 날', skip: '판정하지 않는 날' };

function ExampleWeek() {
  return (
    <figure className="example-week">
      <figcaption>
        하루 2문제 스터디의 한 주 <span className="muted">(예시)</span>
      </figcaption>
      <table>
        <thead>
          <tr>
            <td />
            {DAYS_OF_WEEK.map((day, index) => (
              <th key={day.value} scope="col" className={index === EXAMPLE_TODAY ? 'week-date week-shown' : 'week-date'}>
                {day.label}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {EXAMPLE.map(({ name, days, count }) => (
            <tr key={name}>
              <th scope="row">{name}</th>
              {days.map((kind, index) => (
                <td key={DAYS_OF_WEEK[index]?.value} className={index === EXAMPLE_TODAY ? 'week-cell week-shown' : 'week-cell'}>
                  {kind !== null ? (
                    <>
                      <Mark kind={kind} />
                      <span className="visually-hidden">{EXAMPLE_MARKS[kind]}</span>
                    </>
                  ) : (
                    count
                  )}
                </td>
              ))}
              <td className="week-cell week-cell-rest">
                <span className="visually-hidden">쉬는 날</span>
              </td>
            </tr>
          ))}
        </tbody>
      </table>
      <WeekLegend />
      <p>오늘(토요일) 마감 전 알림은 민재와 도윤에게만 가요.</p>
    </figure>
  );
}
