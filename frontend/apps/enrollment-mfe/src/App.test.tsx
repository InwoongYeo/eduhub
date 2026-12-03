import { fireEvent, render, screen } from '@testing-library/react';
import { act } from 'react';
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

jest.mock('./pages/EmployeeLoginForm', () => ({
  EmployeeLoginForm: ({ onLoggedIn }: { onLoggedIn: () => void }) => (
    <button onClick={onLoggedIn}>로그인폼</button>
  ),
}));
let authErrorHandler: () => void = () => {};
jest.mock('./pages/CourseSearchPage', () => ({
  CourseSearchPage: ({ onAuthError }: { onAuthError: () => void }) => {
    authErrorHandler = onAuthError;
    return <div>과정 찾기 페이지</div>;
  },
}));
jest.mock('./pages/MyEnrollmentsPage', () => ({
  MyEnrollmentsPage: () => <div>내 신청 내역 페이지</div>,
}));

beforeEach(() => {
  logout.mockReset().mockResolvedValue(undefined);
  markExpired.mockReset();
});

test('P1 세션이 없으면 로그인 폼을 보여 준다', () => {
  session('anonymous');
  render(<App />);
  expect(screen.getByText('로그인폼')).toBeInTheDocument();
  expect(screen.queryByRole('tab')).not.toBeInTheDocument();
});

test('P1 세션 확인 중이면 스피너를 보여 준다', () => {
  session('loading');
  render(<App />);
  expect(screen.getByRole('progressbar')).toBeInTheDocument();
  expect(screen.queryByText('로그인폼')).not.toBeInTheDocument();
});

test('P1 ADMIN 세션이면 임직원 화면 대신 로그인 폼을 보여 준다', () => {
  session('authenticated', 'ADMIN');
  render(<App />);
  expect(screen.getByText('로그인폼')).toBeInTheDocument();
});

test('P1 EMPLOYEE 세션이면 탭 2개와 로그아웃을 보여 주고 탭을 전환한다', () => {
  session('authenticated', 'EMPLOYEE');
  render(<App />);
  expect(screen.getAllByRole('tab')).toHaveLength(2);
  expect(screen.getByRole('button', { name: '로그아웃' })).toBeInTheDocument();
  expect(screen.getByText('과정 찾기 페이지')).toBeInTheDocument();

  fireEvent.click(screen.getByRole('tab', { name: '내 신청 내역' }));
  expect(screen.getByText('내 신청 내역 페이지')).toBeInTheDocument();
});

test('P1 로그아웃하면 세션 로그아웃을 부른다', () => {
  session('authenticated', 'EMPLOYEE');
  render(<App />);
  fireEvent.click(screen.getByRole('button', { name: '로그아웃' }));
  expect(logout).toHaveBeenCalledTimes(1);
});

test('P1 페이지가 onAuthError를 호출하면 세션을 만료 처리한다', () => {
  session('authenticated', 'EMPLOYEE');
  render(<App />);
  act(() => authErrorHandler());
  expect(markExpired).toHaveBeenCalledTimes(1);
});

test('S7 인증 오류 뒤 다시 로그인하면 첫 탭부터 시작한다', () => {
  session('authenticated', 'EMPLOYEE');
  const { rerender } = render(<App />);
  fireEvent.click(screen.getByRole('tab', { name: '내 신청 내역' }));
  act(() => authErrorHandler());
  // 만료로 로그인 폼, 이어서 다시 로그인한 세션
  session('anonymous');
  rerender(<App />);
  expect(screen.getByText('로그인폼')).toBeInTheDocument();
  session('authenticated', 'EMPLOYEE');
  rerender(<App />);
  expect(screen.getByRole('tab', { name: '과정 찾기' })).toHaveAttribute('aria-selected', 'true');
});

test('P1 로그인 성공 콜백이면 탭이 첫 탭(과정 찾기)으로 간다', () => {
  session('authenticated', 'EMPLOYEE');
  const { rerender } = render(<App />);
  fireEvent.click(screen.getByRole('tab', { name: '내 신청 내역' }));
  // 다른 사유로 로그인 폼이 보이는 상태(세션 없음)에서 폼의 성공 콜백이 호출된다
  session('anonymous');
  rerender(<App />);
  fireEvent.click(screen.getByText('로그인폼'));
  session('authenticated', 'EMPLOYEE');
  rerender(<App />);
  expect(screen.getByRole('tab', { name: '과정 찾기' })).toHaveAttribute('aria-selected', 'true');
});

test('S7 로그아웃 뒤 다시 로그인하면 첫 탭부터 시작한다', () => {
  session('authenticated', 'EMPLOYEE');
  const { rerender } = render(<App />);
  fireEvent.click(screen.getByRole('tab', { name: '내 신청 내역' }));
  fireEvent.click(screen.getByRole('button', { name: '로그아웃' }));
  expect(logout).toHaveBeenCalledTimes(1);
  session('anonymous');
  rerender(<App />);
  expect(screen.getByText('로그인폼')).toBeInTheDocument();
  session('authenticated', 'EMPLOYEE');
  rerender(<App />);
  expect(screen.getByRole('tab', { name: '과정 찾기' })).toHaveAttribute('aria-selected', 'true');
});

test('P1 세션 확인 실패 메시지를 로그인 폼 위에 보여 준다', () => {
  session('anonymous', undefined, '세션 확인에 실패했습니다.');
  render(<App />);
  expect(screen.getByRole('alert')).toHaveTextContent('세션 확인에 실패했습니다.');
  expect(screen.getByText('로그인폼')).toBeInTheDocument();
});
