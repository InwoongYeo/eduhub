import { useRef, useState } from 'react';
import { messageOf, useSession } from '@eduhub/common';

/** 임직원 로그인 훅. 로그인 뒤 역할이 EMPLOYEE가 아니면 로그아웃하고 거부한다 (D-38, D-49). */
export function useEmployeeLogin() {
  const session = useSession();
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
      const user = await session.login(email, password);
      if (user.role !== 'EMPLOYEE') {
        await session.logout();
        setError('임직원만 사용할 수 있습니다');
        return false;
      }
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
