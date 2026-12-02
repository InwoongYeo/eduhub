import type { CompletionResponse, RosterEntry, RosterResponse } from '@eduhub/api-client';

// 명단·수료 화면의 표시 규칙 (설계 roster-ui, D-48). 브라우저 시각 기준의 안내일 뿐, 최종 판단은 서버.
// enrollment-mfe의 enrollmentView.ts와 겹치는 함수는 복사해 둔다 (D-47)

export const MAX_COMPLETIONS = 200;

const LOCAL_DATE_TIME = /^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})(?::(\d{2}))?(?:\.\d+)?$/;

/** LocalDateTime 문자열을 브라우저 현지 시각 Date로. 형식이 틀리면 Invalid Date */
export function parseLocalDateTime(value: string): Date {
  const m = LOCAL_DATE_TIME.exec(value);
  if (!m) return new Date(NaN);
  return new Date(+m[1], +m[2] - 1, +m[3], +m[4], +m[5], m[6] ? +m[6] : 0);
}

/** 시작 일시와 같거나 지났으면 true. 값이 없거나 잘못되면 false */
export function isStarted(startsAt: string | undefined, now: Date): boolean {
  if (!startsAt) return false;
  const start = parseLocalDateTime(startsAt).getTime();
  return !Number.isNaN(start) && now.getTime() >= start;
}

/** 수료 처리 대상으로 고를 수 있는 사번: 확정 명단 중 CONFIRMED, 표 순서 */
export function selectableIds(roster: RosterResponse): number[] {
  return roster.confirmed.filter((e) => e.status === 'CONFIRMED').map((e) => e.employeeId);
}

export function failureReasonLabel(reason: string): string {
  switch (reason) {
    case 'NOT_ENROLLED':
      return '신청 내역 없음';
    case 'WAITING':
      return '대기자';
    case 'CANCELLED':
      return '취소된 신청';
    case 'ALREADY_COMPLETED':
      return '이미 수료됨';
    default:
      return reason;
  }
}

export function entryStatusLabel(entry: RosterEntry, started: boolean): string {
  switch (entry.status) {
    case 'CONFIRMED':
      return '확정';
    case 'COMPLETED':
      return '수료';
    case 'WAITING':
      return started ? '대기 마감' : `대기 ${entry.waitingNo ?? '?'}번`;
    default:
      return entry.status;
  }
}

export function summarizeCompletion(
  result: CompletionResponse,
  roster: RosterResponse,
): { severity: 'success' | 'warning'; message: string; failures: string[] } {
  const done = result.completed.length;
  if (result.failed.length === 0) {
    return { severity: 'success', message: `${done}명을 수료 처리했습니다.`, failures: [] };
  }
  const people = [...roster.confirmed, ...roster.waiting];
  const failures = result.failed.map((f) => {
    const person = people.find((p) => p.employeeId === f.employeeId);
    const label = failureReasonLabel(f.reason);
    return person ? `${person.name}(${f.employeeId}): ${label}` : `사번 ${f.employeeId}: ${label}`;
  });
  return { severity: 'warning', message: `${done}명 수료, ${result.failed.length}명 실패`, failures };
}

const pad = (n: number) => String(n).padStart(2, '0');

/** Instant(Z)를 브라우저 현지 시각 'YYYY-MM-DD HH:mm'로. 없거나 잘못되면 '' */
export function formatInstant(value?: string): string {
  if (!value) return '';
  const d = new Date(value);
  if (Number.isNaN(d.getTime())) return '';
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

/** 'YYYY-MM-DD HH:mm' (LocalDateTime 문자열 그대로) */
export function formatDateTime(value?: string): string {
  return value ? value.replace('T', ' ').slice(0, 16) : '';
}
