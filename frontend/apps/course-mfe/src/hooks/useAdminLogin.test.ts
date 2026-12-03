import { act, renderHook } from '@testing-library/react';
import { useSession } from '@eduhub/common';
import { useAdminLogin } from './useAdminLogin';

jest.mock('@eduhub/common', () => ({
  ...jest.requireActual('@eduhub/common'),
  useSession: jest.fn(),
}));
const sessionLogin = jest.fn();
const sessionLogout = jest.fn();

beforeEach(() => {
  sessionLogin.mockReset();
  sessionLogout.mockReset().mockResolvedValue(undefined);
  (useSession as jest.Mock).mockReturnValue({ login: sessionLogin, logout: sessionLogout });
});

test('ADMIN 역할이면 true (로그아웃하지 않는다)', async () => {
  sessionLogin.mockResolvedValue({ employeeId: 1, name: 'n', role: 'ADMIN' });
  const { result } = renderHook(() => useAdminLogin());

  let ok: boolean | undefined;
  await act(async () => {
    ok = await result.current.login('admin@eduhub.local', 'pw');
  });

  expect(ok).toBe(true);
  expect(sessionLogin).toHaveBeenCalledWith('admin@eduhub.local', 'pw');
  expect(sessionLogout).not.toHaveBeenCalled();
  expect(result.current.error).toBeUndefined();
});

test('EMPLOYEE 역할이면 로그아웃하고 안내', async () => {
  sessionLogin.mockResolvedValue({ employeeId: 2, name: 'n', role: 'EMPLOYEE' });
  const { result } = renderHook(() => useAdminLogin());

  let ok: boolean | undefined;
  await act(async () => {
    ok = await result.current.login('x@eduhub.local', 'pw');
  });

  expect(ok).toBe(false);
  expect(sessionLogout).toHaveBeenCalledTimes(1);
  expect(result.current.error).toBe('관리자만 사용할 수 있습니다');
});

test('401이면 서버 메시지를 오류로 돌려준다', async () => {
  sessionLogin.mockRejectedValue({ response: { status: 401, data: { message: '이메일 또는 비밀번호가 올바르지 않습니다.' } } });
  const { result } = renderHook(() => useAdminLogin());

  let ok: boolean | undefined;
  await act(async () => {
    ok = await result.current.login('a@b.c', 'bad');
  });

  expect(ok).toBe(false);
  expect(result.current.error).toBe('이메일 또는 비밀번호가 올바르지 않습니다.');
});

test('요청 중 두 번째 호출은 무시한다 (API 1회)', async () => {
  let resolve: (v: unknown) => void = () => {};
  sessionLogin.mockImplementation(() => new Promise((r) => { resolve = r; }));
  const { result } = renderHook(() => useAdminLogin());

  let first: Promise<boolean> | undefined;
  let second: boolean | undefined;
  await act(async () => {
    first = result.current.login('admin@eduhub.local', 'pw');
    second = await result.current.login('admin@eduhub.local', 'pw');
  });
  expect(second).toBe(false);
  expect(sessionLogin).toHaveBeenCalledTimes(1);

  await act(async () => {
    resolve({ employeeId: 1, name: 'n', role: 'ADMIN' });
    expect(await first).toBe(true);
  });
});
