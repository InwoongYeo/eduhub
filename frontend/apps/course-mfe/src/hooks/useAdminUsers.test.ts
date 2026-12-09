import { renderHook, waitFor } from '@testing-library/react';
import { adminUserApi } from '../api/courseApi';
import { useAdminUsers } from './useAdminUsers';

jest.mock('../api/courseApi', () => ({ adminUserApi: { getUsers: jest.fn() } }));
const getUsers = adminUserApi.getUsers as jest.Mock;

const empty = { data: { content: [], page: 0, size: 20, totalElements: 0, totalPages: 0 } };

beforeEach(() => getUsers.mockReset());

test('UH1 keyword·active·page·size를 생성된 인자 순서(keyword, active, page, size)로 전달한다', async () => {
  getUsers.mockResolvedValue(empty);

  const { result } = renderHook(() => useAdminUsers({ keyword: '김', active: false, page: 2, size: 20 }));

  await waitFor(() => expect(result.current.loading).toBe(false));
  expect(getUsers).toHaveBeenCalledWith('김', false, 2, 20);
});

test('빈 keyword와 생략한 active는 undefined로 보낸다', async () => {
  getUsers.mockResolvedValue(empty);

  const { result } = renderHook(() => useAdminUsers({ keyword: '', page: 0, size: 20 }));

  await waitFor(() => expect(result.current.loading).toBe(false));
  expect(getUsers).toHaveBeenCalledWith(undefined, undefined, 0, 20);
});

test('reloadKey가 바뀌면 다시 불러온다', async () => {
  getUsers.mockResolvedValue(empty);

  const { result, rerender } = renderHook(({ reloadKey }) => useAdminUsers({ page: 0, size: 20, reloadKey }), {
    initialProps: { reloadKey: 0 },
  });
  await waitFor(() => expect(result.current.loading).toBe(false));
  rerender({ reloadKey: 1 });

  await waitFor(() => expect(getUsers).toHaveBeenCalledTimes(2));
});

test('401이면 unauthorized', async () => {
  getUsers.mockRejectedValue({ response: { status: 401, data: { message: '만료' } } });

  const { result } = renderHook(() => useAdminUsers({ page: 0, size: 20 }));

  await waitFor(() => expect(result.current.unauthorized).toBe(true));
});

test('그 밖의 오류는 메시지를 error로 돌려준다', async () => {
  getUsers.mockRejectedValue({ response: { status: 500, data: { message: '서버 오류' } } });

  const { result } = renderHook(() => useAdminUsers({ page: 0, size: 20 }));

  await waitFor(() => expect(result.current.loading).toBe(false));
  expect(result.current.error).toBe('서버 오류');
  expect(result.current.unauthorized).toBe(false);
});

test('늦게 도착한 이전 응답은 버린다', async () => {
  let resolveA: (v: unknown) => void = () => {};
  const row = (name: string) => ({ data: { content: [{ id: 1, name }], page: 0, size: 20, totalElements: 1, totalPages: 1 } });
  getUsers.mockReturnValueOnce(new Promise((r) => { resolveA = r; }));
  getUsers.mockResolvedValueOnce(row('B'));

  const { result, rerender } = renderHook(({ keyword }) => useAdminUsers({ keyword, page: 0, size: 20 }), {
    initialProps: { keyword: 'A' },
  });
  rerender({ keyword: 'B' });
  await waitFor(() => expect(result.current.data?.content[0].name).toBe('B'));

  resolveA(row('A'));
  await new Promise((r) => setTimeout(r, 0));

  expect(result.current.data?.content[0].name).toBe('B');
});
