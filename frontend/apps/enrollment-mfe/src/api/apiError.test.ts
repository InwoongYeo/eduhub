import { isAuthError, messageOf, statusOf } from './apiError';

const withStatus = (status: number, message?: string) => ({ response: { status, data: { message } } });

test('isAuthError는 401과 403만 true', () => {
  expect(isAuthError(withStatus(401))).toBe(true);
  expect(isAuthError(withStatus(403))).toBe(true);
  expect(isAuthError(withStatus(409))).toBe(false);
});

test('isAuthError는 응답이 없는 오류(네트워크 오류)나 undefined면 false', () => {
  expect(isAuthError(new Error('Network Error'))).toBe(false);
  expect(isAuthError(undefined)).toBe(false);
});

test('statusOf·messageOf는 서버 응답에서 꺼내고 없으면 대체 값', () => {
  expect(statusOf(withStatus(409))).toBe(409);
  expect(statusOf(new Error('x'))).toBeUndefined();
  expect(messageOf(withStatus(409, '이미 신청했습니다'), '실패')).toBe('이미 신청했습니다');
  expect(messageOf(new Error('x'), '실패')).toBe('실패');
});
