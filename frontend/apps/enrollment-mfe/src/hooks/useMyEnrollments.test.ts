import { act, renderHook, waitFor } from '@testing-library/react';
import { enrollmentApi } from '../api/enrollmentApi';
import { useMyEnrollments } from './useMyEnrollments';

jest.mock('../api/enrollmentApi', () => ({ enrollmentApi: { myEnrollments: jest.fn() } }));
const myEnrollments = enrollmentApi.myEnrollments as jest.Mock;

beforeEach(() => myEnrollments.mockReset().mockResolvedValue({ data: [{ enrollmentId: 1, sessionId: 5 }] }));

test('H4 status가 없으면 undefined로 조회한다', async () => {
  const { result } = renderHook(() => useMyEnrollments(undefined, jest.fn()));
  await waitFor(() => expect(result.current.loading).toBe(false));

  expect(myEnrollments).toHaveBeenCalledWith(undefined);
  expect(result.current.data).toHaveLength(1);
});

test('H4 status를 전달하고 바뀌면 다시 조회한다', async () => {
  const { result, rerender } = renderHook(({ s }) => useMyEnrollments(s, jest.fn()), {
    initialProps: { s: 'CONFIRMED' as 'CONFIRMED' | 'WAITING' },
  });
  await waitFor(() => expect(result.current.loading).toBe(false));
  expect(myEnrollments).toHaveBeenLastCalledWith('CONFIRMED');

  rerender({ s: 'WAITING' });
  await waitFor(() => expect(myEnrollments).toHaveBeenLastCalledWith('WAITING'));
});

test('H4 reload하면 다시 조회한다', async () => {
  const { result } = renderHook(() => useMyEnrollments(undefined, jest.fn()));
  await waitFor(() => expect(result.current.loading).toBe(false));

  act(() => result.current.reload());

  await waitFor(() => expect(myEnrollments).toHaveBeenCalledTimes(2));
});

test('H4 401이면 onAuthError를 부른다', async () => {
  myEnrollments.mockRejectedValue({ response: { status: 401, data: { message: '만료' } } });
  const onAuthError = jest.fn();
  const { result } = renderHook(() => useMyEnrollments(undefined, onAuthError));

  await waitFor(() => expect(result.current.loading).toBe(false));
  expect(onAuthError).toHaveBeenCalledTimes(1);
  expect(result.current.error).toBe('만료');
});

test('H4 status가 바뀌는 동안에는 이전 필터의 data가 보이지 않는다', async () => {
  let resolveWaiting: (v: unknown) => void = () => {};
  const { result, rerender } = renderHook(({ s }) => useMyEnrollments(s, jest.fn()), {
    initialProps: { s: 'CONFIRMED' as 'CONFIRMED' | 'WAITING' },
  });
  await waitFor(() => expect(result.current.loading).toBe(false));
  expect(result.current.data).toHaveLength(1);

  myEnrollments.mockReturnValueOnce(new Promise((r) => { resolveWaiting = r; }));
  rerender({ s: 'WAITING' });
  expect(result.current.data).toBeUndefined(); // 바뀐 첫 렌더부터
  expect(result.current.loading).toBe(true);

  await act(async () => resolveWaiting({ data: [{ enrollmentId: 2, sessionId: 6 }, { enrollmentId: 3, sessionId: 7 }] }));
  expect(result.current.loading).toBe(false);
  expect(result.current.data).toHaveLength(2);
});

test('H4 status 변경 뒤 실패해도 이전 필터의 data는 남지 않는다', async () => {
  const { result, rerender } = renderHook(({ s }) => useMyEnrollments(s, jest.fn()), {
    initialProps: { s: 'CONFIRMED' as 'CONFIRMED' | 'WAITING' },
  });
  await waitFor(() => expect(result.current.loading).toBe(false));

  myEnrollments.mockRejectedValueOnce({ response: { status: 500, data: { message: '서버 오류' } } });
  rerender({ s: 'WAITING' });
  await waitFor(() => expect(result.current.error).toBe('서버 오류'));
  expect(result.current.loading).toBe(false);
  expect(result.current.data).toBeUndefined();
});

test('H4 같은 status의 reload 중에는 data를 유지한다', async () => {
  const { result } = renderHook(() => useMyEnrollments('CONFIRMED', jest.fn()));
  await waitFor(() => expect(result.current.loading).toBe(false));

  myEnrollments.mockReturnValueOnce(new Promise(() => {})); // 응답이 오지 않는다
  act(() => result.current.reload());

  expect(result.current.loading).toBe(true);
  expect(result.current.data).toHaveLength(1);
});
