import { act, renderHook, waitFor } from '@testing-library/react';
import { courseApi } from '../api/enrollmentApi';
import { useOpenCourses } from './useOpenCourses';

jest.mock('../api/enrollmentApi', () => ({ courseApi: { getCourses: jest.fn() } }));
const getCourses = courseApi.getCourses as jest.Mock;

const pageOf = (title: string) => ({ data: { content: [{ id: 1, title }], page: 0, size: 10, totalElements: 1, totalPages: 1 } });

beforeEach(() => getCourses.mockReset());

test('H2 OPEN과 인자를 전달하고 빈 keyword는 undefined', async () => {
  getCourses.mockResolvedValue(pageOf('a'));
  const { result, rerender } = renderHook((p) => useOpenCourses(p), {
    initialProps: { keyword: '', page: 0, size: 10 },
  });
  await waitFor(() => expect(result.current.loading).toBe(false));
  expect(getCourses).toHaveBeenLastCalledWith(undefined, undefined, 'OPEN', 0, 10);

  rerender({ keyword: 'java', page: 2, size: 5 });
  await waitFor(() => expect(getCourses).toHaveBeenCalledTimes(2));
  expect(getCourses).toHaveBeenLastCalledWith('java', undefined, 'OPEN', 2, 5);
});

test('H2 늦게 도착한 이전 응답은 무시한다', async () => {
  let resolveFirst: (v: unknown) => void = () => {};
  getCourses.mockImplementationOnce(() => new Promise((r) => { resolveFirst = r; }));
  getCourses.mockResolvedValueOnce(pageOf('새'));

  const { result, rerender } = renderHook((p) => useOpenCourses(p), {
    initialProps: { keyword: 'a', page: 0, size: 10 },
  });
  rerender({ keyword: 'b', page: 0, size: 10 });
  await waitFor(() => expect(result.current.data?.content?.[0].title).toBe('새'));
  await act(async () => resolveFirst(pageOf('옛')));

  expect(result.current.data?.content?.[0].title).toBe('새');
});
