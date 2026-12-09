export type Role = 'ADMIN' | 'EMPLOYEE';

export interface MenuItem {
  label: string;
  path: string;
}

/** 로그인 뒤 이동할 next를 검사한다. 앱 내부 경로만 허용하고 아니면 null (열린 리다이렉트 방지) */
export function safeNext(next: string | null | undefined): string | null {
  if (!next || !next.startsWith('/')) return null;
  // 역슬래시와 제어 문자(탭·개행 등)는 브라우저가 슬래시로 바꾸거나 지우므로 //evil.com 우회가 된다
  // eslint-disable-next-line no-control-regex -- 제어 문자를 거르는 것이 목적이다
  if (next.startsWith('//') || next.includes('\\') || /[\u0000-\u001f\u007f]/.test(next)) return null;
  // 로그인 화면으로 다시 보내면 루프가 되므로 버린다
  if (/^\/login(?:[/?#]|$)/.test(next)) return null;
  return next;
}

export function homeOf(role: string | undefined): string {
  return role === 'ADMIN' ? '/admin/courses' : role === 'EMPLOYEE' ? '/enroll' : '/courses';
}

export function menuOf(role: string | undefined): MenuItem[] {
  const catalog = { label: '과정 목록', path: '/courses' };
  if (role === 'EMPLOYEE') {
    return [catalog, { label: '과정 찾기', path: '/enroll' }, { label: '내 신청 내역', path: '/my/enrollments' }];
  }
  if (role === 'ADMIN') {
    return [catalog, { label: '과정 관리', path: '/admin/courses' }, { label: '사용자 관리', path: '/admin/users' }];
  }
  return [catalog];
}
