import type { AdminUserResponse, DeactivationResponse } from '@eduhub/api-client';

export type UserAction = 'deactivate' | 'activate' | 'self';

/** 행에서 보여 줄 동작. 본인 계정은 비활성화할 수 없다(서버 U002와 이중 방어). */
export function actionOf(user: Pick<AdminUserResponse, 'id' | 'active'>, myId?: number): UserAction {
  if (myId !== undefined && user.id === myId) return 'self';
  return user.active ? 'deactivate' : 'activate';
}

export function roleLabel(role?: string): string {
  if (role === 'ADMIN') return '관리자';
  if (role === 'EMPLOYEE') return '임직원';
  return role ?? '';
}

export function deactivationMessage(name: string, r: DeactivationResponse): string {
  return `${name}님을 비활성화했습니다. 확정 ${r.cancelledConfirmed ?? 0}건·대기 ${r.cancelledWaiting ?? 0}건 취소, `
    + `시작했거나 종료된 회차 ${r.keptStarted ?? 0}건은 그대로 둡니다.`;
}
