import { isAuthError, messageOf } from './apiError';

const withStatus = (status?: number) => ({ response: { status } });

test('isAuthError는 401과 403만 true', () => {
  expect(isAuthError(withStatus(401))).toBe(true);
  expect(isAuthError(withStatus(403))).toBe(true);
  expect(isAuthError(withStatus(409))).toBe(false);
  expect(isAuthError(withStatus(500))).toBe(false);
  expect(isAuthError(withStatus(undefined))).toBe(false);
  expect(isAuthError({})).toBe(false);
  expect(isAuthError(undefined)).toBe(false);
});

test('messageOf는 서버 메시지가 있으면 쓰고 없거나 비면 fallback', () => {
  expect(messageOf({ response: { data: { message: '서버 메시지' } } }, 'fb')).toBe('서버 메시지');
  expect(messageOf({ response: { data: {} } }, 'fb')).toBe('fb');
  expect(messageOf({ response: { data: { message: '' } } }, 'fb')).toBe('fb');
  expect(messageOf(new Error('x'), 'fb')).toBe('fb');
});
