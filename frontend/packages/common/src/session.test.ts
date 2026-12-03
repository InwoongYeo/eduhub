import { authApi, fetchMe, loginSession, logoutSession } from './session';

const user = { employeeId: 1, name: '홍길동', role: 'EMPLOYEE' };

afterEach(() => jest.restoreAllMocks());

test('fetchMe: 200이면 사용자 반환', async () => {
  jest.spyOn(authApi, 'me').mockResolvedValue({ data: user } as never);
  await expect(fetchMe()).resolves.toEqual(user);
});

test('fetchMe: 401이면 null', async () => {
  jest.spyOn(authApi, 'me').mockRejectedValue({ response: { status: 401 } });
  await expect(fetchMe()).resolves.toBeNull();
});

test('fetchMe: 그 밖의 오류는 던진다', async () => {
  const err = { response: { status: 500 } };
  jest.spyOn(authApi, 'me').mockRejectedValue(err);
  await expect(fetchMe()).rejects.toBe(err);
});

test('loginSession: 이메일·비밀번호를 보내고 사용자 반환', async () => {
  const spy = jest.spyOn(authApi, 'loginSession').mockResolvedValue({ data: user } as never);
  await expect(loginSession('a@b.c', 'pw')).resolves.toEqual(user);
  expect(spy).toHaveBeenCalledWith({ email: 'a@b.c', password: 'pw' });
});

test('logoutSession: 서버 실패를 무시한다', async () => {
  jest.spyOn(authApi, 'logout').mockRejectedValue(new Error('network'));
  await expect(logoutSession()).resolves.toBeUndefined();
});

test('basePath가 비어 요청 URL이 같은 출처 상대 경로다', async () => {
  const axiosInstance = (authApi as unknown as { axios: { request: (c: { url: string }) => unknown } }).axios;
  const spy = jest.spyOn(axiosInstance, 'request').mockResolvedValue({ data: user } as never);
  await fetchMe();
  const url = (spy.mock.calls[0][0] as { url: string }).url;
  expect(url).toMatch(/^\/api\/v1\//);
});
