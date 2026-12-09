import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { useSession } from '@eduhub/common';
import { useAdminUsers } from '../hooks/useAdminUsers';
import { useUserActivation } from '../hooks/useUserActivation';
import { AdminUserPage } from './AdminUserPage';

jest.mock('@eduhub/common', () => ({
  ...jest.requireActual('@eduhub/common'),
  useSession: jest.fn(),
}));
jest.mock('../hooks/useAdminUsers');
jest.mock('../hooks/useUserActivation');
const mockList = useAdminUsers as jest.Mock;
const mockActivation = useUserActivation as jest.Mock;

const ME = { id: 1, email: 'admin@x.com', name: '교육담당', role: 'ADMIN', active: true, createdAt: '2026-11-05T01:00:00' };
const EMP = { id: 2, email: 'emp@x.com', name: '김사원', role: 'EMPLOYEE', active: true, createdAt: '2026-11-05T01:00:00' };
const OFF = { id: 3, email: 'off@x.com', name: '이사원', role: 'EMPLOYEE', active: false, createdAt: '2026-11-05T01:00:00' };

const list = (content: object[], extra: object = {}) => ({
  data: { content, page: 0, size: 20, totalElements: content.length, totalPages: 1 },
  loading: false,
  error: undefined,
  unauthorized: false,
  ...extra,
});

const lastListArgs = () => mockList.mock.calls[mockList.mock.calls.length - 1][0];

let activation: Record<string, unknown>;
const onUnauthorized = jest.fn();

beforeEach(() => {
  (useSession as jest.Mock).mockReturnValue({ status: 'authenticated', user: { employeeId: 1, name: 'n', role: 'ADMIN' } });
  mockList.mockReset().mockReturnValue(list([ME, EMP, OFF]));
  activation = {
    pendingId: undefined,
    error: undefined,
    unauthorized: false,
    clearError: jest.fn(),
    deactivate: jest.fn().mockResolvedValue({ ok: true, data: { userId: 2, active: false, cancelledConfirmed: 1, cancelledWaiting: 0, keptStarted: 1 } }),
    activate: jest.fn().mockResolvedValue({ ok: true, data: { ...OFF, active: true } }),
  };
  mockActivation.mockReset().mockImplementation(() => activation);
  onUnauthorized.mockReset();
});

test('UP1 역할·상태 라벨을 보여 주고 본인 행은 버튼을 비활성화한다', () => {
  render(<AdminUserPage onUnauthorized={onUnauthorized} />);

  const rows = screen.getAllByRole('row');
  expect(within(rows[1]).getByText('관리자')).toBeInTheDocument();
  expect(within(rows[1]).getByText('본인 계정')).toBeInTheDocument();
  expect(within(rows[1]).getByRole('button', { name: '비활성화' })).toBeDisabled();
  expect(within(rows[2]).getByText('임직원')).toBeInTheDocument();
  expect(within(rows[2]).getByRole('button', { name: '비활성화' })).toBeEnabled();
  expect(within(rows[3]).getByText('비활성')).toBeInTheDocument();
  expect(within(rows[3]).getByRole('button', { name: '다시 활성화' })).toBeEnabled();
});

test('UP2 비활성화: 확인 대화상자 문구, 확인 뒤 결과 Alert와 재조회', async () => {
  render(<AdminUserPage onUnauthorized={onUnauthorized} />);

  fireEvent.click(within(screen.getAllByRole('row')[2]).getByRole('button', { name: '비활성화' }));
  const dialog = screen.getByRole('dialog');
  expect(dialog).toHaveTextContent('김사원 (emp@x.com)');
  expect(dialog).toHaveTextContent('빈자리는 대기자에게 넘어갑니다');
  expect(dialog).toHaveTextContent('되돌아오지 않습니다');

  fireEvent.click(within(dialog).getByRole('button', { name: '비활성화' }));

  expect(await screen.findByText('김사원님을 비활성화했습니다. 확정 1건·대기 0건 취소, 시작했거나 종료된 회차 1건은 그대로 둡니다.')).toBeInTheDocument();
  expect(activation.deactivate).toHaveBeenCalledWith(2);
  await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
  expect(lastListArgs().reloadKey).toBe(1);
});

test('UP3 다시 활성화: 확인 없이 실행하고 Alert를 보여 준 뒤 재조회한다', async () => {
  render(<AdminUserPage onUnauthorized={onUnauthorized} />);

  fireEvent.click(screen.getByRole('button', { name: '다시 활성화' }));

  expect(await screen.findByText('다시 활성화했습니다. 취소된 신청은 복구되지 않습니다.')).toBeInTheDocument();
  expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  expect(activation.activate).toHaveBeenCalledWith(3);
  await waitFor(() => expect(lastListArgs().reloadKey).toBe(1));
});

test('UP4 훅의 오류 메시지를 Alert로 보여 준다', () => {
  activation.error = '사용자를 찾을 수 없습니다.';
  render(<AdminUserPage onUnauthorized={onUnauthorized} />);

  expect(screen.getByRole('alert')).toHaveTextContent('사용자를 찾을 수 없습니다.');
});

test('UP4 비활성화가 실패하면 성공 Alert 없이 대화상자를 닫고 재조회한다', async () => {
  (activation.deactivate as jest.Mock).mockResolvedValue({ ok: false, auth: false });
  render(<AdminUserPage onUnauthorized={onUnauthorized} />);

  fireEvent.click(within(screen.getAllByRole('row')[2]).getByRole('button', { name: '비활성화' }));
  fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: '비활성화' }));

  await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
  expect(screen.queryByText(/비활성화했습니다/)).not.toBeInTheDocument();
  expect(lastListArgs().reloadKey).toBe(1);
});

test('UP4 목록 조회 오류를 Alert로 보여 준다', () => {
  mockList.mockReturnValue(list([], { error: '사용자 목록을 불러오지 못했습니다.' }));
  render(<AdminUserPage onUnauthorized={onUnauthorized} />);

  expect(screen.getByRole('alert')).toHaveTextContent('사용자 목록을 불러오지 못했습니다.');
});

test('UP4 목록이 401이면 onUnauthorized를 부른다', () => {
  mockList.mockReturnValue(list([], { unauthorized: true }));
  render(<AdminUserPage onUnauthorized={onUnauthorized} />);

  expect(onUnauthorized).toHaveBeenCalled();
});

test('UP4 비활성화·활성화 요청이 401·403이면 onUnauthorized를 부른다', () => {
  activation.unauthorized = true;
  render(<AdminUserPage onUnauthorized={onUnauthorized} />);

  expect(onUnauthorized).toHaveBeenCalled();
});

test('검색어가 훅 인자로 전달된다', () => {
  render(<AdminUserPage onUnauthorized={onUnauthorized} />);

  fireEvent.change(screen.getByLabelText('이름·이메일 검색'), { target: { value: '김' } });

  expect(lastListArgs()).toMatchObject({ keyword: '김', page: 0, size: 20 });
});

test('인증 오류로 실패하면 재조회하지 않는다', async () => {
  (activation.deactivate as jest.Mock).mockResolvedValue({ ok: false, auth: true });
  render(<AdminUserPage onUnauthorized={onUnauthorized} />);

  fireEvent.click(within(screen.getAllByRole('row')[2]).getByRole('button', { name: '비활성화' }));
  fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: '비활성화' }));

  await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
  expect(lastListArgs().reloadKey).toBe(0);
});

test('(a) 진행 중이면 모든 행의 버튼이 비활성화된다', () => {
  activation.pendingId = 2;
  render(<AdminUserPage onUnauthorized={onUnauthorized} />);

  screen.getAllByRole('button', { name: /비활성화|다시 활성화/ }).forEach((b) => expect(b).toBeDisabled());
});

test('(b) 상태 필터는 active 인자 true/false/undefined로 전달하고 0쪽으로 돌린다', () => {
  render(<AdminUserPage onUnauthorized={onUnauthorized} />);

  fireEvent.mouseDown(screen.getByRole('combobox', { name: '상태' }));
  fireEvent.click(screen.getByRole('option', { name: '활성' }));
  expect(lastListArgs()).toMatchObject({ active: true, page: 0 });

  fireEvent.mouseDown(screen.getByRole('combobox', { name: '상태' }));
  fireEvent.click(screen.getByRole('option', { name: '비활성' }));
  expect(lastListArgs()).toMatchObject({ active: false, page: 0 });

  fireEvent.mouseDown(screen.getByRole('combobox', { name: '상태' }));
  fireEvent.click(screen.getByRole('option', { name: '전체' }));
  expect(lastListArgs().active).toBeUndefined();
});

test('(c) 페이지를 이동하면 page 인자가 바뀐다', () => {
  mockList.mockReturnValue({ ...list([ME]), data: { content: [ME], page: 0, size: 20, totalElements: 45, totalPages: 3 } });
  render(<AdminUserPage onUnauthorized={onUnauthorized} />);

  fireEvent.click(screen.getByRole('button', { name: /next page|다음/i }));

  expect(lastListArgs().page).toBe(1);
});

test('(d) 세션 user가 없으면 본인 행이 없다', () => {
  (useSession as jest.Mock).mockReturnValue({ status: 'anonymous', user: undefined });
  render(<AdminUserPage onUnauthorized={onUnauthorized} />);

  expect(screen.queryByText('본인 계정')).not.toBeInTheDocument();
  expect(within(screen.getAllByRole('row')[1]).getByRole('button', { name: '비활성화' })).toBeEnabled();
});

test('(e) 비활성화 대화상자를 취소하면 deactivate를 부르지 않는다', async () => {
  render(<AdminUserPage onUnauthorized={onUnauthorized} />);

  fireEvent.click(within(screen.getAllByRole('row')[2]).getByRole('button', { name: '비활성화' }));
  fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: '취소' }));

  await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
  expect(activation.deactivate).not.toHaveBeenCalled();
});

test('최종 검토: 현재 쪽이 범위를 벗어나면(마지막 행 처리 뒤) 마지막 쪽으로 옮긴다', async () => {
  mockList.mockReturnValue(list([EMP], { data: { content: [EMP], page: 0, size: 20, totalElements: 21, totalPages: 2 } }));
  render(<AdminUserPage onUnauthorized={onUnauthorized} />);
  fireEvent.click(screen.getByRole('button', { name: 'Go to next page' }));
  expect(lastListArgs().page).toBe(1);

  mockList.mockReturnValue(list([], { data: { content: [], page: 1, size: 20, totalElements: 20, totalPages: 1 } }));
  fireEvent.click(within(screen.getAllByRole('row')[1]).getByRole('button', { name: '비활성화' }));
  fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: '비활성화' }));

  await waitFor(() => expect(lastListArgs().page).toBe(0));
});

test('최종 검토: 빈 목록이면 안내 문구를 보여 준다', () => {
  mockList.mockReturnValue(list([]));
  render(<AdminUserPage onUnauthorized={onUnauthorized} />);
  expect(screen.getByText('조건에 맞는 사용자가 없습니다.')).toBeInTheDocument();
});

test('최종 검토: 검색 조건을 바꾸면 이전 결과 Alert를 지우고, 검색어는 100자로 제한한다', async () => {
  render(<AdminUserPage onUnauthorized={onUnauthorized} />);
  fireEvent.click(within(screen.getAllByRole('row')[3]).getByRole('button', { name: '다시 활성화' }));
  expect(await screen.findByText('다시 활성화했습니다. 취소된 신청은 복구되지 않습니다.')).toBeInTheDocument();

  const search = screen.getByLabelText('이름·이메일 검색');
  expect(search).toHaveAttribute('maxLength', '100');
  fireEvent.change(search, { target: { value: '김' } });
  expect(screen.queryByText('다시 활성화했습니다. 취소된 신청은 복구되지 않습니다.')).not.toBeInTheDocument();
});
