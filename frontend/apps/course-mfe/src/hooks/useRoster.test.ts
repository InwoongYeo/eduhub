import { act, renderHook, waitFor } from '@testing-library/react';
import type { RosterResponse } from '@eduhub/api-client';
import { adminEnrollmentApi } from '../api/courseApi';
import { getToken, saveToken } from '../auth/adminSession';
import { useRoster } from './useRoster';

jest.mock('../api/courseApi', () => ({ adminEnrollmentApi: { roster: jest.fn() } }));
const roster = adminEnrollmentApi.roster as jest.Mock;

const rosterOf = (sessionId: number): { data: RosterResponse } => ({
  data: {
    sessionId,
    courseTitle: '과정',
    sessionNo: 1,
    startsAt: '2026-12-01T09:00:00',
    endsAt: '2026-12-01T18:00:00',
    location: '본사',
    sessionStatus: 'OPEN',
    capacity: 10,
    confirmedCount: 0,
    confirmed: [],
    waiting: [],
  },
});

beforeEach(() => {
  roster.mockReset();
  sessionStorage.clear();
});

test('sessionId가 없으면 조회하지 않는다', () => {
  const { result } = renderHook(() => useRoster(undefined, jest.fn()));

  expect(roster).not.toHaveBeenCalled();
  expect(result.current.data).toBeUndefined();
  expect(result.current.loading).toBe(false);
});

test('sessionId로 조회하고 data를 돌려준다', async () => {
  roster.mockResolvedValue(rosterOf(1));

  const { result } = renderHook(() => useRoster(1, jest.fn()));

  await waitFor(() => expect(result.current.loading).toBe(false));
  expect(roster).toHaveBeenCalledWith(1);
  expect(result.current.data?.sessionId).toBe(1);
});

test('실패하면 서버 메시지를 error로 돌려주고 인증 콜백은 부르지 않는다', async () => {
  const onAuthError = jest.fn();
  roster.mockRejectedValue({ response: { status: 404, data: { message: '회차를 찾을 수 없습니다.' } } });

  const { result } = renderHook(() => useRoster(1, onAuthError));

  await waitFor(() => expect(result.current.error).toBe('회차를 찾을 수 없습니다.'));
  expect(onAuthError).not.toHaveBeenCalled();
});

test('메시지가 없으면 기본 메시지', async () => {
  roster.mockRejectedValue(new Error(''));

  const { result } = renderHook(() => useRoster(1, jest.fn()));

  await waitFor(() => expect(result.current.error).toBe('명단을 불러오지 못했습니다.'));
});

test.each([401, 403])('%i이면 토큰을 지우고 onAuthError를 1회 부른다', async (status) => {
  saveToken('t');
  const onAuthError = jest.fn();
  roster.mockRejectedValue({ response: { status, data: { message: 'x' } } });

  const { result } = renderHook(() => useRoster(1, onAuthError));

  await waitFor(() => expect(result.current.loading).toBe(false));
  expect(getToken()).toBeNull();
  expect(onAuthError).toHaveBeenCalledTimes(1);
});

test('onAuthError가 매 렌더 새 함수여도 재조회하지 않는다', async () => {
  roster.mockResolvedValue(rosterOf(1));

  const { result, rerender } = renderHook(() => useRoster(1, () => {}));
  await waitFor(() => expect(result.current.loading).toBe(false));
  rerender();
  rerender();

  expect(roster).toHaveBeenCalledTimes(1);
});

test('sessionId가 바뀌면 이전 data를 숨기고 이전 응답은 무시한다', async () => {
  let resolveStaleResponse: (v: unknown) => void = () => {};
  roster.mockResolvedValueOnce(rosterOf(1));
  roster.mockImplementationOnce(() => new Promise((r) => { resolveStaleResponse = r; }));
  roster.mockResolvedValueOnce(rosterOf(3));

  const { result, rerender } = renderHook(({ id }) => useRoster(id, jest.fn()), { initialProps: { id: 1 } });
  await waitFor(() => expect(result.current.data).toBeDefined());

  rerender({ id: 2 });
  expect(result.current.data).toBeUndefined();

  rerender({ id: 3 });
  await waitFor(() => expect(result.current.data?.sessionId).toBe(3));
  await act(async () => resolveStaleResponse(rosterOf(2)));

  expect(result.current.data?.sessionId).toBe(3);
});

test('reload하면 다시 조회하고 그동안 기존 data를 유지한다', async () => {
  let resolveReloadResponse: (v: unknown) => void = () => {};
  roster.mockResolvedValueOnce(rosterOf(1));
  roster.mockImplementationOnce(() => new Promise((r) => { resolveReloadResponse = r; }));
  const { result } = renderHook(() => useRoster(1, jest.fn()));
  await waitFor(() => expect(result.current.data).toBeDefined());

  act(() => result.current.reload());

  await waitFor(() => expect(roster).toHaveBeenCalledTimes(2));
  expect(result.current.loading).toBe(true);
  expect(result.current.data).toBeDefined();
  await act(async () => resolveReloadResponse(rosterOf(1)));
  expect(result.current.loading).toBe(false);
});

test('sessionId 전환 직후 첫 렌더에서 loading true, error·data 없음', async () => {
  roster.mockRejectedValueOnce({ response: { status: 404, data: { message: '없음' } } });
  roster.mockImplementationOnce(() => new Promise(() => {}));
  const { result, rerender } = renderHook(({ id }) => useRoster(id, jest.fn()), { initialProps: { id: 1 } });
  await waitFor(() => expect(result.current.error).toBe('없음'));

  rerender({ id: 2 });

  expect(result.current.loading).toBe(true);
  expect(result.current.error).toBeUndefined();
  expect(result.current.data).toBeUndefined();
});

test('reload를 연속 호출하면 마지막 응답만 반영한다', async () => {
  let resolveFirstReload: (v: unknown) => void = () => {};
  let resolveSecondReload: (v: unknown) => void = () => {};
  roster.mockResolvedValueOnce(rosterOf(1));
  roster.mockImplementationOnce(() => new Promise((r) => { resolveFirstReload = r; }));
  roster.mockImplementationOnce(() => new Promise((r) => { resolveSecondReload = r; }));
  const { result } = renderHook(() => useRoster(1, jest.fn()));
  await waitFor(() => expect(result.current.data).toBeDefined());

  act(() => result.current.reload());
  await waitFor(() => expect(roster).toHaveBeenCalledTimes(2));
  act(() => result.current.reload());
  await waitFor(() => expect(roster).toHaveBeenCalledTimes(3));

  const latest = rosterOf(1);
  latest.data.confirmedCount = 5;
  const outdated = rosterOf(1);
  outdated.data.confirmedCount = 3;
  await act(async () => resolveSecondReload(latest));
  await act(async () => resolveFirstReload(outdated));

  expect(result.current.data?.confirmedCount).toBe(5);
});

test('reload가 실패하면 기존 data를 유지하고 error를 설정한다', async () => {
  roster.mockResolvedValueOnce(rosterOf(1));
  roster.mockRejectedValueOnce({ response: { status: 500, data: { message: '서버 오류' } } });
  const { result } = renderHook(() => useRoster(1, jest.fn()));
  await waitFor(() => expect(result.current.data).toBeDefined());

  act(() => result.current.reload());

  await waitFor(() => expect(result.current.error).toBe('서버 오류'));
  expect(result.current.data?.sessionId).toBe(1);
  expect(result.current.loading).toBe(false);
});
