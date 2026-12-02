import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { useEnrollmentActions } from '../hooks/useEnrollmentActions';
import { useMyEnrollments } from '../hooks/useMyEnrollments';
import { MyEnrollmentsPage } from './MyEnrollmentsPage';

jest.mock('../hooks/useMyEnrollments');
jest.mock('../hooks/useEnrollmentActions');
const mockMine = useMyEnrollments as jest.Mock;
const mockActions = useEnrollmentActions as jest.Mock;

const reload = jest.fn();
const cancel = jest.fn();

const item = (id: number, status: string, over: object = {}) => ({
  enrollmentId: id, sessionId: id * 10, courseTitle: `과정${id}`, sessionStartsAt: '2999-01-01T10:00:00',
  location: `장소${id}`, status, appliedAt: '2026-01-01T00:00:00Z', waitingNo: null, ...over,
});

const clear = jest.fn();

function setup(data: object[] | undefined, actions: object = {}, mine: object = {}) {
  mockMine.mockReturnValue({ data, loading: false, error: undefined, reload, ...mine });
  mockActions.mockReturnValue({ enroll: jest.fn(), cancel, pending: false, error: undefined, result: undefined, clear, ...actions });
  return render(<MyEnrollmentsPage onAuthError={jest.fn()} />);
}

beforeEach(() => {
  reload.mockReset();
  clear.mockReset();
  cancel.mockReset().mockResolvedValue(true);
  mockMine.mockReset();
  mockActions.mockReset();
});

test('P5 필터를 바꾸면 status를 전달하고 전체는 undefined다', () => {
  setup([]);
  expect(mockMine).toHaveBeenLastCalledWith(undefined, expect.any(Function));

  fireEvent.mouseDown(screen.getByRole('combobox', { name: '상태' }));
  fireEvent.click(screen.getByRole('option', { name: '대기' }));
  expect(mockMine).toHaveBeenLastCalledWith('WAITING', expect.any(Function));

  fireEvent.mouseDown(screen.getByRole('combobox', { name: '상태' }));
  fireEvent.click(screen.getByRole('option', { name: '전체' }));
  expect(mockMine).toHaveBeenLastCalledWith(undefined, expect.any(Function));
});

test('P5 빈 목록이면 안내 문구를 보여 준다', () => {
  setup([]);
  expect(screen.getByText('신청 내역이 없습니다')).toBeInTheDocument();
});

test('P5 취소 버튼은 시작 전 확정·대기에만 보이고 대기 마감을 표시한다', () => {
  setup([
    item(1, 'CONFIRMED'),
    item(2, 'WAITING', { waitingNo: 2 }),
    item(3, 'CONFIRMED', { sessionStartsAt: '2000-01-01T10:00:00' }),
    item(4, 'WAITING', { sessionStartsAt: '2000-01-01T10:00:00', waitingNo: 1 }),
    item(5, 'CANCELLED'),
    item(6, 'COMPLETED'),
  ]);
  const rows = screen.getAllByRole('row');
  expect(within(rows[1]).getByText('확정')).toBeInTheDocument();
  expect(within(rows[1]).getByRole('button', { name: '취소' })).toBeInTheDocument();
  expect(within(rows[2]).getByText('대기 2번')).toBeInTheDocument();
  expect(within(rows[2]).getByRole('button', { name: '취소' })).toBeInTheDocument();
  expect(within(rows[3]).queryByRole('button')).not.toBeInTheDocument();
  expect(within(rows[4]).getByText('대기 마감')).toBeInTheDocument();
  expect(within(rows[4]).queryByRole('button')).not.toBeInTheDocument();
  expect(within(rows[5]).getByText('취소')).toBeInTheDocument();
  expect(within(rows[5]).queryByRole('button')).not.toBeInTheDocument();
  expect(within(rows[6]).getByText('수료')).toBeInTheDocument();
  expect(within(rows[6]).queryByRole('button')).not.toBeInTheDocument();
});

test('P5 취소 확인 후 cancel(sessionId)과 reload 한다', async () => {
  setup([item(1, 'CONFIRMED')]);
  fireEvent.click(screen.getByRole('button', { name: '취소' }));
  expect(screen.getByText(/자리가 다음 대기자에게 넘어가며/)).toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: '신청 취소' }));
  expect(cancel).toHaveBeenCalledWith(10);
  await waitFor(() => expect(reload).toHaveBeenCalledTimes(1));
});

test('P5 대기 취소는 대기 문구를 보이고, 실패해도 reload 한다', async () => {
  cancel.mockResolvedValue(false);
  setup([item(1, 'WAITING', { waitingNo: 1 })], { error: '취소 기간이 지났습니다' });
  fireEvent.click(screen.getByRole('button', { name: '취소' }));
  expect(screen.getByText(/대기 순번을 잃습니다/)).toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: '신청 취소' }));
  await waitFor(() => expect(reload).toHaveBeenCalledTimes(1));
  expect(screen.getByRole('alert')).toHaveTextContent('취소 기간이 지났습니다');
});

test('P5 pending 중에는 취소 버튼이 비활성이다', () => {
  setup([item(1, 'CONFIRMED')], { pending: true });
  expect(screen.getByRole('button', { name: '취소' })).toBeDisabled();
});

test('W1 초기 화면에 상태 필터 "전체"가 보인다', () => {
  setup([]);
  expect(screen.getByRole('combobox', { name: '상태' })).toHaveTextContent('전체');
});

test('W2 필터를 바꾸면 이전 결과·실패 Alert를 지운다', () => {
  setup([]);
  fireEvent.mouseDown(screen.getByRole('combobox', { name: '상태' }));
  fireEvent.click(screen.getByRole('option', { name: '확정' }));
  expect(clear).toHaveBeenCalledTimes(1);
});

test('취소 성공 Alert를 보여 준다', () => {
  setup([item(1, 'CONFIRMED')], { result: { kind: 'CANCELLED' } });
  expect(screen.getByRole('alert')).toHaveTextContent('신청이 취소되었습니다');
});

test('S4 마지막 열 헤더는 동작이다', () => {
  setup([item(1, 'CONFIRMED')]);
  expect(screen.getByRole('columnheader', { name: '동작' })).toBeInTheDocument();
});

test('로딩 중(데이터 없음)에는 진행 표시를, reload 중에는 기존 표를 유지한다', () => {
  setup(undefined, {}, { loading: true });
  expect(screen.getByRole('progressbar')).toBeInTheDocument();
});

test('reload 중에도 기존 표를 유지한다', () => {
  setup([item(1, 'CONFIRMED')], {}, { loading: true });
  expect(screen.queryByRole('progressbar')).not.toBeInTheDocument();
  expect(screen.getByText('과정1')).toBeInTheDocument();
});

test('조회 오류는 Alert로 보여 준다', () => {
  setup(undefined, {}, { error: '신청 내역을 불러오지 못했습니다.' });
  expect(screen.getByRole('alert')).toHaveTextContent('신청 내역을 불러오지 못했습니다.');
});

test('W1 reload 중(loading, 데이터 있음)에는 취소 버튼이 비활성이다', () => {
  setup([item(1, 'CONFIRMED')], {}, { loading: true });
  expect(screen.getByText('과정1')).toBeInTheDocument();
  expect(screen.getByRole('button', { name: '취소' })).toBeDisabled();
});
