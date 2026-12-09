import { homeOf, menuOf, safeNext } from './navigation';

describe('safeNext', () => {
  test.each([
    ['/enroll', '/enroll'],
    ['/admin/courses?x=1', '/admin/courses?x=1'],
    ['//evil.com', null],
    ['https://evil.com', null],
    ['/\\evil', null],
    ['', null],
    [null, null],
    [undefined, null],
    ['/login', null],
    ['/login?next=/enroll', null],
    ['/loginx', '/loginx'],
    ['/\tevil', null],
    ['/%2Fevil', '/%2Fevil'],
    ['/login#x', null],
    ['/login/x', null],
    ['/a\\b', null],
  ])('%s -> %s', (input, expected) => {
    expect(safeNext(input as string | null | undefined)).toBe(expected);
  });
});

test('homeOf: 역할별 첫 화면', () => {
  expect(homeOf('EMPLOYEE')).toBe('/enroll');
  expect(homeOf('ADMIN')).toBe('/admin/courses');
  expect(homeOf(undefined)).toBe('/courses');
});

test('menuOf: 역할에 맞는 메뉴만', () => {
  expect(menuOf(undefined).map((m) => m.path)).toEqual(['/courses']);
  expect(menuOf('EMPLOYEE').map((m) => m.path)).toEqual(['/courses', '/enroll', '/my/enrollments']);
  expect(menuOf('ADMIN').map((m) => m.path)).toEqual(['/courses', '/admin/courses', '/admin/users']);
});
