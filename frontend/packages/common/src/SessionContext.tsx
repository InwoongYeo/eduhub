import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState } from 'react';
import type { ReactNode } from 'react';
import { messageOf } from './apiError';
import { fetchMe, loginSession, logoutSession } from './session';
import type { SessionUser } from './session';

export interface SessionState {
  status: 'loading' | 'anonymous' | 'authenticated';
  user?: SessionUser;
  error?: string;
}

export interface SessionContextValue extends SessionState {
  /** 성공하면 로그인한 사용자를 돌려준다. 실패는 던진다 */
  login: (email: string, password: string) => Promise<SessionUser>;
  logout: () => Promise<void>;
  /** 401·403을 받았을 때 호출한다. 여러 번 불러도 같다 */
  markExpired: () => void;
}

const SessionContext = createContext<SessionContextValue | null>(null);

const ANONYMOUS: SessionState = { status: 'anonymous' };

export function SessionProvider({ children }: { children: ReactNode }) {
  const [state, setState] = useState<SessionState>({ status: 'loading' });
  // 상태 세대 번호: 시작 응답·login 성공·logout·markExpired가 서로 덮어쓰지 못하게 한다.
  // 시작 응답은 자기가 받은 번호가 아직 최신일 때만 반영하고, 다른 변경은 번호를 올려 진행 중인 응답을 무효화한다.
  const generation = useRef(0);
  // login끼리는 마지막으로 시작한 것만 반영한다 (실패한 login은 세대를 건드리지 않는다)
  const loginCount = useRef(0);

  useEffect(() => {
    const mine = ++generation.current;
    fetchMe()
      .then((user) => {
        if (mine !== generation.current) return;
        setState(user ? { status: 'authenticated', user } : ANONYMOUS);
      })
      .catch((e) => {
        if (mine !== generation.current) return;
        setState({ status: 'anonymous', error: messageOf(e, '세션 확인에 실패했습니다.') });
      });
    return () => {
      // 언마운트·StrictMode 재실행 때 앞선 응답을 무효화한다
      // eslint-disable-next-line react-hooks/exhaustive-deps -- DOM ref가 아닌 세대 번호라 정리 시점의 최신 값을 올리는 것이 의도다
      generation.current++;
    };
  }, []);

  const login = useCallback(async (email: string, password: string) => {
    const mineLogin = ++loginCount.current;
    const user = await loginSession(email, password);
    if (mineLogin === loginCount.current) {
      generation.current++;
      setState({ status: 'authenticated', user });
    }
    return user;
  }, []);

  const logout = useCallback(async () => {
    generation.current++;
    // 서버 호출이 실패해도(reject) 화면은 반드시 anonymous가 되게 finally에서 바꾼다
    try {
      await logoutSession();
    } finally {
      generation.current++;
      setState(ANONYMOUS);
    }
  }, []);

  const markExpired = useCallback(() => {
    generation.current++;
    setState(ANONYMOUS);
  }, []);

  const value = useMemo(
    () => ({ ...state, login, logout, markExpired }),
    [state, login, logout, markExpired],
  );
  return <SessionContext.Provider value={value}>{children}</SessionContext.Provider>;
}

export function useSession(): SessionContextValue {
  const ctx = useContext(SessionContext);
  if (!ctx) throw new Error('useSession은 SessionProvider 안에서만 쓸 수 있습니다.');
  return ctx;
}
