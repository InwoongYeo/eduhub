import { fireEvent, render, screen } from '@testing-library/react';
import { useSession } from '@eduhub/common';
import { App } from './App';

jest.mock('@eduhub/common', () => ({
  ...jest.requireActual('@eduhub/common'),
  useSession: jest.fn(),
}));
const logout = jest.fn();
const markExpired = jest.fn();
const session = (status: string, role?: string, error?: string) =>
  (useSession as jest.Mock).mockReturnValue({
    status,
    error,
    user: role ? { employeeId: 1, name: 'n', role } : undefined,
    login: jest.fn(),
    logout,
    markExpired,
  });

// 탭 전환만 검증한다. 각 화면은 자기 테스트가 따로 검증한다
jest.mock('./pages/CourseListPage', () => ({ CourseListPage: () => <div>조회 화면</div> }));
jest.mock('./pages/AdminLoginForm', () => ({ AdminLoginForm: () => <div>로그인 폼</div> }));
let unauthorizedHandler: () => void = () => {};
jest.mock('./pages/AdminCoursePage', () => ({
  AdminCoursePage: ({ onUnauthorized }: { onUnauthorized: () => void }) => {
    unauthorizedHandler = onUnauthorized;
    return <div>관리 화면</div>;
  },
}));

jest.mock('./pages/AdminUserPage', () => ({ AdminUserPage: () => <div>사용자 화면</div> }));

beforeEach(() => {
  logout.mockReset().mockResolvedValue(undefined);
  markExpired.mockReset();
});

test('기본 탭은 과정 조회', () => {
  session('anonymous');
  render(<App />);

  expect(screen.getByText('조회 화면')).toBeInTheDocument();
  expect(screen.queryByText('관리 화면')).not.toBeInTheDocument();
});

test('세션이 없으면 과정 관리 탭에서 로그인 폼을 보여 준다', () => {
  session('anonymous');
  render(<App />);

  fireEvent.click(screen.getByRole('tab', { name: '과정 관리' }));

  expect(screen.getByText('로그인 폼')).toBeInTheDocument();
  expect(screen.queryByRole('button', { name: '로그아웃' })).not.toBeInTheDocument();
});

test('세션 확인 중이면 과정 관리 탭에서 스피너를 보여 준다', () => {
  session('loading');
  render(<App />);

  fireEvent.click(screen.getByRole('tab', { name: '과정 관리' }));

  expect(screen.getByRole('progressbar')).toBeInTheDocument();
  expect(screen.queryByText('로그인 폼')).not.toBeInTheDocument();
});

test('ADMIN 세션이면 과정 관리 탭에서 관리 화면을 보여 준다', () => {
  session('authenticated', 'ADMIN');
  render(<App />);

  fireEvent.click(screen.getByRole('tab', { name: '과정 관리' }));

  expect(screen.getByText('관리 화면')).toBeInTheDocument();
});

test('EMPLOYEE 세션이면 관리 화면 대신 로그인 폼을 보여 준다', () => {
  session('authenticated', 'EMPLOYEE');
  render(<App />);

  fireEvent.click(screen.getByRole('tab', { name: '과정 관리' }));

  expect(screen.getByText('로그인 폼')).toBeInTheDocument();
});

test('로그아웃하면 세션 로그아웃을 부른다', () => {
  session('authenticated', 'ADMIN');
  render(<App />);
  fireEvent.click(screen.getByRole('tab', { name: '과정 관리' }));

  fireEvent.click(screen.getByRole('button', { name: '로그아웃' }));

  expect(logout).toHaveBeenCalledTimes(1);
});

test('관리 화면이 onUnauthorized를 부르면 세션을 만료 처리한다', () => {
  session('authenticated', 'ADMIN');
  render(<App />);
  fireEvent.click(screen.getByRole('tab', { name: '과정 관리' }));

  unauthorizedHandler();

  expect(markExpired).toHaveBeenCalledTimes(1);
});

test('세션 확인 실패 메시지를 로그인 폼 위에 보여 준다', () => {
  session('anonymous', undefined, '세션 확인에 실패했습니다.');
  render(<App />);

  fireEvent.click(screen.getByRole('tab', { name: '과정 관리' }));

  expect(screen.getByRole('alert')).toHaveTextContent('세션 확인에 실패했습니다.');
  expect(screen.getByText('로그인 폼')).toBeInTheDocument();
});

test('ADMIN 세션이면 사용자 관리 탭에서 사용자 화면과 로그아웃 버튼을 보여 준다', () => {
  session('authenticated', 'ADMIN');
  render(<App />);

  fireEvent.click(screen.getByRole('tab', { name: '사용자 관리' }));

  expect(screen.getByText('사용자 화면')).toBeInTheDocument();
  expect(screen.queryByText('관리 화면')).not.toBeInTheDocument();
  expect(screen.getByRole('button', { name: '로그아웃' })).toBeInTheDocument();
});

test('세션이 없으면 사용자 관리 탭에서 로그인 폼을 보여 준다', () => {
  session('anonymous');
  render(<App />);

  fireEvent.click(screen.getByRole('tab', { name: '사용자 관리' }));

  expect(screen.getByText('로그인 폼')).toBeInTheDocument();
});
