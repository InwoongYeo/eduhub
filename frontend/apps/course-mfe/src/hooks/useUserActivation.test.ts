import { act, renderHook } from '@testing-library/react';
import { adminUserApi } from '../api/courseApi';
import { useUserActivation } from './useUserActivation';

jest.mock('../api/courseApi', () => ({ adminUserApi: { deactivate: jest.fn(), activate: jest.fn() } }));
const deactivate = adminUserApi.deactivate as jest.Mock;
const activate = adminUserApi.activate as jest.Mock;

beforeEach(() => {
  deactivate.mockReset();
  activate.mockReset();
});

test('UH2 비활성화에 성공하면 결과를 반환한다', async () => {
  const body = { userId: 2, active: false, cancelledConfirmed: 1, cancelledWaiting: 0, keptStarted: 0 };
  deactivate.mockResolvedValue({ data: body });
  const { result } = renderHook(() => useUserActivation());

  let returned;
  await act(async () => {
    returned = await result.current.deactivate(2);
  });

  expect(returned).toEqual({ ok: true, data: body });
  expect(deactivate).toHaveBeenCalledWith(2);
  expect(result.current.pendingId).toBeUndefined();
  expect(result.current.error).toBeUndefined();
});

test('활성화에 성공하면 사용자를 반환한다', async () => {
  const body = { id: 3, active: true };
  activate.mockResolvedValue({ data: body });
  const { result } = renderHook(() => useUserActivation());

  let returned;
  await act(async () => {
    returned = await result.current.activate(3);
  });

  expect(returned).toEqual({ ok: true, data: body });
});

test('404는 서버 메시지를 error로 둔다', async () => {
  activate.mockRejectedValue({ response: { status: 404, data: { message: '사용자를 찾을 수 없습니다.' } } });
  const { result } = renderHook(() => useUserActivation());

  await act(async () => {
    await result.current.activate(9);
  });

  expect(result.current.error).toBe('사용자를 찾을 수 없습니다.');
  expect(result.current.unauthorized).toBe(false);
});

test('409는 서버 메시지를 error로 두고 실패 결과를 반환한다', async () => {
  deactivate.mockRejectedValue({ response: { status: 409, data: { message: '자기 자신은 비활성화할 수 없습니다.' } } });
  const { result } = renderHook(() => useUserActivation());

  let returned;
  await act(async () => {
    returned = await result.current.deactivate(1);
  });

  expect(returned).toEqual({ ok: false, auth: false });
  expect(result.current.error).toBe('자기 자신은 비활성화할 수 없습니다.');
  expect(result.current.unauthorized).toBe(false);

  act(() => result.current.clearError());
  expect(result.current.error).toBeUndefined();
});

test('403이면 unauthorized', async () => {
  deactivate.mockRejectedValue({ response: { status: 403, data: { message: '권한 없음' } } });
  const { result } = renderHook(() => useUserActivation());

  let returned;
  await act(async () => {
    returned = await result.current.deactivate(2);
  });

  expect(returned).toEqual({ ok: false, auth: true });
  expect(result.current.unauthorized).toBe(true);
});

test('진행 중에는 pendingId가 그 사용자이고 같은 호출은 무시한다', async () => {
  let resolve: (v: unknown) => void = () => {};
  deactivate.mockReturnValue(new Promise((r) => { resolve = r; }));
  const { result } = renderHook(() => useUserActivation());

  let first!: Promise<unknown>;
  let second: unknown = 'unset';
  await act(async () => {
    first = result.current.deactivate(2);
    second = await result.current.deactivate(2);
  });

  expect(result.current.pendingId).toBe(2);
  expect(second).toBeUndefined();
  expect(deactivate).toHaveBeenCalledTimes(1);

  await act(async () => {
    resolve({ data: { userId: 2 } });
    await first;
  });
  expect(result.current.pendingId).toBeUndefined();
});
