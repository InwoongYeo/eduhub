import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import type { CompletionResponse, RosterEntry, RosterResponse } from '@eduhub/api-client';
import { useCompletion } from '../hooks/useCompletion';
import { useRoster } from '../hooks/useRoster';
import { RosterDialog } from './RosterDialog';

jest.mock('../hooks/useRoster');
jest.mock('../hooks/useCompletion');
const mockRoster = useRoster as jest.Mock;
const mockCompletion = useCompletion as jest.Mock;

// Date만 가짜로 만든다 (MUI 전환의 타이머는 실제로 동작)
const NOT_FAKED = [
  'setTimeout', 'clearTimeout', 'setInterval', 'clearInterval', 'setImmediate', 'clearImmediate',
  'queueMicrotask', 'nextTick', 'requestAnimationFrame', 'cancelAnimationFrame', 'performance',
] as const;
const setNow = (iso: string) => jest.useFakeTimers({ now: new Date(iso), doNotFake: [...NOT_FAKED] });
const AFTER_START = '2026-12-02T00:00:00';
const BEFORE_START = '2026-11-30T00:00:00';

const entry = (employeeId: number, name: string, status: RosterEntry['status'], waitingNo: number | null = null): RosterEntry => ({
  enrollmentId: employeeId * 10,
  employeeId,
  name,
  email: `e${employeeId}@eduhub.local`,
  status,
  appliedAt: '2026-11-20T01:05:00Z',
  waitingNo,
});

const rosterOf = (confirmed: RosterEntry[], waiting: RosterEntry[], startsAt = '2026-12-01T09:00:00'): RosterResponse => ({
  sessionId: 5,
  courseTitle: '신임 팀장 리더십',
  sessionNo: 2,
  startsAt,
  endsAt: '2026-12-01T18:00:00',
  location: '연수원 B동',
  sessionStatus: 'OPEN',
  capacity: 3,
  confirmedCount: confirmed.length,
  confirmed,
  waiting,
});

const standard = () => rosterOf(
  [entry(11, '박명단', 'CONFIRMED'), entry(12, '최명단', 'CONFIRMED'), entry(13, '정명단', 'COMPLETED')],
  [entry(14, '한명단', 'WAITING', 1)],
);

const reload = jest.fn();
const complete = jest.fn();
const clearError = jest.fn();
const onAuthError = jest.fn();
const onClose = jest.fn();

function setRoster(data: RosterResponse | undefined, extra: { loading?: boolean; error?: string } = {}) {
  mockRoster.mockReturnValue({ data, loading: false, error: undefined, reload, ...extra });
}
function setCompletion(extra: { pending?: boolean; error?: string } = {}) {
  mockCompletion.mockReturnValue({ complete, pending: false, error: undefined, clearError, ...extra });
}

const renderDialog = () => render(<RosterDialog sessionId={5} onAuthError={onAuthError} onClose={onClose} />);
const checkbox = (name: string) => screen.getByRole('checkbox', { name });

beforeEach(() => {
  [reload, complete, clearError, onAuthError, onClose].forEach((f) => f.mockReset());
  setNow(AFTER_START);
  setRoster(standard());
  setCompletion();
});

afterEach(() => {
  jest.useRealTimers();
});

test('제목·요약·두 표를 보여 준다', () => {
  renderDialog();

  expect(screen.getByRole('dialog', { name: '신임 팀장 리더십 2회차 명단' })).toBeInTheDocument();
  expect(screen.getByText('2026-12-01 09:00 ~ 2026-12-01 18:00')).toBeInTheDocument();
  expect(screen.getByText('· 연수원 B동')).toBeInTheDocument();
  expect(screen.getByText('운영중')).toBeInTheDocument();
  expect(screen.getByText('확정 3/3명')).toBeInTheDocument();
  expect(screen.getByText('대기 1명')).toBeInTheDocument();
  expect(screen.getByText('박명단')).toBeInTheDocument();
  expect(screen.getByText('한명단')).toBeInTheDocument();
  expect(screen.getAllByText('확정').length).toBe(2); // 칩 2개 (CONFIRMED)
  expect(screen.getByText('수료')).toBeInTheDocument();
  // appliedAt(UTC)은 브라우저 로컬 시각으로
  const local = new Date('2026-11-20T01:05:00Z');
  const expected = `2026-11-20 ${String(local.getHours()).padStart(2, '0')}:${String(local.getMinutes()).padStart(2, '0')}`;
  expect(screen.getAllByText(expected).length).toBe(4);
});

test('데이터가 없고 로딩 중이면 스피너와 기본 제목, 오류는 Alert', () => {
  setRoster(undefined, { loading: true });
  const { unmount } = renderDialog();
  expect(screen.getByRole('dialog', { name: '회차 명단' })).toBeInTheDocument();
  expect(screen.getByRole('progressbar')).toBeInTheDocument();
  unmount();

  setRoster(undefined, { error: '명단을 불러오지 못했습니다.' });
  renderDialog();
  expect(screen.getByText('명단을 불러오지 못했습니다.')).toBeInTheDocument();
});

test('표가 비면 안내 문구를 보여 준다', () => {
  setRoster(rosterOf([], []));

  renderDialog();

  expect(screen.getByText('확정된 신청자가 없습니다.')).toBeInTheDocument();
  expect(screen.getByText('대기자가 없습니다.')).toBeInTheDocument();
  expect(screen.getByRole('checkbox', { name: '전체 선택' })).toBeDisabled();
});

test('COMPLETED 행에는 체크박스가 없다', () => {
  renderDialog();

  expect(checkbox('박명단(11) 선택')).toBeInTheDocument();
  expect(checkbox('최명단(12) 선택')).toBeInTheDocument();
  expect(screen.queryByRole('checkbox', { name: '정명단(13) 선택' })).not.toBeInTheDocument();
  expect(screen.getAllByRole('checkbox').length).toBe(3); // 머리글 + CONFIRMED 2
});

test('시작 전이면 안내를 보이고 체크박스·버튼이 비활성이며 대기는 "대기 1번"', () => {
  jest.setSystemTime(new Date(BEFORE_START));

  renderDialog();

  expect(screen.getByText('회차 시작 후 수료 처리할 수 있습니다.')).toBeInTheDocument();
  expect(checkbox('전체 선택')).toBeDisabled();
  expect(checkbox('박명단(11) 선택')).toBeDisabled();
  expect(screen.getByRole('button', { name: /수료 처리/ })).toBeDisabled();
  expect(screen.getByText('대기 1번')).toBeInTheDocument();
});

test('시작 이후에는 안내가 없고 대기는 "대기 마감"', () => {
  renderDialog();

  expect(screen.queryByText('회차 시작 후 수료 처리할 수 있습니다.')).not.toBeInTheDocument();
  expect(screen.getByText('대기 마감')).toBeInTheDocument();
  expect(checkbox('박명단(11) 선택')).toBeEnabled();
  expect(screen.getByRole('button', { name: '선택한 0명 수료 처리' })).toBeDisabled();
});

test('머리글 체크박스로 전체 선택·해제하고 일부 선택이면 indeterminate', () => {
  renderDialog();

  fireEvent.click(checkbox('박명단(11) 선택'));
  expect(checkbox('전체 선택')).toHaveAttribute('data-indeterminate', 'true');
  expect(screen.getByRole('button', { name: '선택한 1명 수료 처리' })).toBeEnabled();

  fireEvent.click(checkbox('전체 선택'));
  expect(checkbox('최명단(12) 선택')).toBeChecked();
  expect(checkbox('전체 선택')).toBeChecked();
  expect(checkbox('전체 선택')).toHaveAttribute('data-indeterminate', 'false');
  expect(screen.getByRole('button', { name: '선택한 2명 수료 처리' })).toBeEnabled();

  fireEvent.click(checkbox('전체 선택'));
  expect(checkbox('박명단(11) 선택')).not.toBeChecked();
  expect(screen.getByRole('button', { name: '선택한 0명 수료 처리' })).toBeDisabled();
});

test('확인하면 표 순서의 사번으로 complete를 부르고 성공 Alert·reload·선택 비움', async () => {
  complete.mockResolvedValue({ completed: [11, 12], failed: [] } satisfies CompletionResponse);
  renderDialog();

  fireEvent.click(checkbox('최명단(12) 선택')); // 선택 순서는 표 순서와 반대
  fireEvent.click(checkbox('박명단(11) 선택'));
  fireEvent.click(screen.getByRole('button', { name: '선택한 2명 수료 처리' }));
  expect(clearError).toHaveBeenCalled();
  const confirmDialog = screen.getByRole('dialog', { name: '수료 처리' });
  expect(within(confirmDialog).getByText('2명을 수료 처리합니다. 수료는 취소할 수 없습니다.')).toBeInTheDocument();
  expect(within(confirmDialog).getByRole('button', { name: '닫기' })).toBeInTheDocument();
  fireEvent.click(within(confirmDialog).getByRole('button', { name: '수료 처리' }));

  await waitFor(() => expect(complete).toHaveBeenCalledWith(5, [11, 12]));
  expect(await screen.findByText('2명을 수료 처리했습니다.')).toBeInTheDocument();
  expect(reload).toHaveBeenCalledTimes(1);
  await waitFor(() => expect(screen.queryByRole('dialog', { name: '수료 처리' })).not.toBeInTheDocument());
  expect(screen.getByRole('button', { name: '선택한 0명 수료 처리' })).toBeDisabled();
});

test('부분 실패는 warning과 사유 목록을 보여 준다', async () => {
  complete.mockResolvedValue({
    completed: [11], failed: [{ employeeId: 12, reason: 'ALREADY_COMPLETED' }],
  } satisfies CompletionResponse);
  renderDialog();

  fireEvent.click(checkbox('전체 선택'));
  fireEvent.click(screen.getByRole('button', { name: '선택한 2명 수료 처리' }));
  fireEvent.click(within(screen.getByRole('dialog', { name: '수료 처리' })).getByRole('button', { name: '수료 처리' }));

  expect(await screen.findByText('1명 수료, 1명 실패')).toBeInTheDocument();
  expect(screen.getByText('최명단(12): 이미 수료됨')).toBeInTheDocument();
  expect(screen.getByRole('alert')).toHaveClass('MuiAlert-colorWarning');
});

test('실패(null)면 확인 대화상자 안에 오류를 두고 명단을 다시 불러온다', async () => {
  complete.mockResolvedValue(null);
  setCompletion({ error: '회차가 아직 시작되지 않았습니다.' });
  renderDialog();

  fireEvent.click(checkbox('박명단(11) 선택'));
  fireEvent.click(screen.getByRole('button', { name: '선택한 1명 수료 처리' }));
  const confirmDialog = screen.getByRole('dialog', { name: '수료 처리' });
  expect(within(confirmDialog).getByText('회차가 아직 시작되지 않았습니다.')).toBeInTheDocument();
  fireEvent.click(within(confirmDialog).getByRole('button', { name: '수료 처리' }));

  await waitFor(() => expect(reload).toHaveBeenCalledTimes(1));
  expect(screen.getByRole('dialog', { name: '수료 처리' })).toBeInTheDocument();
  expect(screen.queryByText(/명을 수료 처리했습니다/)).not.toBeInTheDocument();
});

test('진행 중이라 무시된 호출(undefined)은 아무것도 하지 않는다', async () => {
  complete.mockResolvedValue(undefined);
  renderDialog();

  fireEvent.click(checkbox('박명단(11) 선택'));
  fireEvent.click(screen.getByRole('button', { name: '선택한 1명 수료 처리' }));
  fireEvent.click(within(screen.getByRole('dialog', { name: '수료 처리' })).getByRole('button', { name: '수료 처리' }));

  await waitFor(() => expect(complete).toHaveBeenCalledTimes(1));
  await act(async () => {});
  expect(reload).not.toHaveBeenCalled();
  expect(screen.getByRole('dialog', { name: '수료 처리' })).toBeInTheDocument();
  expect(screen.queryByText(/수료 처리했습니다/)).not.toBeInTheDocument();
});

test('확인 대화상자를 Esc나 [닫기]로 닫아도 명단은 남는다', async () => {
  renderDialog();
  fireEvent.click(checkbox('박명단(11) 선택'));
  fireEvent.click(screen.getByRole('button', { name: '선택한 1명 수료 처리' }));

  fireEvent.keyDown(screen.getByRole('dialog', { name: '수료 처리' }), { key: 'Escape' });

  await waitFor(() => expect(screen.queryByRole('dialog', { name: '수료 처리' })).not.toBeInTheDocument());
  expect(screen.getByRole('dialog', { name: '신임 팀장 리더십 2회차 명단' })).toBeInTheDocument();
  expect(onClose).not.toHaveBeenCalled();
  expect(complete).not.toHaveBeenCalled();
});

test('loading(재조회 중)에는 표를 유지하고 체크박스·버튼을 막는다', () => {
  setRoster(standard(), { loading: true });

  renderDialog();

  expect(screen.queryByRole('progressbar')).not.toBeInTheDocument();
  expect(screen.getByText('박명단')).toBeInTheDocument();
  expect(checkbox('박명단(11) 선택')).toBeDisabled();
  expect(checkbox('전체 선택')).toBeDisabled();
  expect(screen.getByRole('button', { name: /수료 처리/ })).toBeDisabled();
});

test('pending 중에도 버튼이 비활성이다', () => {
  setCompletion({ pending: true });

  renderDialog();

  expect(checkbox('박명단(11) 선택')).toBeDisabled();
  expect(screen.getByRole('button', { name: /수료 처리/ })).toBeDisabled();
});

test('201명을 고르면 안내하고 버튼을 비활성화한다', () => {
  const many = Array.from({ length: 201 }, (_, i) => entry(1000 + i, `직원${i}`, 'CONFIRMED'));
  setRoster(rosterOf(many, []));
  renderDialog();

  fireEvent.click(checkbox('전체 선택'));

  expect(screen.getByText('한 번에 200명까지 처리할 수 있습니다.')).toBeInTheDocument();
  expect(screen.getByRole('button', { name: '선택한 201명 수료 처리' })).toBeDisabled();

  fireEvent.click(checkbox('직원0(1000) 선택')); // 200명이 되면 가능
  expect(screen.queryByText('한 번에 200명까지 처리할 수 있습니다.')).not.toBeInTheDocument();
  expect(screen.getByRole('button', { name: '선택한 200명 수료 처리' })).toBeEnabled();
});

test('재조회로 선택 불가가 된 사번은 선택 수에 세지 않는다', () => {
  const { rerender } = renderDialog();
  fireEvent.click(checkbox('전체 선택'));
  expect(screen.getByRole('button', { name: '선택한 2명 수료 처리' })).toBeEnabled();

  setRoster(rosterOf(
    [entry(11, '박명단', 'COMPLETED'), entry(12, '최명단', 'CONFIRMED')],
    [],
  ));
  rerender(<RosterDialog sessionId={5} onAuthError={onAuthError} onClose={onClose} />);

  expect(screen.getByRole('button', { name: '선택한 1명 수료 처리' })).toBeEnabled();
});

test('실패 뒤에는 선택이 유지되고, 재조회로 선택이 0이 되면 확인 대화상자가 닫혀 재요청되지 않는다', async () => {
  complete.mockResolvedValue(null);
  const { rerender } = renderDialog();
  fireEvent.click(checkbox('박명단(11) 선택'));
  fireEvent.click(screen.getByRole('button', { name: '선택한 1명 수료 처리' }));
  fireEvent.click(within(screen.getByRole('dialog', { name: '수료 처리' })).getByRole('button', { name: '수료 처리' }));
  await waitFor(() => expect(reload).toHaveBeenCalledTimes(1));
  // 실패 뒤 선택 유지 (확인 대화상자가 열려 있어 뒤쪽 요소는 aria-hidden)
  expect(screen.getByRole('checkbox', { name: '박명단(11) 선택', hidden: true })).toBeChecked();
  expect(screen.getByRole('dialog', { name: '수료 처리' })).toBeInTheDocument();

  // 재조회 결과: 박명단이 이미 수료됨
  setRoster(rosterOf([entry(11, '박명단', 'COMPLETED'), entry(12, '최명단', 'CONFIRMED')], []));
  rerender(<RosterDialog sessionId={5} onAuthError={onAuthError} onClose={onClose} />);

  await waitFor(() => expect(screen.queryByRole('dialog', { name: '수료 처리' })).not.toBeInTheDocument());
  expect(complete).toHaveBeenCalledTimes(1);
});

test('재조회 중에는 확인 대화상자의 버튼이 비활성이다', () => {
  const { rerender } = renderDialog();
  fireEvent.click(checkbox('박명단(11) 선택'));
  fireEvent.click(screen.getByRole('button', { name: '선택한 1명 수료 처리' }));
  const confirmDialog = screen.getByRole('dialog', { name: '수료 처리' });
  expect(within(confirmDialog).getByRole('button', { name: '수료 처리' })).toBeEnabled();

  setRoster(standard(), { loading: true });
  rerender(<RosterDialog sessionId={5} onAuthError={onAuthError} onClose={onClose} />);

  expect(within(screen.getByRole('dialog', { name: '수료 처리' })).getByRole('button', { name: '수료 처리' })).toBeDisabled();
  // 재조회가 멈춰도 확인 대화상자를 [닫기]로 벗어날 수 있다
  const closeBtn = within(screen.getByRole('dialog', { name: '수료 처리' })).getByRole('button', { name: '닫기' });
  expect(closeBtn).toBeEnabled();
  fireEvent.click(closeBtn);
  expect(screen.queryByRole('dialog', { name: '수료 처리' })).not.toBeInTheDocument();
});

test('첫 조회 중(데이터 없음)에도 [닫기]로 닫을 수 있다', () => {
  setRoster(undefined, { loading: true });
  renderDialog();

  expect(screen.getByRole('button', { name: '닫기' })).toBeEnabled();
  fireEvent.click(screen.getByRole('button', { name: '닫기' }));
  expect(onClose).toHaveBeenCalledTimes(1);

  fireEvent.keyDown(screen.getByRole('dialog'), { key: 'Escape' });
  expect(onClose).toHaveBeenCalledTimes(2);
});

test('수료 처리 중(pending)에는 명단 대화상자를 [닫기]·Esc로 닫을 수 없다', () => {
  setCompletion({ pending: true });
  renderDialog();

  expect(screen.getByRole('button', { name: '닫기' })).toBeDisabled();
  fireEvent.keyDown(screen.getByRole('dialog', { name: '신임 팀장 리더십 2회차 명단' }), { key: 'Escape' });

  expect(onClose).not.toHaveBeenCalled();
});

test('다시 수료 처리를 시작하면 이전 결과 Alert가 사라진다', async () => {
  complete.mockResolvedValue({ completed: [11], failed: [] } satisfies CompletionResponse);
  renderDialog();
  fireEvent.click(checkbox('박명단(11) 선택'));
  fireEvent.click(screen.getByRole('button', { name: '선택한 1명 수료 처리' }));
  fireEvent.click(within(screen.getByRole('dialog', { name: '수료 처리' })).getByRole('button', { name: '수료 처리' }));
  expect(await screen.findByText('1명을 수료 처리했습니다.')).toBeInTheDocument();
  await waitFor(() => expect(screen.queryByRole('dialog', { name: '수료 처리' })).not.toBeInTheDocument());

  fireEvent.click(checkbox('최명단(12) 선택'));
  fireEvent.click(screen.getByRole('button', { name: '선택한 1명 수료 처리' }));

  expect(screen.queryByText('1명을 수료 처리했습니다.')).not.toBeInTheDocument();
});

test('두 표에 접근성 이름이 있다', () => {
  renderDialog();

  expect(screen.getByRole('table', { name: '확정·수료자 명단' })).toBeInTheDocument();
  expect(screen.getByRole('table', { name: '대기자 명단' })).toBeInTheDocument();
});

test('[닫기]는 onClose를 부른다', () => {
  renderDialog();

  fireEvent.click(screen.getByRole('button', { name: '닫기' }));

  expect(onClose).toHaveBeenCalled();
});
