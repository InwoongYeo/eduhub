// 실제 SessionProvider를 쓰고 세션 API(authApi)만 가짜로 바꿔 로그인·로그아웃 흐름을 확인한다
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, useLocation } from 'react-router-dom';
import { authApi, SessionProvider } from '@eduhub/common';
import { App } from './App';

jest.mock('courseMfe/CourseCatalog', () => ({ __esModule: true, default: () => <div>원격 과정 목록</div> }), {
  virtual: true,
});
jest.mock('courseMfe/CourseAdmin', () => ({ __esModule: true, default: () => <div>원격 관리 화면</div> }), {
  virtual: true,
});
jest.mock('enrollmentMfe/CourseSearch', () => ({ __esModule: true, default: () => <div>원격 과정 찾기</div> }), {
  virtual: true,
});
jest.mock('enrollmentMfe/MyEnrollments', () => ({ __esModule: true, default: () => <div>원격 내 신청</div> }), {
  virtual: true,
});

const unauthorized = () => Promise.reject({ isAxiosError: true, response: { status: 401, data: {} } });
const user = (role: string) => ({ employeeId: 1, name: '홍길동', role });

function Where() {
  const l = useLocation();
  return <div data-testid="where">{l.pathname + l.search}</div>;
}
const renderAt = (path: string) =>
  render(
    <SessionProvider>
      <MemoryRouter initialEntries={[path]}>
        <App />
        <Where />
      </MemoryRouter>
    </SessionProvider>,
  );

afterEach(() => jest.restoreAllMocks());

test('비로그인 /admin/courses -> 로그인 -> 같은 라우터에서 next(/admin/courses)로 이동', async () => {
  jest.spyOn(authApi, 'me').mockImplementation(unauthorized as never);
  jest.spyOn(authApi, 'loginSession').mockResolvedValue({ data: user('ADMIN') } as never);
  renderAt('/admin/courses');
  expect(await screen.findByRole('heading', { name: '로그인' })).toBeInTheDocument();
  expect(screen.getByTestId('where')).toHaveTextContent('/login?next=%2Fadmin%2Fcourses');
  fireEvent.change(screen.getByLabelText(/이메일/), { target: { value: 'a@b.com' } });
  fireEvent.change(screen.getByLabelText(/비밀번호/), { target: { value: 'pw' } });
  fireEvent.click(screen.getByRole('button', { name: '로그인' }));
  expect(await screen.findByText('원격 관리 화면')).toBeInTheDocument();
  expect(screen.getByTestId('where')).toHaveTextContent(/^\/admin\/courses$/);
});

test('/enroll에서 로그아웃하면 /courses에 도착한다', async () => {
  jest.spyOn(authApi, 'me').mockResolvedValue({ data: user('EMPLOYEE') } as never);
  jest.spyOn(authApi, 'logout').mockResolvedValue({} as never);
  renderAt('/enroll');
  expect(await screen.findByText('원격 과정 찾기')).toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: '로그아웃' }));
  expect(await screen.findByText('원격 과정 목록')).toBeInTheDocument();
  await waitFor(() => expect(screen.getByRole('link', { name: '로그인' })).toBeInTheDocument());
  expect(screen.getByTestId('where')).toHaveTextContent(/^\/courses$/);
});
