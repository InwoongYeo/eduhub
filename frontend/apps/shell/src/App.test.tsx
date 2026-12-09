import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, useLocation } from 'react-router-dom';
import { useSession } from '@eduhub/common';
import { App } from './App';

jest.mock('@eduhub/common', () => ({
  ...jest.requireActual('@eduhub/common'),
  useSession: jest.fn(),
}));
jest.mock('courseMfe/CourseCatalog', () => ({ __esModule: true, default: () => <div>원격 과정 목록</div> }), {
  virtual: true,
});
jest.mock(
  'courseMfe/CourseAdmin',
  () => ({
    __esModule: true,
    default: ({ onUnauthorized }: { onUnauthorized: () => void }) => (
      <button onClick={onUnauthorized}>원격 관리 화면</button>
    ),
  }),
  { virtual: true },
);
jest.mock(
  'courseMfe/UserAdmin',
  () => ({
    __esModule: true,
    default: ({ onUnauthorized }: { onUnauthorized: () => void }) => (
      <button onClick={onUnauthorized}>원격 사용자 관리 화면</button>
    ),
  }),
  { virtual: true },
);
jest.mock(
  'enrollmentMfe/CourseSearch',
  () => ({
    __esModule: true,
    default: ({ onAuthError }: { onAuthError: () => void }) => <button onClick={onAuthError}>원격 과정 찾기</button>,
  }),
  { virtual: true },
);
let mockMineFails = false;
jest.mock(
  'enrollmentMfe/MyEnrollments',
  () => {
    if (mockMineFails) throw new Error('원격 로드 실패');
    return { __esModule: true, default: () => <div>원격 내 신청</div> };
  },
  { virtual: true },
);

const login = jest.fn();
const logout = jest.fn();
const markExpired = jest.fn();
const session = (status: string, role?: string) =>
  (useSession as jest.Mock).mockReturnValue({
    status,
    user: role ? { employeeId: 1, name: '홍길동', role } : undefined,
    login,
    logout,
    markExpired,
  });

function Where() {
  const l = useLocation();
  return <div data-testid="where">{l.pathname + l.search}</div>;
}
const renderAt = (path: string) =>
  render(
    <MemoryRouter initialEntries={[path]}>
      <App />
      <Where />
    </MemoryRouter>,
  );

beforeEach(() => {
  jest.clearAllMocks();
  mockMineFails = false;
  // 실제 markExpired처럼 이후 렌더에서는 비로그인이 된다
  markExpired.mockImplementation(() => session('anonymous'));
});

test('비로그인 /admin/courses는 /login?next=...로 간다', async () => {
  session('anonymous');
  renderAt('/admin/courses');
  expect(await screen.findByRole('heading', { name: '로그인' })).toBeInTheDocument();
  expect(screen.getByTestId('where')).toHaveTextContent('/login?next=%2Fadmin%2Fcourses');
});

test('외부 next는 무시하고 역할별 첫 화면으로 간다', async () => {
  session('authenticated', 'EMPLOYEE');
  renderAt('/login?next=https%3A%2F%2Fevil.com');
  expect(await screen.findByText('원격 과정 찾기')).toBeInTheDocument();
  expect(screen.getByTestId('where')).toHaveTextContent('/enroll');
});

test('로그인 실패 메시지를 보여 준다', async () => {
  session('anonymous');
  login.mockRejectedValue(new Error('x'));
  renderAt('/login');
  fireEvent.change(screen.getByLabelText(/이메일/), { target: { value: 'a@b.com' } });
  fireEvent.change(screen.getByLabelText(/비밀번호/), { target: { value: 'pw' } });
  fireEvent.click(screen.getByRole('button', { name: '로그인' }));
  expect(await screen.findByRole('alert')).toBeInTheDocument();
});

test('EMPLOYEE가 /admin/courses를 열면 권한 안내', async () => {
  session('authenticated', 'EMPLOYEE');
  renderAt('/admin/courses');
  expect(await screen.findByText('이 화면을 볼 권한이 없습니다.')).toBeInTheDocument();
  expect(screen.queryByText('원격 관리 화면')).not.toBeInTheDocument();
});

test('EMPLOYEE가 /admin/users를 열면 권한 안내', async () => {
  session('authenticated', 'EMPLOYEE');
  renderAt('/admin/users');
  expect(await screen.findByText('이 화면을 볼 권한이 없습니다.')).toBeInTheDocument();
  expect(screen.queryByText('원격 사용자 관리 화면')).not.toBeInTheDocument();
});

test('ADMIN의 /admin/users는 원격 화면이고 onUnauthorized는 로그인으로 보낸다', async () => {
  session('authenticated', 'ADMIN');
  renderAt('/admin/users');
  fireEvent.click(await screen.findByText('원격 사용자 관리 화면'));
  expect(markExpired).toHaveBeenCalled();
  expect(screen.getByTestId('where')).toHaveTextContent('/login?next=%2Fadmin%2Fusers');
});

test('역할별 메뉴', () => {
  session('authenticated', 'EMPLOYEE');
  const { unmount } = renderAt('/courses');
  expect(screen.getByRole('link', { name: '내 신청 내역' })).toBeInTheDocument();
  expect(screen.queryByRole('link', { name: '과정 관리' })).not.toBeInTheDocument();
  expect(screen.queryByRole('link', { name: '사용자 관리' })).not.toBeInTheDocument();
  expect(screen.getByText('홍길동')).toBeInTheDocument();
  unmount();
  session('authenticated', 'ADMIN');
  renderAt('/courses');
  expect(screen.getByRole('link', { name: '과정 관리' })).toBeInTheDocument();
  expect(screen.getByRole('link', { name: '사용자 관리' })).toBeInTheDocument();
  expect(screen.queryByRole('link', { name: '과정 찾기' })).not.toBeInTheDocument();
});

test('로그아웃하면 /courses로 간다', async () => {
  session('authenticated', 'EMPLOYEE');
  logout.mockResolvedValue(undefined);
  renderAt('/enroll');
  fireEvent.click(screen.getByRole('button', { name: '로그아웃' }));
  expect(logout).toHaveBeenCalled();
  await waitFor(() => expect(screen.getByTestId('where')).toHaveTextContent('/courses'));
});

test('원격 onAuthError는 markExpired 후 로그인 화면으로 보낸다', async () => {
  session('authenticated', 'EMPLOYEE');
  renderAt('/enroll');
  fireEvent.click(await screen.findByText('원격 과정 찾기'));
  expect(markExpired).toHaveBeenCalled();
  expect(screen.getByTestId('where')).toHaveTextContent('/login?next=%2Fenroll');
});

test('CourseAdmin의 onUnauthorized도 같은 처리', async () => {
  session('authenticated', 'ADMIN');
  renderAt('/admin/courses');
  fireEvent.click(await screen.findByText('원격 관리 화면'));
  expect(markExpired).toHaveBeenCalled();
  expect(screen.getByTestId('where')).toHaveTextContent('/login?next=%2Fadmin%2Fcourses');
});

test('원격 import 실패는 오류 문구를 보이고 메뉴는 살아 있다', async () => {
  jest.spyOn(console, 'error').mockImplementation(() => {});
  mockMineFails = true;
  session('authenticated', 'EMPLOYEE');
  renderAt('/my/enrollments');
  expect(await screen.findByText('화면을 불러오지 못했습니다.')).toBeInTheDocument();
  expect(screen.getByRole('link', { name: '과정 목록' })).toBeInTheDocument();
  // 실패한 경로에서 다른 경로로 가면 경계 상태가 남지 않는다
  fireEvent.click(screen.getByRole('link', { name: '과정 찾기' }));
  expect(await screen.findByText('원격 과정 찾기')).toBeInTheDocument();
  expect(screen.queryByText('화면을 불러오지 못했습니다.')).not.toBeInTheDocument();
});

test('같은 구조의 라우트(/enroll -> /my/enrollments)로 옮기면 두 번째 원격이 보인다', async () => {
  session('authenticated', 'EMPLOYEE');
  renderAt('/enroll');
  expect(await screen.findByText('원격 과정 찾기')).toBeInTheDocument();
  fireEvent.click(screen.getByRole('link', { name: '내 신청 내역' }));
  expect(await screen.findByText('원격 내 신청')).toBeInTheDocument();
  expect(screen.queryByText('원격 과정 찾기')).not.toBeInTheDocument();
});

test('없는 경로는 안내, /는 /courses로', async () => {
  session('anonymous');
  const { unmount } = renderAt('/nope');
  expect(screen.getByText('페이지를 찾을 수 없습니다.')).toBeInTheDocument();
  unmount();
  renderAt('/');
  expect(await screen.findByText('원격 과정 목록')).toBeInTheDocument();
});
