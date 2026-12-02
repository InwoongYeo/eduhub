import { fireEvent, render, screen } from '@testing-library/react';
import { act } from 'react';
import { App } from './App';
import { clearToken, getToken, saveToken } from './auth/employeeSession';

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

beforeEach(() => clearToken());

test('P1 토큰이 없으면 로그인 폼을 보여 준다', () => {
  render(<App />);
  expect(screen.getByText('로그인폼')).toBeInTheDocument();
  expect(screen.queryByRole('tab')).not.toBeInTheDocument();
});

test('P1 토큰이 있으면 탭 2개와 로그아웃을 보여 주고 탭을 전환한다', () => {
  saveToken('t');
  render(<App />);
  expect(screen.getAllByRole('tab')).toHaveLength(2);
  expect(screen.getByRole('button', { name: '로그아웃' })).toBeInTheDocument();
  expect(screen.getByText('과정 찾기 페이지')).toBeInTheDocument();

  fireEvent.click(screen.getByRole('tab', { name: '내 신청 내역' }));
  expect(screen.getByText('내 신청 내역 페이지')).toBeInTheDocument();
});

test('P1 로그아웃하면 토큰을 지우고 로그인 폼으로 간다', () => {
  saveToken('t');
  render(<App />);
  fireEvent.click(screen.getByRole('button', { name: '로그아웃' }));
  expect(screen.getByText('로그인폼')).toBeInTheDocument();
  expect(getToken()).toBeNull();
});

test('P1 로그인 성공 콜백이면 탭 화면으로 간다', () => {
  render(<App />);
  saveToken('t');
  fireEvent.click(screen.getByText('로그인폼'));
  expect(screen.getAllByRole('tab')).toHaveLength(2);
});

test('P1 페이지가 onAuthError를 호출하면 로그인 폼으로 간다', () => {
  saveToken('t');
  render(<App />);
  act(() => authErrorHandler());
  expect(screen.getByText('로그인폼')).toBeInTheDocument();
  expect(getToken()).toBeNull();
});

test('S7 인증 오류 뒤 다시 로그인하면 첫 탭부터 시작한다', () => {
  saveToken('t');
  render(<App />);
  fireEvent.click(screen.getByRole('tab', { name: '내 신청 내역' }));
  fireEvent.click(screen.getByRole('button', { name: '로그아웃' }));
  saveToken('t2');
  fireEvent.click(screen.getByText('로그인폼'));
  expect(screen.getByRole('tab', { name: '과정 찾기' })).toHaveAttribute('aria-selected', 'true');
});
