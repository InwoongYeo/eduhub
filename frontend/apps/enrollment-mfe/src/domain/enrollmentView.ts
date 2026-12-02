import type { MyEnrollmentResponse, SessionResponse } from '@eduhub/api-client';

// 회차 행·내 신청 내역의 표시 규칙 (설계 3.1). 브라우저 시각 기준의 안내일 뿐, 최종 판단은 서버(D-30, D-02).
// now는 항상 인자로 받는다.

export type SessionAction = 'ENROLL' | 'WAITLIST' | 'CANCEL' | 'NONE';
export interface SessionView {
  action: SessionAction;
  chip?: string; // 확정 / 대기 n번 / 대기 마감 / 취소함 / 수료
  note?: string; // 신청 마감
  rejoin?: true; // 취소했던 회차를 다시 신청하는 행 (이전 순번은 되돌리지 않는다는 안내용, D-02)
}

const LOCAL_DATE_TIME = /^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})(?::(\d{2}))?(?:\.\d+)?$/;

/** LocalDateTime 문자열(YYYY-MM-DDTHH:mm[:ss[.fraction]])을 현지 시각 Date로. 소수초는 무시한다 */
function parseLocal(value: string): Date {
  const m = LOCAL_DATE_TIME.exec(value);
  // 형식이 다르면(예: 시간대 포함) 엔진의 기본 해석에 맡긴다. 잘못된 값은 Invalid Date가 되어 시작 전으로 본다
  if (!m) return new Date(value);
  return new Date(+m[1], +m[2] - 1, +m[3], +m[4], +m[5], m[6] ? +m[6] : 0);
}

/** startsAt(시간대 없는 LocalDateTime 문자열)을 브라우저 현지 시각으로 해석해 now와 비교. 같으면 시작한 것 */
export function isStarted(startsAt: string, now: Date): boolean {
  const start = parseLocal(startsAt).getTime();
  return !Number.isNaN(start) && now.getTime() >= start;
}

// 취소 가능 판단은 한 곳에서: 확정·대기이고 회차가 열려 있으며 시작 전 (종료 회차의 신청은 취소 불가, E006·D-37)
function cancelable(status: string, started: boolean, sessionOpen: boolean): boolean {
  return (status === 'CONFIRMED' || status === 'WAITING') && sessionOpen && !started;
}

export function sessionView(
  session: SessionResponse,
  mine: MyEnrollmentResponse | undefined,
  now: Date,
): SessionView {
  // startsAt이 비어 있으면 시작 전으로 본다 (서버가 항상 주는 값이고 최종 판단은 서버)
  const started = session.startsAt ? isStarted(session.startsAt, now) : false;
  const open = session.status === 'OPEN';

  switch (mine?.status) {
    case 'CONFIRMED':
      return { action: cancelable(mine.status, started, open) ? 'CANCEL' : 'NONE', chip: '확정' };
    case 'WAITING':
      return cancelable(mine.status, started, open)
        ? { action: 'CANCEL', chip: `대기 ${mine.waitingNo ?? '?'}번` }
        : { action: 'NONE', chip: '대기 마감' };
    case 'COMPLETED':
      return { action: 'NONE', chip: '수료' };
    default: {
      const chip = mine?.status === 'CANCELLED' ? '취소함' : undefined;
      if (!open || started) return { action: 'NONE', chip, note: '신청 마감' };
      return {
        action: (session.remainingSeats ?? 0) > 0 ? 'ENROLL' : 'WAITLIST',
        chip,
        ...(mine?.status === 'CANCELLED' ? { rejoin: true as const } : {}),
      };
    }
  }
}

/** 내 신청 내역의 상태 표시 */
export function statusLabel(
  e: { status: string; waitingNo?: number | null; sessionStartsAt: string },
  now: Date,
): string {
  switch (e.status) {
    case 'CONFIRMED':
      return '확정';
    case 'WAITING':
      return isStarted(e.sessionStartsAt, now) ? '대기 마감' : `대기 ${e.waitingNo ?? '?'}번`;
    case 'CANCELLED':
      return '취소';
    case 'COMPLETED':
      return '수료';
    default:
      return e.status;
  }
}

/** 취소 버튼 노출: 확정·대기이고 회차가 열려 있으며 시작 전 */
export function canCancel(status: string, startsAt: string, sessionOpen: boolean, now: Date): boolean {
  return cancelable(status, isStarted(startsAt, now), sessionOpen);
}

/** 'YYYY-MM-DD HH:mm' (LocalDateTime 문자열 그대로) */
export function formatDateTime(value?: string): string {
  return value ? value.replace('T', ' ').slice(0, 16) : '';
}

const pad = (n: number) => String(n).padStart(2, '0');

/** Instant(Z)를 브라우저 현지 시각 'YYYY-MM-DD HH:mm'로 */
export function formatInstant(value?: string): string {
  if (!value) return '';
  const d = new Date(value);
  if (Number.isNaN(d.getTime())) return '';
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

/** 취소 확인 문구 (설계 3.2) */
export function cancelMessage(waiting: boolean): string {
  return waiting
    ? '취소하면 대기 순번을 잃습니다. 다시 신청하면 대기 맨 뒤로 갑니다'
    : '취소하면 자리가 다음 대기자에게 넘어가며 되돌릴 수 없습니다. 다시 신청하면 새 신청으로 처리됩니다';
}
