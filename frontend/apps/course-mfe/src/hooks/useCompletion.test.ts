import { act, renderHook, waitFor } from '@testing-library/react';
import type { CompletionResponse } from '@eduhub/api-client';
import { adminEnrollmentApi } from '../api/courseApi';
import { getToken, saveToken } from '../auth/adminSession';
import { useCompletion } from './useCompletion';

jest.mock('../api/courseApi', () => ({ adminEnrollmentApi: { complete: jest.fn() } }));
const complete = adminEnrollmentApi.complete as jest.Mock;

const okResponse: { data: CompletionResponse } = { data: { completed: [1, 2], failed: [] } };

beforeEach(() => {
  complete.mockReset();
  sessionStorage.clear();
});

test('요청 본문을 { employeeIds }로 보내고 응답을 돌려준다', async () => {
  complete.mockResolvedValue(okResponse);
  const { result } = renderHook(() => useCompletion(jest.fn()));

  let returned: unknown;
  await act(async () => {
    returned = await result.current.complete(7, [1, 2]);
  });

  expect(complete).toHaveBeenCalledWith(7, { employeeIds: [1, 2] });
  expect(returned).toBe(okResponse.data);
  expect(result.current.error).toBeUndefined();
});

test('409 실패는 null을 돌려주고 서버 메시지를 error로 둔다', async () => {
  const onAuthError = jest.fn();
  complete.mockRejectedValue({ response: { status: 409, data: { message: '회차가 아직 시작되지 않았습니다.' } } });
  const { result } = renderHook(() => useCompletion(onAuthError));

  let returned: unknown;
  await act(async () => {
    returned = await result.current.complete(7, [1]);
  });

  expect(returned).toBeNull();
  expect(result.current.error).toBe('회차가 아직 시작되지 않았습니다.');
  expect(onAuthError).not.toHaveBeenCalled();
});

test('메시지가 없으면 기본 메시지', async () => {
  complete.mockRejectedValue(new Error(''));
  const { result } = renderHook(() => useCompletion(jest.fn()));

  await act(async () => {
    await result.current.complete(7, [1]);
  });

  expect(result.current.error).toBe('수료 처리하지 못했습니다.');
});

test.each([401, 403])('%i이면 토큰을 지우고 onAuthError를 1회 부른다', async (status) => {
  saveToken('t');
  const onAuthError = jest.fn();
  complete.mockRejectedValue({ response: { status, data: { message: 'x' } } });
  const { result } = renderHook(() => useCompletion(onAuthError));

  let returned: unknown;
  await act(async () => {
    returned = await result.current.complete(7, [1]);
  });

  expect(returned).toBeNull();
  expect(getToken()).toBeNull();
  expect(onAuthError).toHaveBeenCalledTimes(1);
});

test('진행 중 재호출은 undefined를 돌려주고 API는 1회만 부르며, 끝나면 다시 호출할 수 있다', async () => {
  let resolveInFlight: (v: unknown) => void = () => {};
  complete.mockImplementationOnce(() => new Promise((r) => { resolveInFlight = r; }));
  const { result } = renderHook(() => useCompletion(jest.fn()));

  let first: Promise<unknown> = Promise.resolve();
  act(() => {
    first = result.current.complete(7, [1]);
  });
  await waitFor(() => expect(result.current.pending).toBe(true));

  let second: unknown = 'unset';
  await act(async () => {
    second = await result.current.complete(7, [1]);
  });
  expect(second).toBeUndefined();
  expect(complete).toHaveBeenCalledTimes(1);
  expect(result.current.pending).toBe(true);

  await act(async () => {
    resolveInFlight(okResponse);
    await first;
  });
  expect(result.current.pending).toBe(false);

  complete.mockResolvedValueOnce(okResponse);
  await act(async () => {
    await result.current.complete(7, [2]);
  });
  expect(complete).toHaveBeenCalledTimes(2);
});

test('시작 시 error를 비우고 clearError로도 비울 수 있다', async () => {
  complete.mockRejectedValueOnce({ response: { status: 409, data: { message: '실패' } } });
  complete.mockResolvedValueOnce(okResponse);
  const { result } = renderHook(() => useCompletion(jest.fn()));
  await act(async () => {
    await result.current.complete(7, [1]);
  });
  expect(result.current.error).toBe('실패');

  await act(async () => {
    await result.current.complete(7, [1]);
  });
  expect(result.current.error).toBeUndefined();

  complete.mockRejectedValueOnce({ response: { status: 409, data: { message: '실패2' } } });
  await act(async () => {
    await result.current.complete(7, [1]);
  });
  act(() => result.current.clearError());
  expect(result.current.error).toBeUndefined();
});

test('일부 실패 응답(failed)도 성공 응답으로 그대로 돌려준다', async () => {
  const partial: { data: CompletionResponse } = {
    data: { completed: [1], failed: [{ employeeId: 2, reason: 'ALREADY_COMPLETED' }] },
  };
  complete.mockResolvedValue(partial);
  const { result } = renderHook(() => useCompletion(jest.fn()));

  let returned: unknown;
  await act(async () => {
    returned = await result.current.complete(7, [1, 2]);
  });

  expect(returned).toBe(partial.data);
  expect(result.current.error).toBeUndefined();
});

test('실패 직후 다시 호출하면 API를 부른다', async () => {
  complete.mockRejectedValueOnce({ response: { status: 500, data: { message: '오류' } } });
  complete.mockResolvedValueOnce(okResponse);
  const { result } = renderHook(() => useCompletion(jest.fn()));
  await act(async () => {
    await result.current.complete(7, [1]);
  });

  let returned: unknown;
  await act(async () => {
    returned = await result.current.complete(7, [1]);
  });

  expect(complete).toHaveBeenCalledTimes(2);
  expect(returned).toBe(okResponse.data);
});

test('무시된 호출은 error를 바꾸지 않는다', async () => {
  let resolveInFlight: (v: unknown) => void = () => {};
  complete.mockRejectedValueOnce({ response: { status: 409, data: { message: '이전 오류' } } });
  complete.mockImplementationOnce(() => new Promise((r) => { resolveInFlight = r; }));
  const { result } = renderHook(() => useCompletion(jest.fn()));
  await act(async () => {
    await result.current.complete(7, [1]);
  });
  expect(result.current.error).toBe('이전 오류');

  let pendingCall: Promise<unknown> = Promise.resolve();
  act(() => {
    pendingCall = result.current.complete(7, [1]);
  });
  // 진행 중인 호출이 시작 시 error를 비운다
  await waitFor(() => expect(result.current.error).toBeUndefined());
  await act(async () => {
    await result.current.complete(7, [1]);
  });
  expect(result.current.error).toBeUndefined();

  await act(async () => {
    resolveInFlight(okResponse);
    await pendingCall;
  });
});
