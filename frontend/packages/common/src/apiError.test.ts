import { isAuthError, messageOf, statusOf } from './apiError';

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

test('403은 오류 코드가 G003(권한 부족)이든 A002(CSRF 실패)든 인증 오류다', () => {
  expect(isAuthError({ response: { status: 403, data: { code: 'G003' } } })).toBe(true);
  expect(isAuthError({ response: { status: 403, data: { code: 'A002' } } })).toBe(true);
});

test('statusOf는 응답 상태 코드를 돌려주고 응답이 없으면 undefined', () => {
  expect(statusOf(withStatus(409))).toBe(409);
  expect(statusOf(new Error('x'))).toBeUndefined();
  expect(isAuthError(new Error('Network Error'))).toBe(false);
});
