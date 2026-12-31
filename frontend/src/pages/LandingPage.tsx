import { Link, useSearchParams } from 'react-router';
import { LOGIN_URL } from '../api/client';
import { GoalCells } from '../studies/GoalCells';
import { progressText } from '../studies/myDay';

/** 로그인할 때 GitHub에서 받는 정보 (product.md 2.5 전환 깔때기 '랜딩에 받는 정보 표시', 화면 1). */
export const RECEIVED_INFO = 'GitHub ID·이름·프로필 사진';

/** 랜딩 (화면 1, product.md 2.6): 한 줄 소개, 로그인, 받는 정보, 개인정보처리방침 링크. 옆에 오늘 현황의 예시를 둔다. */
export function LandingPage() {
  const [searchParams] = useSearchParams();
  return (
    <section className="landing">
      <div className="landing-intro">
        <h1 className="landing-title">풀기만 하면 인증·알림·정산은 봇이 하는 코딩테스트 스터디 서비스</h1>
        <ol className="landing-steps" aria-label="하루 흐름">
          <li>어느 플랫폼에서든 풀고 GitHub에 커밋하면 자동으로 인증해요.</li>
          <li>마감 전에는 아직 못 푼 사람에게만 알려요.</li>
          <li>마감 뒤에는 매일 판정해요. 방장은 공유 버튼만 눌러요.</li>
        </ol>
        {searchParams.has('login_error') ? (
          <p className="notice notice-error" role="alert">
            GitHub로 로그인하지 못했어요. 다시 시도해 주세요.
          </p>
        ) : null}
        <a className="button button-primary button-large" href={LOGIN_URL}>
          GitHub로 로그인
        </a>
        <p className="landing-consent">
          받는 정보: {RECEIVED_INFO}뿐이에요. <Link to="/privacy">개인정보처리방침</Link>
        </p>
      </div>
      <ExampleDay />
    </section>
  );
}

/** 오늘 현황(화면 6)이 어떻게 보이는지 알리는 예시. 실제 스터디의 자료가 아니라 여기 적은 값이다. */
const EXAMPLE = [
  { name: '지우', solved: 2, state: '완료', tone: 'good' },
  { name: '민재', solved: 1, state: '남음', tone: 'warn' },
  { name: '서연', solved: 2, state: '완료', tone: 'good' },
  { name: '도윤', solved: 0, state: '남음', tone: 'warn' },
] as const;
const EXAMPLE_GOAL = 2;

function ExampleDay() {
  return (
    <figure className="example-day">
      <figcaption>
        하루 {EXAMPLE_GOAL}문제 스터디의 오늘 현황 <span className="muted">(예시)</span>
      </figcaption>
      <ul>
        {EXAMPLE.map((member) => (
          <li key={member.name}>
            <span className="example-name">{member.name}</span>
            <GoalCells solved={member.solved} goal={EXAMPLE_GOAL} />
            <span className={`status status-${member.tone}`}>{member.state}</span>
            <span className="example-count">{progressText(member.solved, EXAMPLE_GOAL)}</span>
          </li>
        ))}
      </ul>
      <p className="muted">마감 전 알림은 민재와 도윤에게만 가요.</p>
    </figure>
  );
}
