import { act, render, renderHook, screen, waitFor } from '@testing-library/react';
import { StrictMode } from 'react';
import type { ReactNode } from 'react';
import { SessionProvider, useSession } from './SessionContext';
import * as session from './session';

jest.mock('./session');
const mocked = session as jest.Mocked<typeof session>;

const user = { employeeId: 1, name: '홍길동', role: 'EMPLOYEE' };
const wrapper = ({ children }: { children: ReactNode }) => <SessionProvider>{children}</SessionProvider>;

beforeEach(() => jest.resetAllMocks());

test('시작 me 200이면 authenticated', async () => {
  mocked.fetchMe.mockResolvedValue(user);
  const { result } = renderHook(() => useSession(), { wrapper });
  expect(result.current.status).toBe('loading');
  await waitFor(() => expect(result.current.status).toBe('authenticated'));
  expect(result.current.user).toEqual(user);
});

test('시작 me 401(null)이면 anonymous, 오류 없음', async () => {
  mocked.fetchMe.mockResolvedValue(null);
  const { result } = renderHook(() => useSession(), { wrapper });
  await waitFor(() => expect(result.current.status).toBe('anonymous'));
  expect(result.current.error).toBeUndefined();
});

test('시작 me 500이면 anonymous + error 메시지', async () => {
  mocked.fetchMe.mockRejectedValue({ response: { status: 500, data: { message: '서버 오류' } } });
  const { result } = renderHook(() => useSession(), { wrapper });
  await waitFor(() => expect(result.current.status).toBe('anonymous'));
  expect(result.current.error).toBe('서버 오류');
});

function deferred<T>() {
  let resolve!: (v: T) => void;
  let reject!: (e: unknown) => void;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

test('시작 me 5xx(메시지 없음)·네트워크 오류는 기본 문구', async () => {
  mocked.fetchMe.mockRejectedValueOnce({ response: { status: 503 } });
  const first = renderHook(() => useSession(), { wrapper });
  await waitFor(() => expect(first.result.current.status).toBe('anonymous'));
  expect(first.result.current.error).toBe('세션 확인에 실패했습니다.');

  mocked.fetchMe.mockRejectedValueOnce(new Error('Network Error'));
  const second = renderHook(() => useSession(), { wrapper });
  await waitFor(() => expect(second.result.current.status).toBe('anonymous'));
  expect(second.result.current.error).toBe('세션 확인에 실패했습니다.');
});

test('StrictMode: 첫 호출 응답이 둘째 뒤에 와도 상태를 덮지 않는다', async () => {
  const d1 = deferred<typeof user | null>();
  const d2 = deferred<typeof user | null>();
  mocked.fetchMe.mockReturnValueOnce(d1.promise).mockReturnValueOnce(d2.promise);
  const { result } = renderHook(() => useSession(), {
    wrapper: ({ children }) => (
      <StrictMode>
        <SessionProvider>{children}</SessionProvider>
      </StrictMode>
    ),
  });
  expect(mocked.fetchMe).toHaveBeenCalledTimes(2);
  await act(async () => d2.resolve(user));
  expect(result.current.status).toBe('authenticated');
  await act(async () => d1.resolve(null));
  expect(result.current.status).toBe('authenticated');
  expect(result.current.user).toEqual(user);
});

test('언마운트 뒤 늦은 시작 응답은 경고 없이 무시된다', async () => {
  const d = deferred<typeof user | null>();
  mocked.fetchMe.mockReturnValue(d.promise);
  const err = jest.spyOn(console, 'error').mockImplementation(() => {});
  const { unmount } = renderHook(() => useSession(), { wrapper });
  unmount();
  await act(async () => d.resolve(user));
  expect(err).not.toHaveBeenCalled();
  err.mockRestore();
});

test('경쟁: 늦은 시작 401이 방금 성공한 login을 덮지 않는다', async () => {
  const start = deferred<typeof user | null>();
  mocked.fetchMe.mockReturnValue(start.promise);
  mocked.loginSession.mockResolvedValue(user);
  const { result } = renderHook(() => useSession(), { wrapper });
  await act(() => result.current.login('a@b.c', 'pw'));
  expect(result.current.status).toBe('authenticated');
  await act(async () => start.resolve(null));
  expect(result.current.status).toBe('authenticated');
  expect(result.current.user).toEqual(user);
});

test('경쟁: 늦은 시작 오류도 login을 덮지 않는다', async () => {
  const start = deferred<typeof user | null>();
  mocked.fetchMe.mockReturnValue(start.promise);
  mocked.loginSession.mockResolvedValue(user);
  const { result } = renderHook(() => useSession(), { wrapper });
  await act(() => result.current.login('a@b.c', 'pw'));
  await act(async () => start.reject({ response: { status: 500 } }));
  expect(result.current.status).toBe('authenticated');
  expect(result.current.error).toBeUndefined();
});

test('경쟁: 늦은 시작 200이 logout 뒤 다시 authenticated로 만들지 않는다', async () => {
  const start = deferred<typeof user | null>();
  mocked.fetchMe.mockReturnValue(start.promise);
  mocked.logoutSession.mockResolvedValue();
  const { result } = renderHook(() => useSession(), { wrapper });
  await act(() => result.current.logout());
  expect(result.current.status).toBe('anonymous');
  await act(async () => start.resolve(user));
  expect(result.current.status).toBe('anonymous');
  expect(result.current.user).toBeUndefined();
});

test('경쟁: 늦은 시작 200이 markExpired 뒤 다시 authenticated로 만들지 않는다', async () => {
  const start = deferred<typeof user | null>();
  mocked.fetchMe.mockReturnValue(start.promise);
  const { result } = renderHook(() => useSession(), { wrapper });
  act(() => result.current.markExpired());
  await act(async () => start.resolve(user));
  expect(result.current.status).toBe('anonymous');
});

test('경쟁: login 두 번이면 마지막 것만 반영된다', async () => {
  const other = { employeeId: 2, name: '김철수', role: 'EMPLOYEE' };
  const d1 = deferred<typeof user>();
  const d2 = deferred<typeof user>();
  mocked.fetchMe.mockResolvedValue(null);
  mocked.loginSession.mockReturnValueOnce(d1.promise).mockReturnValueOnce(d2.promise);
  const { result } = renderHook(() => useSession(), { wrapper });
  await waitFor(() => expect(result.current.status).toBe('anonymous'));
  let p1!: Promise<unknown>;
  let p2!: Promise<unknown>;
  act(() => {
    p1 = result.current.login('a@b.c', 'pw');
    p2 = result.current.login('x@y.z', 'pw');
  });
  await act(async () => {
    d2.resolve(other);
    await p2;
  });
  await act(async () => {
    d1.resolve(user);
    await p1;
  });
  expect(result.current.user).toEqual(other);
});

test('login 실패는 기존 상태(authenticated)를 유지한다', async () => {
  mocked.fetchMe.mockResolvedValue(user);
  mocked.loginSession.mockRejectedValue({ response: { status: 401 } });
  const { result } = renderHook(() => useSession(), { wrapper });
  await waitFor(() => expect(result.current.status).toBe('authenticated'));
  await act(async () => {
    await result.current.login('a@b.c', 'bad').catch(() => {});
  });
  expect(result.current.status).toBe('authenticated');
  expect(result.current.user).toEqual(user);
});

test('login 성공이면 이전 error를 지운다', async () => {
  mocked.fetchMe.mockRejectedValue({ response: { status: 500 } });
  mocked.loginSession.mockResolvedValue(user);
  const { result } = renderHook(() => useSession(), { wrapper });
  await waitFor(() => expect(result.current.error).toBeDefined());
  await act(() => result.current.login('a@b.c', 'pw'));
  expect(result.current.status).toBe('authenticated');
  expect(result.current.error).toBeUndefined();
});

test('login 성공이면 authenticated', async () => {
  mocked.fetchMe.mockResolvedValue(null);
  mocked.loginSession.mockResolvedValue(user);
  const { result } = renderHook(() => useSession(), { wrapper });
  await waitFor(() => expect(result.current.status).toBe('anonymous'));
  await act(() => result.current.login('a@b.c', 'pw'));
  expect(mocked.loginSession).toHaveBeenCalledWith('a@b.c', 'pw');
  expect(result.current.status).toBe('authenticated');
  expect(result.current.user).toEqual(user);
});

test('login은 로그인한 사용자를 돌려준다', async () => {
  mocked.fetchMe.mockResolvedValue(null);
  mocked.loginSession.mockResolvedValue(user);
  const { result } = renderHook(() => useSession(), { wrapper });
  await waitFor(() => expect(result.current.status).toBe('anonymous'));
  let returned: unknown;
  await act(async () => {
    returned = await result.current.login('a@b.c', 'pw');
  });
  expect(returned).toEqual(user);
});

test('login 실패는 던지고 anonymous 유지', async () => {
  mocked.fetchMe.mockResolvedValue(null);
  const err = { response: { status: 401 } };
  mocked.loginSession.mockRejectedValue(err);
  const { result } = renderHook(() => useSession(), { wrapper });
  await waitFor(() => expect(result.current.status).toBe('anonymous'));
  await act(async () => {
    await expect(result.current.login('a@b.c', 'bad')).rejects.toBe(err);
  });
  expect(result.current.status).toBe('anonymous');
});

test('logout은 서버 호출 뒤 anonymous', async () => {
  mocked.fetchMe.mockResolvedValue(user);
  mocked.logoutSession.mockResolvedValue();
  const { result } = renderHook(() => useSession(), { wrapper });
  await waitFor(() => expect(result.current.status).toBe('authenticated'));
  await act(() => result.current.logout());
  expect(mocked.logoutSession).toHaveBeenCalledTimes(1);
  expect(result.current.status).toBe('anonymous');
  expect(result.current.user).toBeUndefined();
});

test('logout은 서버 호출이 reject돼도 anonymous', async () => {
  mocked.fetchMe.mockResolvedValue(user);
  mocked.logoutSession.mockRejectedValue(new Error('x'));
  const { result } = renderHook(() => useSession(), { wrapper });
  await waitFor(() => expect(result.current.status).toBe('authenticated'));
  await act(async () => {
    await result.current.logout().catch(() => {});
  });
  expect(result.current.status).toBe('anonymous');
});

test('markExpired는 두 번 불러도 anonymous', async () => {
  mocked.fetchMe.mockResolvedValue(user);
  const { result } = renderHook(() => useSession(), { wrapper });
  await waitFor(() => expect(result.current.status).toBe('authenticated'));
  act(() => result.current.markExpired());
  act(() => result.current.markExpired());
  expect(result.current.status).toBe('anonymous');
  expect(result.current.user).toBeUndefined();
});

test('Provider 밖의 useSession은 throw', () => {
  const err = jest.spyOn(console, 'error').mockImplementation(() => {});
  function Probe() {
    useSession();
    return <div>x</div>;
  }
  expect(() => render(<Probe />)).toThrow();
  expect(screen.queryByText('x')).toBeNull();
  err.mockRestore();
});
