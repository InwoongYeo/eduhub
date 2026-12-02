import { fireEvent, render, screen } from '@testing-library/react';
import { useOpenCourses } from '../hooks/useOpenCourses';
import { CourseSearchPage } from './CourseSearchPage';

jest.mock('../hooks/useOpenCourses');
const mounts: number[] = []; // 마운트될 때마다 courseId를 기록한다
jest.mock('../components/SessionEnrollDialog', () => {
  const { useEffect } = jest.requireActual('react');
  return {
    SessionEnrollDialog: ({ courseId, onClose }: { courseId: number; onClose: () => void }) => {
      useEffect(() => {
        mounts.push(courseId);
      }, []); // eslint-disable-line react-hooks/exhaustive-deps
      return (
        <div role="dialog">
          회차 표 {courseId}
          <button onClick={onClose}>닫기</button>
        </div>
      );
    },
  };
});
const mockCourses = useOpenCourses as jest.Mock;

const page = (content: object[], totalElements = content.length) => ({
  data: { content, page: 0, size: 10, totalElements, totalPages: 1 },
  loading: false,
  error: undefined,
});

const courses = [
  { id: 1, title: '자바 기초', category: '개발', status: 'OPEN', sessionCount: 2 },
  { id: 2, title: '리더십 입문', category: '리더십', status: 'OPEN', sessionCount: 1 },
];

beforeEach(() => {
  mockCourses.mockReset();
  mounts.length = 0;
});

test('과정 표를 보여 준다', () => {
  mockCourses.mockReturnValue(page(courses));
  render(<CourseSearchPage onAuthError={jest.fn()} />);
  expect(screen.getByRole('heading', { name: '과정 찾기' })).toBeInTheDocument();
  expect(screen.getByText('자바 기초')).toBeInTheDocument();
  expect(screen.getAllByText('운영중')).toHaveLength(2);
});

test('검색어를 훅에 전달하고 첫 페이지(0)로 돌아간다', () => {
  mockCourses.mockReturnValue(page(courses));
  render(<CourseSearchPage onAuthError={jest.fn()} />);
  fireEvent.change(screen.getByLabelText('과정명 검색'), { target: { value: '자바' } });
  expect(mockCourses).toHaveBeenLastCalledWith({ keyword: '자바', page: 0, size: 10 });
});

test('페이지는 0부터 전달하고 표시만 +1 한다', () => {
  mockCourses.mockReturnValue(page(courses, 25));
  render(<CourseSearchPage onAuthError={jest.fn()} />);
  expect(screen.getByText('1–10 of 25')).toBeInTheDocument();

  fireEvent.click(screen.getByRole('button', { name: /next page|다음/i }));
  expect(mockCourses).toHaveBeenLastCalledWith(expect.objectContaining({ page: 1 }));
});

test('행을 누르면 그 과정의 대화상자가 열리고 다른 과정은 새로 열린다', () => {
  mockCourses.mockReturnValue(page(courses));
  render(<CourseSearchPage onAuthError={jest.fn()} />);
  expect(screen.queryByRole('dialog')).not.toBeInTheDocument();

  fireEvent.click(screen.getByText('자바 기초'));
  expect(screen.getByRole('dialog')).toHaveTextContent('회차 표 1');

  fireEvent.click(screen.getByText('닫기'));
  expect(screen.queryByRole('dialog')).not.toBeInTheDocument();

  fireEvent.click(screen.getByText('리더십 입문'));
  expect(screen.getByRole('dialog')).toHaveTextContent('회차 표 2');
});

test('열린 상태에서 다른 과정을 열면 대화상자가 새로 마운트된다', () => {
  mockCourses.mockReturnValue(page(courses));
  render(<CourseSearchPage onAuthError={jest.fn()} />);
  fireEvent.click(screen.getByText('자바 기초'));
  fireEvent.click(screen.getByText('리더십 입문')); // 대화상자 뒤 행 클릭 (jsdom은 가림 없음)
  expect(mounts).toEqual([1, 2]);
});

test('검색 결과가 없으면 안내 문구를 보여 준다', () => {
  mockCourses.mockReturnValue(page([]));
  render(<CourseSearchPage onAuthError={jest.fn()} />);
  expect(screen.getByText('검색 결과가 없습니다')).toBeInTheDocument();
});

test('불러오기에 실패하면 에러를 보여 준다', () => {
  mockCourses.mockReturnValue({ data: undefined, loading: false, error: '과정 목록을 불러오지 못했습니다.' });
  render(<CourseSearchPage onAuthError={jest.fn()} />);
  expect(screen.getByRole('alert')).toHaveTextContent('과정 목록을 불러오지 못했습니다.');
});
