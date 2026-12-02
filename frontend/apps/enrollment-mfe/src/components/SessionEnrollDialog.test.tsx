import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { useCourseSessions } from '../hooks/useCourseSessions';
import { useEnrollmentActions } from '../hooks/useEnrollmentActions';
import { SessionEnrollDialog } from './SessionEnrollDialog';

jest.mock('../hooks/useCourseSessions');
jest.mock('../hooks/useEnrollmentActions');
const mockSessions = useCourseSessions as jest.Mock;
const mockActions = useEnrollmentActions as jest.Mock;

const FUTURE = '2999-01-01T10:00:00';
const FUTURE_END = '2999-01-01T12:00:00';
const PAST = '2000-01-01T10:00:00';

const session = (id: number, over: object = {}) => ({
  id, sessionNo: id, startsAt: FUTURE, endsAt: FUTURE_END, location: `장소${id}`,
  capacity: 5, remainingSeats: 3, status: 'OPEN', ...over,
});

const reload = jest.fn();
const enroll = jest.fn();
const cancel = jest.fn();

function setup(sessions: object[], mine: [number, object][] = [], actions: object = {}, load: object = {}) {
  mockSessions.mockReturnValue({
    course: { id: 1, title: '자바 기초', description: '설명입니다', sessions },
    mineBySession: new Map(mine),
    loading: false,
    error: undefined,
    reload,
    ...load,
  });
  mockActions.mockReturnValue({ enroll, cancel, pending: false, error: undefined, result: undefined, clear: jest.fn(), ...actions });
  return render(<SessionEnrollDialog courseId={1} onAuthError={jest.fn()} onClose={jest.fn()} />);
}

const rowOf = (no: number) => screen.getAllByRole('row')[no]; // 0은 머리글

beforeEach(() => {
  reload.mockReset();
  enroll.mockReset().mockResolvedValue(true);
  cancel.mockReset().mockResolvedValue(true);
});

test('P2 회차별 버튼과 칩을 보여 준다', () => {
  setup(
    [
      session(1), // 신청
      session(2, { remainingSeats: 0 }), // 대기 신청
      session(3, { status: 'CLOSED' }), // 신청 마감
      session(4), // 확정 -> 취소
      session(5), // 대기 2번 -> 취소
      session(6, { startsAt: PAST }), // 대기 마감
      session(7), // 수료
      session(8), // 취소함 -> 신청
    ],
    [
      [4, { status: 'CONFIRMED' }],
      [5, { status: 'WAITING', waitingNo: 2 }],
      [6, { status: 'WAITING', waitingNo: 1 }],
      [7, { status: 'COMPLETED' }],
      [8, { status: 'CANCELLED' }],
    ],
  );

  expect(screen.getByText('설명입니다')).toBeInTheDocument();
  expect(within(rowOf(1)).getByRole('button', { name: '신청' })).toBeInTheDocument();
  expect(within(rowOf(2)).getByRole('button', { name: '대기 신청' })).toBeInTheDocument();
  expect(within(rowOf(2)).queryByText('이전 순번은 되돌리지 않습니다')).not.toBeInTheDocument();
  expect(within(rowOf(3)).queryByRole('button')).not.toBeInTheDocument();
  expect(within(rowOf(3)).getByText('신청 마감')).toBeInTheDocument();
  expect(within(rowOf(4)).getByText('확정')).toBeInTheDocument();
  expect(within(rowOf(4)).getByRole('button', { name: '취소' })).toBeInTheDocument();
  expect(within(rowOf(5)).getByText('대기 2번')).toBeInTheDocument();
  expect(within(rowOf(5)).getByRole('button', { name: '취소' })).toBeInTheDocument();
  expect(within(rowOf(6)).getByText('대기 마감')).toBeInTheDocument();
  expect(within(rowOf(6)).queryByRole('button')).not.toBeInTheDocument();
  expect(within(rowOf(7)).getByText('수료')).toBeInTheDocument();
  expect(within(rowOf(7)).queryByRole('button')).not.toBeInTheDocument();
  expect(within(rowOf(8)).getByText('취소함')).toBeInTheDocument();
  expect(within(rowOf(8)).getByRole('button', { name: '신청' })).toBeInTheDocument();
});

test('P2 취소함 + 자리 없음이면 대기 신청과 순번 안내를 보여 준다', () => {
  setup([session(1, { remainingSeats: 0 })], [[1, { status: 'CANCELLED' }]]);
  expect(screen.getByRole('button', { name: '대기 신청' })).toBeInTheDocument();
  expect(screen.getByText('이전 순번은 되돌리지 않습니다')).toBeInTheDocument();
});

test('회차가 없는 과정은 안내 문구를 보여 준다', () => {
  setup([]);
  expect(screen.getByText('등록된 회차가 없습니다')).toBeInTheDocument();
});

test('P3 신청은 확인 없이 바로 요청하고 끝나면 reload 한다', async () => {
  setup([session(1)]);
  fireEvent.click(screen.getByRole('button', { name: '신청' }));
  expect(enroll).toHaveBeenCalledWith(1);
  await waitFor(() => expect(reload).toHaveBeenCalledTimes(1));
});

test('P3 신청 실패여도 reload 한다', async () => {
  enroll.mockResolvedValue(false);
  setup([session(1)], [], { error: '이미 신청한 회차입니다' });
  fireEvent.click(screen.getByRole('button', { name: '신청' }));
  await waitFor(() => expect(reload).toHaveBeenCalledTimes(1));
});

test('P3 확정 결과 Alert', () => {
  setup([session(1)], [], { result: { kind: 'CONFIRMED' } });
  expect(screen.getByRole('alert')).toHaveTextContent('신청이 확정되었습니다');
});

test('P3 대기 결과 Alert', () => {
  setup([session(1)], [], { result: { kind: 'WAITING', waitingNo: 3 } });
  expect(screen.getByRole('alert')).toHaveTextContent('정원이 차서 대기 3번으로 등록되었습니다');
});

test('P3 실패 Alert', () => {
  setup([session(1)], [], { error: '이미 신청한 회차입니다' });
  expect(screen.getByRole('alert')).toHaveTextContent('이미 신청한 회차입니다');
});

test('P3 enroll이 true여도 error가 있으면 Alert를 보여 준다', async () => {
  setup([session(1)], [], { error: '신청 결과를 확인하지 못했습니다. 내 신청 내역을 확인해 주세요.' });
  fireEvent.click(screen.getByRole('button', { name: '신청' }));
  await waitFor(() => expect(reload).toHaveBeenCalled());
  expect(screen.getByRole('alert')).toHaveTextContent('신청 결과를 확인하지 못했습니다');
});

test('P3 pending 중에는 모든 동작 버튼이 비활성이다', () => {
  setup(
    [session(1), session(2, { remainingSeats: 0 }), session(3)],
    [[3, { status: 'CONFIRMED' }]],
    { pending: true },
  );
  expect(screen.getByRole('button', { name: '신청' })).toBeDisabled();
  expect(screen.getByRole('button', { name: '대기 신청' })).toBeDisabled();
  expect(screen.getByRole('button', { name: '취소' })).toBeDisabled();
});

test('P4 확정 취소는 확인 대화상자 문구를 보이고 확인하면 cancel과 reload 한다', async () => {
  setup([session(1)], [[1, { status: 'CONFIRMED' }]]);
  fireEvent.click(screen.getByRole('button', { name: '취소' }));
  expect(screen.getByText(/자리가 다음 대기자에게 넘어가며/)).toBeInTheDocument();
  expect(cancel).not.toHaveBeenCalled();

  fireEvent.click(screen.getByRole('button', { name: '신청 취소' }));
  expect(cancel).toHaveBeenCalledWith(1);
  await waitFor(() => expect(reload).toHaveBeenCalledTimes(1));
  await waitFor(() => expect(screen.queryByText(/자리가 다음 대기자에게/)).not.toBeInTheDocument());
});

test('P4 대기 취소는 다른 문구를 보인다', () => {
  setup([session(1)], [[1, { status: 'WAITING', waitingNo: 2 }]]);
  fireEvent.click(screen.getByRole('button', { name: '취소' }));
  expect(screen.getByText(/대기 순번을 잃습니다/)).toBeInTheDocument();
});

test('P4 대화상자를 닫으면 cancel을 호출하지 않는다', async () => {
  setup([session(1)], [[1, { status: 'CONFIRMED' }]]);
  fireEvent.click(screen.getByRole('button', { name: '취소' }));
  const confirm = screen.getByText(/자리가 다음 대기자에게/).closest('[role="dialog"]') as HTMLElement;
  fireEvent.click(within(confirm).getByRole('button', { name: '취소' }));
  await waitFor(() => expect(screen.queryByText(/자리가 다음 대기자에게/)).not.toBeInTheDocument());
  expect(cancel).not.toHaveBeenCalled();
  expect(reload).not.toHaveBeenCalled();
});

test('P4 취소가 실패해도 reload 한다', async () => {
  cancel.mockResolvedValue(false);
  setup([session(1)], [[1, { status: 'CONFIRMED' }]], { error: '취소 기간이 지났습니다' });
  fireEvent.click(screen.getByRole('button', { name: '취소' }));
  fireEvent.click(screen.getByRole('button', { name: '신청 취소' }));
  await waitFor(() => expect(reload).toHaveBeenCalledTimes(1));
  expect(screen.getByRole('alert')).toHaveTextContent('취소 기간이 지났습니다');
});

test('로딩 중에는 진행 표시를, 조회 오류는 Alert를 보여 준다', () => {
  mockActions.mockReturnValue({ enroll, cancel, pending: false, error: undefined, result: undefined, clear: jest.fn() });
  mockSessions.mockReturnValue({ course: undefined, mineBySession: new Map(), loading: true, error: undefined, reload });
  const { unmount } = render(<SessionEnrollDialog courseId={1} onAuthError={jest.fn()} onClose={jest.fn()} />);
  expect(screen.getByRole('progressbar')).toBeInTheDocument();
  unmount();

  mockSessions.mockReturnValue({ course: undefined, mineBySession: new Map(), loading: false, error: '불러오지 못했습니다', reload });
  render(<SessionEnrollDialog courseId={1} onAuthError={jest.fn()} onClose={jest.fn()} />);
  expect(screen.getByRole('alert')).toHaveTextContent('불러오지 못했습니다');
});

test('W1 reload 중(loading, 데이터 있음)에는 동작 버튼이 비활성이고 표는 유지된다', () => {
  setup(
    [session(1), session(2, { remainingSeats: 0 }), session(3)],
    [[3, { status: 'CONFIRMED' }]],
    {},
    { loading: true },
  );
  expect(screen.getByText('설명입니다')).toBeInTheDocument();
  expect(screen.getByRole('button', { name: '신청' })).toBeDisabled();
  expect(screen.getByRole('button', { name: '대기 신청' })).toBeDisabled();
  expect(screen.getByRole('button', { name: '취소' })).toBeDisabled();
});

test('S4 요청 중에는 닫기 버튼이 비활성이고 Esc로도 닫히지 않는다', () => {
  const onClose = jest.fn();
  mockSessions.mockReturnValue({
    course: { id: 1, title: '자바 기초', description: '설명입니다', sessions: [session(1)] },
    mineBySession: new Map(), loading: false, error: undefined, reload,
  });
  mockActions.mockReturnValue({ enroll, cancel, pending: true, error: undefined, result: undefined, clear: jest.fn() });
  render(<SessionEnrollDialog courseId={1} onAuthError={jest.fn()} onClose={onClose} />);
  expect(screen.getByRole('button', { name: '닫기' })).toBeDisabled();
  fireEvent.keyDown(screen.getByRole('dialog'), { key: 'Escape' });
  expect(onClose).not.toHaveBeenCalled();
});
