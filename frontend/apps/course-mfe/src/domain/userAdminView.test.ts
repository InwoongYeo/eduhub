import { actionOf, deactivationMessage, roleLabel } from './userAdminView';

test('UV1 actionOf: 활성 타인은 deactivate, 비활성은 activate, 본인은 self', () => {
  expect(actionOf({ id: 2, active: true }, 1)).toBe('deactivate');
  expect(actionOf({ id: 3, active: false }, 1)).toBe('activate');
  expect(actionOf({ id: 1, active: true }, 1)).toBe('self');
  expect(actionOf({ id: 1, active: false }, 1)).toBe('self');
  expect(actionOf({ id: 2, active: true }, undefined)).toBe('deactivate');
});

test('roleLabel', () => {
  expect(roleLabel('ADMIN')).toBe('관리자');
  expect(roleLabel('EMPLOYEE')).toBe('임직원');
});

test('deactivationMessage는 건수 문구를 만든다', () => {
  expect(deactivationMessage('김사원', { userId: 2, active: false, cancelledConfirmed: 1, cancelledWaiting: 0, keptStarted: 1 }))
    .toBe('김사원님을 비활성화했습니다. 확정 1건·대기 0건 취소, 시작했거나 종료된 회차 1건은 그대로 둡니다.');
});
