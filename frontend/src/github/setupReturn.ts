/**
 * GitHub App 설치나 레포 변경 뒤 돌아온 결과. 서버(GithubSetupController)는 state를 확인하면 `/?github_setup=ok`, 확인하지 못하면
 * (state 없음·만료·재사용, GitHub 설정에서 레포를 바꾸고 돌아온 경우 등) `/?github_setup=unverified`로 보낸다.
 * 화면은 레포 목록 API로 상태를 보여 준다 (사람이 정함, 2026-11-23 S07). 연결은 서명된 웹훅이 정하고 state는 연결을 정하지 않으므로
 * 화면은 두 값을 같게 다룬다 (에이전트 판단, S16 묶음 3 PR 판단 기록).
 */
export type GithubSetupResult = 'ok' | 'unverified';

export const GITHUB_SETUP_PARAM = 'github_setup';

export function githubSetupResult(value: string | null): GithubSetupResult | null {
  return value === 'ok' || value === 'unverified' ? value : null;
}

/** 홈이 GitHub 연결 화면으로 보낼 때 라우터 상태에 싣는 값. 이 값이 있으면 화면이 설치를 잠시 자동으로 다시 확인한다. */
export interface GithubSetupState {
  githubSetup: GithubSetupResult;
}

export function isBackFromGithubSetup(state: unknown): boolean {
  if (typeof state !== 'object' || state === null || !('githubSetup' in state)) {
    return false;
  }
  return githubSetupResult(typeof state.githubSetup === 'string' ? state.githubSetup : null) !== null;
}
