import { act, renderHook } from '@testing-library/react';
import { authApi } from '../api/enrollmentApi';
import { getToken } from '../auth/employeeSession';
import { useEmployeeLogin } from './useEmployeeLogin';

jest.mock('../api/enrollmentApi', () => ({ authApi: { login: jest.fn() } }));
const login = authApi.login as jest.Mock;

const jwt = (role: string) => {
  const enc = (o: object) => btoa(JSON.stringify(o)).replace(/=+$/, '');
  return `${enc({ alg: 'HS256' })}.${enc({ role })}.sig`;
};

beforeEach(() => {
  login.mockReset();
  sessionStorage.clear();
});

test('H1 EMPLOYEE 토큰이면 저장하고 true', async () => {
  const token = jwt('EMPLOYEE');
  login.mockResolvedValue({ data: { accessToken: token } });
  const { result } = renderHook(() => useEmployeeLogin());

  let ok: boolean | undefined;
  await act(async () => {
    ok = await result.current.login('e@eduhub.local', 'pw');
  });

  expect(ok).toBe(true);
  expect(login).toHaveBeenCalledWith({ email: 'e@eduhub.local', password: 'pw' });
  expect(getToken()).toBe(token);
  expect(result.current.error).toBeUndefined();
});

test('H1 ADMIN 토큰이면 저장하지 않고 안내', async () => {
  login.mockResolvedValue({ data: { accessToken: jwt('ADMIN') } });
  const { result } = renderHook(() => useEmployeeLogin());

  let ok: boolean | undefined;
  await act(async () => {
    ok = await result.current.login('a@eduhub.local', 'pw');
  });

  expect(ok).toBe(false);
  expect(getToken()).toBeNull();
  expect(result.current.error).toBe('임직원만 사용할 수 있습니다');
});

test('H1 401이면 서버 메시지를 오류로 돌려준다', async () => {
  login.mockRejectedValue({ response: { status: 401, data: { message: '이메일 또는 비밀번호가 올바르지 않습니다.' } } });
  const { result } = renderHook(() => useEmployeeLogin());

  let ok: boolean | undefined;
  await act(async () => {
    ok = await result.current.login('a@b.c', 'bad');
  });

  expect(ok).toBe(false);
  expect(getToken()).toBeNull();
  expect(result.current.error).toBe('이메일 또는 비밀번호가 올바르지 않습니다.');
});

test('H1 요청 중 두 번째 호출은 무시한다 (API 1회)', async () => {
  let resolve: (v: unknown) => void = () => {};
  login.mockImplementation(() => new Promise((r) => { resolve = r; }));
  const { result } = renderHook(() => useEmployeeLogin());

  let first: Promise<boolean> | undefined;
  let second: boolean | undefined;
  await act(async () => {
    first = result.current.login('e@eduhub.local', 'pw');
    second = await result.current.login('e@eduhub.local', 'pw');
  });
  expect(second).toBe(false);
  expect(login).toHaveBeenCalledTimes(1);

  await act(async () => {
    resolve({ data: { accessToken: jwt('EMPLOYEE') } });
    expect(await first).toBe(true);
  });
});
