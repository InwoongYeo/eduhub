import type { MyEnrollmentResponse, SessionResponse } from '@eduhub/api-client';
import { canCancel, formatDateTime, formatInstant, isStarted, sessionView, statusLabel } from './enrollmentView';

const now = new Date(2026, 11, 2, 12, 0, 0); // 현지 시각 2026-12-02 12:00
const FUTURE = '2026-12-10T10:00:00';
const PAST = '2026-12-01T10:00:00';

const session = (o: Partial<SessionResponse> = {}): SessionResponse => ({
  id: 1,
  startsAt: FUTURE,
  status: 'OPEN',
  capacity: 10,
  remainingSeats: 3,
  ...o,
});
const mine = (status: MyEnrollmentResponse['status'], waitingNo: number | null = null): MyEnrollmentResponse => ({
  enrollmentId: 1,
  sessionId: 1,
  courseTitle: 'c',
  sessionStartsAt: FUTURE,
  location: 'l',
  status,
  appliedAt: '2026-12-01T00:00:00Z',
  waitingNo,
});

test('V1 내 신청이 없고 자리가 있으면 [신청]', () => {
  expect(sessionView(session(), undefined, now)).toEqual({ action: 'ENROLL', chip: undefined });
});

test('V2 자리가 없으면 [대기 신청]', () => {
  expect(sessionView(session({ remainingSeats: 0 }), undefined, now).action).toBe('WAITLIST');
});

test('V3 종료된 회차 또는 시작 후면 버튼 없이 신청 마감', () => {
  expect(sessionView(session({ status: 'CLOSED' }), undefined, now)).toMatchObject({ action: 'NONE', note: '신청 마감' });
  expect(sessionView(session({ startsAt: PAST }), undefined, now)).toMatchObject({ action: 'NONE', note: '신청 마감' });
});

test('V4 시작 전 확정은 [취소]와 확정 칩', () => {
  expect(sessionView(session(), mine('CONFIRMED'), now)).toEqual({ action: 'CANCEL', chip: '확정' });
});

test('V5 시작 전 대기는 [취소]와 대기 n번 칩', () => {
  expect(sessionView(session(), mine('WAITING', 2), now)).toEqual({ action: 'CANCEL', chip: '대기 2번' });
});

test('V6 시작 후 확정은 동작 없음', () => {
  expect(sessionView(session({ startsAt: PAST }), mine('CONFIRMED'), now)).toEqual({ action: 'NONE', chip: '확정' });
});

test('V7 시작 후 대기는 대기 마감, 동작 없음', () => {
  expect(sessionView(session({ startsAt: PAST }), mine('WAITING', 1), now)).toEqual({ action: 'NONE', chip: '대기 마감' });
});

test('V8 수료는 동작 없음', () => {
  expect(sessionView(session({ startsAt: PAST, status: 'CLOSED' }), mine('COMPLETED'), now)).toEqual({
    action: 'NONE',
    chip: '수료',
  });
});

test('V9 취소함은 다시 [신청]/[대기 신청], 마감이면 버튼 없음', () => {
  expect(sessionView(session(), mine('CANCELLED'), now)).toEqual({ action: 'ENROLL', chip: '취소함', rejoin: true });
  expect(sessionView(session({ remainingSeats: 0 }), mine('CANCELLED'), now)).toEqual({ action: 'WAITLIST', chip: '취소함', rejoin: true });
  expect(sessionView(session({ status: 'CLOSED' }), mine('CANCELLED'), now)).toMatchObject({
    action: 'NONE',
    chip: '취소함',
    note: '신청 마감',
  });
  expect(sessionView(session({ status: 'CLOSED' }), mine('CANCELLED'), now)).not.toHaveProperty('rejoin');
  // 신청 이력이 없으면 rejoin이 없다
  expect(sessionView(session({ remainingSeats: 0 }), undefined, now)).not.toHaveProperty('rejoin');
});

test('경계: startsAt이 now와 같으면 시작한 것으로 본다', () => {
  const at = '2026-12-02T12:00:00';
  expect(isStarted(at, now)).toBe(true);
  expect(isStarted('2026-12-02T12:00:01', now)).toBe(false);
  expect(sessionView(session({ startsAt: at }), undefined, now).action).toBe('NONE');
  expect(sessionView(session({ startsAt: at }), mine('CONFIRMED'), now).action).toBe('NONE');
});

test('V10 종료(CLOSED) 회차의 확정·대기는 시작 전·후 모두 동작 없음 (확정 / 대기 마감)', () => {
  for (const startsAt of [FUTURE, PAST]) {
    const closed = session({ status: 'CLOSED', startsAt });
    expect(sessionView(closed, mine('CONFIRMED'), now)).toEqual({ action: 'NONE', chip: '확정' });
    expect(sessionView(closed, mine('WAITING', 2), now)).toEqual({ action: 'NONE', chip: '대기 마감' });
  }
});

test('V11 sessionView와 canCancel은 같은 규칙이다', () => {
  for (const status of ['OPEN', 'CLOSED'] as const) {
    for (const startsAt of [FUTURE, PAST]) {
      for (const st of ['CONFIRMED', 'WAITING'] as const) {
        const view = sessionView(session({ status, startsAt }), mine(st, 1), now);
        expect(view.action === 'CANCEL').toBe(canCancel(st, startsAt, status === 'OPEN', now));
      }
    }
  }
});

test('마이크로초가 붙은 LocalDateTime도 현지 시각으로 해석한다 (소수초 무시)', () => {
  expect(isStarted('2026-12-02T12:00:00.123456', now)).toBe(true);
  expect(isStarted('2026-12-02T12:00:01.999999', now)).toBe(false);
  expect(isStarted('2026-12-02T12:00', now)).toBe(true);
});

test('startsAt이 없으면 시작 전으로 본다', () => {
  expect(sessionView(session({ startsAt: undefined }), undefined, now).action).toBe('ENROLL');
  expect(sessionView(session({ startsAt: undefined }), mine('CONFIRMED'), now).action).toBe('CANCEL');
});

test('statusLabel: 확정·대기 n번·대기 마감·취소·수료', () => {
  const base = { sessionStartsAt: FUTURE };
  expect(statusLabel({ ...base, status: 'CONFIRMED' }, now)).toBe('확정');
  expect(statusLabel({ ...base, status: 'WAITING', waitingNo: 3 }, now)).toBe('대기 3번');
  expect(statusLabel({ sessionStartsAt: PAST, status: 'WAITING', waitingNo: 3 }, now)).toBe('대기 마감');
  expect(statusLabel({ ...base, status: 'CANCELLED' }, now)).toBe('취소');
  expect(statusLabel({ ...base, status: 'COMPLETED' }, now)).toBe('수료');
});

test('canCancel: 확정·대기이고 열린 회차이며 시작 전일 때만', () => {
  expect(canCancel('CONFIRMED', FUTURE, true, now)).toBe(true);
  expect(canCancel('WAITING', FUTURE, true, now)).toBe(true);
  expect(canCancel('CONFIRMED', PAST, true, now)).toBe(false);
  expect(canCancel('CONFIRMED', '2026-12-02T12:00:00', true, now)).toBe(false);
  expect(canCancel('CONFIRMED', FUTURE, false, now)).toBe(false);
  expect(canCancel('CANCELLED', FUTURE, true, now)).toBe(false);
  expect(canCancel('COMPLETED', FUTURE, true, now)).toBe(false);
});

test('formatDateTime은 LocalDateTime 문자열을 그대로 YYYY-MM-DD HH:mm으로', () => {
  expect(formatDateTime('2026-12-10T10:00:00')).toBe('2026-12-10 10:00');
  expect(formatDateTime(undefined)).toBe('');
});

test('formatInstant는 Instant를 브라우저 현지 시각으로 바꾼다', () => {
  const iso = '2026-12-01T23:30:00Z';
  const d = new Date(iso);
  const p = (n: number) => String(n).padStart(2, '0');
  const expected = `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`;
  expect(formatInstant(iso)).toBe(expected);
  expect(formatInstant(undefined)).toBe('');
  expect(formatInstant('invalid')).toBe('');
});
