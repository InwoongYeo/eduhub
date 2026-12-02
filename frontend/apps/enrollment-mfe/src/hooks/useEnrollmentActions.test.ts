import { act, renderHook } from '@testing-library/react';
import { enrollmentApi } from '../api/enrollmentApi';
import { useEnrollmentActions } from './useEnrollmentActions';

jest.mock('../api/enrollmentApi', () => ({ enrollmentApi: { enroll: jest.fn(), cancel: jest.fn() } }));
const enroll = enrollmentApi.enroll as jest.Mock;
const cancel = enrollmentApi.cancel as jest.Mock;

beforeEach(() => {
  enroll.mockReset();
  cancel.mockReset();
});

test('H5 확정되면 CONFIRMED 결과와 true', async () => {
  enroll.mockResolvedValue({ data: { status: 'CONFIRMED', waitingNo: null } });
  const { result } = renderHook(() => useEnrollmentActions(jest.fn()));

  let ok: boolean | undefined;
  await act(async () => {
    ok = await result.current.enroll(7);
  });

  expect(ok).toBe(true);
  expect(enroll).toHaveBeenCalledWith(7);
  expect(result.current.result).toEqual({ kind: 'CONFIRMED' });
  expect(result.current.error).toBeUndefined();
  expect(result.current.pending).toBe(false);
});

test('H5 대기되면 WAITING 결과에 순번이 담긴다', async () => {
  enroll.mockResolvedValue({ data: { status: 'WAITING', waitingNo: 3 } });
  const { result } = renderHook(() => useEnrollmentActions(jest.fn()));

  await act(async () => {
    await result.current.enroll(7);
  });

  expect(result.current.result).toEqual({ kind: 'WAITING', waitingNo: 3 });
});

test('H5 409이면 서버 메시지와 false, 결과는 없다', async () => {
  enroll.mockRejectedValue({ response: { status: 409, data: { message: '이미 신청한 회차입니다.' } } });
  const onAuthError = jest.fn();
  const { result } = renderHook(() => useEnrollmentActions(onAuthError));

  let ok: boolean | undefined;
  await act(async () => {
    ok = await result.current.enroll(7);
  });

  expect(ok).toBe(false);
  expect(result.current.error).toBe('이미 신청한 회차입니다.');
  expect(result.current.result).toBeUndefined();
  expect(onAuthError).not.toHaveBeenCalled();
});

test('H5 요청 중 두 번째 호출은 무시한다 (API 1회)', async () => {
  let resolve: (v: unknown) => void = () => {};
  enroll.mockImplementation(() => new Promise((r) => { resolve = r; }));
  const { result } = renderHook(() => useEnrollmentActions(jest.fn()));

  let first: Promise<boolean> | undefined;
  let second: boolean | undefined;
  await act(async () => {
    first = result.current.enroll(7);
    second = await result.current.enroll(7); // 같은 렌더 안 연속 호출
  });
  expect(second).toBe(false);
  expect(enroll).toHaveBeenCalledTimes(1);

  await act(async () => {
    resolve({ data: { status: 'CONFIRMED' } });
    await first;
  });
  expect(result.current.result).toEqual({ kind: 'CONFIRMED' });
});

test('H5 403이면 onAuthError를 부른다', async () => {
  enroll.mockRejectedValue({ response: { status: 403, data: { message: '권한 없음' } } });
  const onAuthError = jest.fn();
  const { result } = renderHook(() => useEnrollmentActions(onAuthError));

  await act(async () => {
    await result.current.enroll(7);
  });

  expect(onAuthError).toHaveBeenCalledTimes(1);
  expect(result.current.error).toBe('권한 없음');
});

test('H5 취소에 성공하면 CANCELLED 결과, 새 요청은 이전 결과를 지운다', async () => {
  enroll.mockResolvedValue({ data: { status: 'CONFIRMED' } });
  cancel.mockResolvedValue({ data: { status: 'CANCELLED' } });
  const { result } = renderHook(() => useEnrollmentActions(jest.fn()));

  await act(async () => {
    await result.current.enroll(7);
  });
  expect(result.current.result).toEqual({ kind: 'CONFIRMED' });

  let ok: boolean | undefined;
  await act(async () => {
    ok = await result.current.cancel(7);
  });

  expect(ok).toBe(true);
  expect(cancel).toHaveBeenCalledWith(7);
  expect(result.current.result).toEqual({ kind: 'CANCELLED' });

  act(() => result.current.clear());
  expect(result.current.result).toBeUndefined();
});

test('H5 서버 메시지가 없으면 기본 문구를 쓴다', async () => {
  cancel.mockRejectedValue(new Error('network'));
  const { result } = renderHook(() => useEnrollmentActions(jest.fn()));

  await act(async () => {
    await result.current.cancel(7);
  });

  expect(result.current.error).toBe('취소하지 못했습니다.');
});

test('H5 응답 status가 없거나 예상 밖이면 결과 없이 안내 오류와 true', async () => {
  enroll.mockResolvedValueOnce({ data: {} });
  enroll.mockResolvedValueOnce({ data: { status: 'COMPLETED' } });
  const { result } = renderHook(() => useEnrollmentActions(jest.fn()));

  for (let i = 0; i < 2; i++) {
    let ok: boolean | undefined;
    await act(async () => {
      ok = await result.current.enroll(7);
    });
    expect(ok).toBe(true);
    expect(result.current.result).toBeUndefined();
    expect(result.current.error).toBe('신청 결과를 확인하지 못했습니다. 내 신청 내역을 확인해 주세요.');
  }
});

test('H5 실패 뒤에는 다시 호출할 수 있다', async () => {
  enroll.mockRejectedValueOnce({ response: { status: 409, data: { message: '마감' } } });
  enroll.mockResolvedValueOnce({ data: { status: 'CONFIRMED' } });
  const { result } = renderHook(() => useEnrollmentActions(jest.fn()));

  await act(async () => {
    await result.current.enroll(7);
  });
  expect(result.current.error).toBe('마감');

  let ok: boolean | undefined;
  await act(async () => {
    ok = await result.current.enroll(7);
  });
  expect(ok).toBe(true);
  expect(enroll).toHaveBeenCalledTimes(2);
  expect(result.current.error).toBeUndefined();
  expect(result.current.result).toEqual({ kind: 'CONFIRMED' });
});
