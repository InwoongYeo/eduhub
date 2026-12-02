import { act, renderHook, waitFor } from '@testing-library/react';
import { courseApi, enrollmentApi } from '../api/enrollmentApi';
import { useCourseSessions } from './useCourseSessions';

jest.mock('../api/enrollmentApi', () => ({
  courseApi: { getCourse: jest.fn() },
  enrollmentApi: { myEnrollments: jest.fn() },
}));
const getCourse = courseApi.getCourse as jest.Mock;
const myEnrollments = enrollmentApi.myEnrollments as jest.Mock;

beforeEach(() => {
  getCourse.mockReset().mockResolvedValue({ data: { id: 1, title: '과정', sessions: [] } });
  myEnrollments.mockReset().mockResolvedValue({
    data: [
      { enrollmentId: 10, sessionId: 100, status: 'CONFIRMED' },
      { enrollmentId: 11, sessionId: 101, status: 'WAITING', waitingNo: 2 },
    ],
  });
});

test('H3 요청 2개를 보내고 sessionId로 Map을 만든다', async () => {
  const { result } = renderHook(() => useCourseSessions(1, jest.fn()));
  await waitFor(() => expect(result.current.loading).toBe(false));

  expect(getCourse).toHaveBeenCalledTimes(1);
  expect(getCourse).toHaveBeenCalledWith(1);
  expect(myEnrollments).toHaveBeenCalledTimes(1);
  expect(result.current.course?.id).toBe(1);
  expect(result.current.mineBySession.get(100)?.enrollmentId).toBe(10);
  expect(result.current.mineBySession.get(101)?.status).toBe('WAITING');
});

test('H3 reload하면 둘 다 다시 요청한다', async () => {
  const { result } = renderHook(() => useCourseSessions(1, jest.fn()));
  await waitFor(() => expect(result.current.loading).toBe(false));

  act(() => result.current.reload());

  await waitFor(() => expect(getCourse).toHaveBeenCalledTimes(2));
  expect(myEnrollments).toHaveBeenCalledTimes(2);
});

test('H3 onAuthError 콜백이 바뀌어도 재요청하지 않는다', async () => {
  const { result, rerender } = renderHook(({ cb }: { cb: () => void }) => useCourseSessions(1, cb), {
    initialProps: { cb: () => {} },
  });
  await waitFor(() => expect(result.current.loading).toBe(false));
  rerender({ cb: () => {} });

  expect(getCourse).toHaveBeenCalledTimes(1);
});

test('H3 403이면 onAuthError를 부른다', async () => {
  myEnrollments.mockRejectedValue({ response: { status: 403, data: { message: '권한 없음' } } });
  const onAuthError = jest.fn();
  const { result } = renderHook(() => useCourseSessions(1, onAuthError));

  await waitFor(() => expect(result.current.loading).toBe(false));
  expect(onAuthError).toHaveBeenCalledTimes(1);
  expect(result.current.error).toBe('권한 없음');
});

test('H3 courseId가 없으면 요청하지 않는다', () => {
  const { result } = renderHook(() => useCourseSessions(undefined, jest.fn()));

  expect(getCourse).not.toHaveBeenCalled();
  expect(myEnrollments).not.toHaveBeenCalled();
  expect(result.current.course).toBeUndefined();
  expect(result.current.loading).toBe(false);
});

test('H3 courseId가 바뀌면 이전 응답은 무시한다', async () => {
  let resolveFirst: (v: unknown) => void = () => {};
  getCourse.mockImplementationOnce(() => new Promise((r) => { resolveFirst = r; }));
  getCourse.mockResolvedValueOnce({ data: { id: 2, title: '둘', sessions: [] } });

  const { result, rerender } = renderHook(({ id }) => useCourseSessions(id, jest.fn()), { initialProps: { id: 1 } });
  rerender({ id: 2 });
  await waitFor(() => expect(result.current.course?.id).toBe(2));
  await act(async () => resolveFirst({ data: { id: 1, title: '하나', sessions: [] } }));

  expect(result.current.course?.id).toBe(2);
});

test('W1 courseId가 바뀌면 로딩 중에도, 실패해도 이전 과정 데이터를 노출하지 않는다', async () => {
  const { result, rerender } = renderHook(({ id }) => useCourseSessions(id, jest.fn()), { initialProps: { id: 1 } });
  await waitFor(() => expect(result.current.course?.id).toBe(1));

  let rejectSecond: (e: unknown) => void = () => {};
  getCourse.mockImplementationOnce(() => new Promise((_, rej) => { rejectSecond = rej; }));
  rerender({ id: 2 });
  await waitFor(() => expect(result.current.course).toBeUndefined());
  expect(result.current.mineBySession.size).toBe(0);

  await act(async () => rejectSecond({ response: { status: 500, data: { message: '실패' } } }));
  expect(result.current.course).toBeUndefined();
  expect(result.current.error).toBe('실패');
});

test('W1 같은 과정 reload 중에는 기존 데이터를 유지한다', async () => {
  const { result } = renderHook(() => useCourseSessions(1, jest.fn()));
  await waitFor(() => expect(result.current.course?.id).toBe(1));

  getCourse.mockImplementationOnce(() => new Promise(() => {}));
  act(() => result.current.reload());

  await waitFor(() => expect(result.current.loading).toBe(true));
  expect(result.current.course?.id).toBe(1);
  expect(result.current.mineBySession.size).toBe(2);
});

test('W2 첫 렌더부터 loading은 true (courseId가 없으면 false)', async () => {
  const loadings: boolean[] = [];
  const { result } = renderHook(() => {
    const r = useCourseSessions(1, jest.fn());
    loadings.push(r.loading);
    return r;
  });
  expect(loadings[0]).toBe(true);
  await waitFor(() => expect(result.current.loading).toBe(false)); // 비동기 처리가 끝나도록 기다린다

  const none: boolean[] = [];
  renderHook(() => {
    const r = useCourseSessions(undefined, jest.fn());
    none.push(r.loading);
    return r;
  });
  expect(none[0]).toBe(false);
});

test('getCourse 성공·myEnrollments 실패면 course를 갱신하지 않고 error가 남는다', async () => {
  myEnrollments.mockRejectedValue({ response: { status: 500, data: { message: '내역 실패' } } });
  const { result } = renderHook(() => useCourseSessions(1, jest.fn()));

  await waitFor(() => expect(result.current.loading).toBe(false));
  expect(result.current.course).toBeUndefined();
  expect(result.current.error).toBe('내역 실패');
});

test('reload 중 이전 요청의 늦은 응답은 무시한다', async () => {
  let resolveFirst: (v: unknown) => void = () => {};
  getCourse.mockImplementationOnce(() => new Promise((r) => { resolveFirst = r; }));
  const { result } = renderHook(() => useCourseSessions(1, jest.fn()));

  getCourse.mockResolvedValueOnce({ data: { id: 1, title: '새 응답', sessions: [] } });
  act(() => result.current.reload());
  await waitFor(() => expect(result.current.course?.title).toBe('새 응답'));
  await act(async () => resolveFirst({ data: { id: 1, title: '옛 응답', sessions: [] } }));

  expect(result.current.course?.title).toBe('새 응답');
});
