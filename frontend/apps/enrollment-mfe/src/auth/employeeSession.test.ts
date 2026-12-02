import { clearToken, getToken, roleOf, saveToken } from './employeeSession';

/** 서명 없는 테스트용 JWT (base64url) */
function fakeJwt(claims: object): string {
  const encode = (o: object) => btoa(JSON.stringify(o)).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
  return `${encode({ alg: 'HS256' })}.${encode(claims)}.sig`;
}

beforeEach(() => sessionStorage.clear());

test('S1 토큰을 저장·조회·삭제한다 (키 eduhub.employeeToken)', () => {
  expect(getToken()).toBeNull();

  saveToken('abc');
  expect(getToken()).toBe('abc');
  expect(sessionStorage.getItem('eduhub.employeeToken')).toBe('abc');

  clearToken();
  expect(getToken()).toBeNull();
});

test('S2 roleOf는 role 클레임을 돌려주고, 깨진 토큰이거나 role이 없으면 null', () => {
  expect(roleOf(fakeJwt({ sub: '1', role: 'EMPLOYEE' }))).toBe('EMPLOYEE');
  expect(roleOf(fakeJwt({ sub: '1', role: 'ADMIN' }))).toBe('ADMIN');
  expect(roleOf(fakeJwt({ role: 'EMPLOYEE', memo: '>>>???~~~' }))).toBe('EMPLOYEE');
  expect(roleOf('not-a-jwt')).toBeNull();
  expect(roleOf('a.@@@.c')).toBeNull();
  expect(roleOf(fakeJwt({ sub: '1' }))).toBeNull();
});

test('S3 저장소 접근이 실패하면 getToken은 null이고 예외를 던지지 않는다', () => {
  const spy = jest.spyOn(Storage.prototype, 'getItem').mockImplementation(() => {
    throw new Error('denied');
  });

  expect(getToken()).toBeNull();
  spy.mockRestore();
});
