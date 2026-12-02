import { useRef, useState } from 'react';
import { authApi } from '../api/enrollmentApi';
import { messageOf } from '../api/apiError';
import { roleOf, saveToken } from '../auth/employeeSession';

/** 임직원 로그인 훅. EMPLOYEE 역할일 때만 토큰을 저장한다 (D-38). */
export function useEmployeeLogin() {
  const [pending, setPending] = useState(false);
  const [error, setError] = useState<string>();
  const inFlight = useRef(false); // 요청 중 재호출 무시 (state는 같은 렌더 안 연속 호출을 막지 못한다)

  /** 성공하면 true. 실패 사유는 error에 담긴다. */
  async function login(email: string, password: string): Promise<boolean> {
    if (inFlight.current) return false;
    inFlight.current = true;
    setPending(true);
    setError(undefined);
    try {
      const response = await authApi.login({ email, password });
      const token = response.data.accessToken;
      if (!token || roleOf(token) !== 'EMPLOYEE') {
        setError('임직원만 사용할 수 있습니다');
        return false;
      }
      saveToken(token);
      return true;
    } catch (e) {
      setError(messageOf(e, '로그인하지 못했습니다.'));
      return false;
    } finally {
      inFlight.current = false;
      setPending(false);
    }
  }

  return { login, pending, error };
}
