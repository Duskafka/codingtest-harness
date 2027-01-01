import { Link } from 'react-router';

/** 로그인할 때 GitHub에서 받는 정보 (product.md 2.5 전환 깔때기 '랜딩에 받는 정보 표시', 화면 1). */
export const RECEIVED_INFO = 'GitHub ID·이름·프로필 사진';

/**
 * 로그인 버튼 아래에 두는 안내 (랜딩, 로그인 안내, 초대). 쓰면서 쌓이는 정보는 처리방침에 있으므로 '로그인할 때'로 좁혀 말한다.
 * 가입할 때 나이를 묻지 않아 가입할 수 있는 나이를 여기서 알린다 (처리방침 1장 '만 14세 미만').
 */
export function LoginConsent() {
  return (
    <p className="landing-consent">
      로그인할 때 받는 정보: {RECEIVED_INFO}뿐이에요. 만 14세 이상만 가입할 수 있어요. <Link to="/privacy">개인정보처리방침</Link>
    </p>
  );
}
