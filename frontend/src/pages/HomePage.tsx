import { useMe } from '../auth/useMe';
import { ErrorNotice, Loading } from '../components/Notice';
import { LandingPage } from './LandingPage';
import { MyStudiesPage } from './MyStudiesPage';

/** 홈 (/). 로그인 뒤 서버가 보내는 곳이다 (api.md 4.5). 로그인하지 않았으면 랜딩(화면 1), 했으면 내 스터디(화면 2). */
export function HomePage() {
  const me = useMe();
  if (me.isPending) {
    return <Loading />;
  }
  if (me.isError) {
    return <ErrorNotice error={me.error} fallback="정보를 불러오지 못했어요. 잠시 뒤 다시 열어 주세요." />;
  }
  return me.data ? <MyStudiesPage me={me.data} /> : <LandingPage />;
}
