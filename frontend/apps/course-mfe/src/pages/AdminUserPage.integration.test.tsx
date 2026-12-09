import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { useSession } from '@eduhub/common';
import { adminUserApi } from '../api/courseApi';
import { AdminUserPage } from './AdminUserPage';

// 훅은 mock하지 않고 API만 대신해, 서버 오류 메시지가 Alert까지 이어지는지 본다
jest.mock('@eduhub/common', () => ({
  ...jest.requireActual('@eduhub/common'),
  useSession: jest.fn(),
}));
jest.mock('../api/courseApi', () => ({
  adminUserApi: { getUsers: jest.fn(), deactivate: jest.fn(), activate: jest.fn() },
}));
const getUsers = adminUserApi.getUsers as jest.Mock;
const deactivate = adminUserApi.deactivate as jest.Mock;

const EMP = { id: 2, email: 'emp@x.com', name: '김사원', role: 'EMPLOYEE', active: true, createdAt: '2026-11-05T01:00:00' };

beforeEach(() => {
  (useSession as jest.Mock).mockReturnValue({ status: 'authenticated', user: { employeeId: 1, name: 'n', role: 'ADMIN' } });
  getUsers.mockReset().mockResolvedValue({ data: { content: [EMP], page: 0, size: 20, totalElements: 1, totalPages: 1 } });
  deactivate.mockReset();
});

test('409 서버 메시지가 Alert에 보이고 목록을 다시 조회한다', async () => {
  deactivate.mockRejectedValue({ response: { status: 409, data: { message: '자기 자신은 비활성화할 수 없습니다.' } } });
  const onUnauthorized = jest.fn();
  render(<AdminUserPage onUnauthorized={onUnauthorized} />);

  fireEvent.click(await screen.findByRole('button', { name: '비활성화' }));
  fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: '비활성화' }));

  expect(await screen.findByText('자기 자신은 비활성화할 수 없습니다.')).toBeInTheDocument();
  await waitFor(() => expect(getUsers).toHaveBeenCalledTimes(2));
  expect(onUnauthorized).not.toHaveBeenCalled();
});
