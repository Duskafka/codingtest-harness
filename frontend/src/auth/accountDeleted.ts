/** 계정을 삭제한 뒤 홈(랜딩)으로 넘기는 이동 상태 (5.16). */
export interface AccountDeletedState {
  /** GitHub App을 지우지 못했을 때 사용자가 직접 지울 곳. 할 일이 없으면 null. */
  accountDeleted: { manualRemovalUrl: string | null };
}

/** 이동 상태에서 삭제 결과를 꺼낸다. 삭제하고 온 것이 아니면 null. 이동 상태는 브라우저 기록에 남는 값이라 모양을 다시 본다. */
export function accountDeletedResult(state: unknown): AccountDeletedState['accountDeleted'] | null {
  const result = (state as Partial<AccountDeletedState> | null)?.accountDeleted;
  if (typeof result !== 'object' || (result as unknown) === null) {
    return null;
  }
  return { manualRemovalUrl: typeof result.manualRemovalUrl === 'string' ? result.manualRemovalUrl : null };
}
