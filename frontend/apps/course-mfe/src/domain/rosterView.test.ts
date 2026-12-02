import type { CompletionResponse, RosterEntry, RosterResponse } from '@eduhub/api-client';
import {
  entryStatusLabel, failureReasonLabel, formatDateTime, formatInstant, isStarted, parseLocalDateTime,
  selectableIds, summarizeCompletion,
} from './rosterView';

const entry = (employeeId: number, status: string, extra: Partial<RosterEntry> = {}) =>
  ({ enrollmentId: employeeId, employeeId, name: `직원${employeeId}`, email: '', status, appliedAt: '', waitingNo: null, ...extra }) as RosterEntry;

const roster = {
  confirmed: [entry(3, 'CONFIRMED'), entry(1, 'COMPLETED'), entry(2, 'CONFIRMED')],
  waiting: [entry(9, 'WAITING', { waitingNo: 1 })],
} as RosterResponse;

describe('isStarted', () => {
  const start = '2026-12-01T09:00:00';
  test('시작 1초 전 false, 정각 true, 이후 true', () => {
    expect(isStarted(start, new Date(2026, 11, 1, 8, 59, 59))).toBe(false);
    expect(isStarted(start, new Date(2026, 11, 1, 9, 0, 0))).toBe(true);
    expect(isStarted(start, new Date(2026, 11, 1, 9, 0, 1))).toBe(true);
  });
  test('없거나 잘못된 형식은 false', () => {
    const now = new Date(2030, 0, 1);
    expect(isStarted(undefined, now)).toBe(false);
    expect(isStarted('abc', now)).toBe(false);
  });
  test('초 없는 형식도 정각이 시작이다', () => {
    expect(isStarted('2026-12-01T09:00', new Date(2026, 11, 1, 8, 59, 59))).toBe(false);
    expect(isStarted('2026-12-01T09:00', new Date(2026, 11, 1, 9, 0, 0))).toBe(true);
  });
  test('초 없는 형식을 파싱한다', () => {
    expect(parseLocalDateTime('2026-12-01T09:30').getTime()).toBe(new Date(2026, 11, 1, 9, 30, 0).getTime());
    expect(Number.isNaN(parseLocalDateTime('2026-12-01').getTime())).toBe(true);
  });
});

test('selectableIds는 CONFIRMED만 표 순서대로', () => {
  expect(selectableIds(roster)).toEqual([3, 2]);
});

test('failureReasonLabel', () => {
  expect(failureReasonLabel('NOT_ENROLLED')).toBe('신청 내역 없음');
  expect(failureReasonLabel('WAITING')).toBe('대기자');
  expect(failureReasonLabel('CANCELLED')).toBe('취소된 신청');
  expect(failureReasonLabel('ALREADY_COMPLETED')).toBe('이미 수료됨');
  expect(failureReasonLabel('X')).toBe('X');
});

test('entryStatusLabel', () => {
  expect(entryStatusLabel(entry(1, 'CONFIRMED'), false)).toBe('확정');
  expect(entryStatusLabel(entry(1, 'COMPLETED'), true)).toBe('수료');
  expect(entryStatusLabel(entry(1, 'WAITING', { waitingNo: 2 }), false)).toBe('대기 2번');
  expect(entryStatusLabel(entry(1, 'WAITING', { waitingNo: 2 }), true)).toBe('대기 마감');
  expect(entryStatusLabel(entry(1, 'UNKNOWN'), false)).toBe('UNKNOWN'); // 모르는 status는 원문
});

describe('summarizeCompletion', () => {
  test('전원 성공', () => {
    const r = summarizeCompletion({ completed: [3, 2], failed: [] } as CompletionResponse, roster);
    expect(r).toEqual({ severity: 'success', message: '2명을 수료 처리했습니다.', failures: [] });
  });
  test('부분 실패: 이름 있음/없음', () => {
    const r = summarizeCompletion(
      { completed: [3], failed: [{ employeeId: 9, reason: 'WAITING' }, { employeeId: 77, reason: 'NOT_ENROLLED' }] } as CompletionResponse,
      roster,
    );
    expect(r.severity).toBe('warning');
    expect(r.message).toBe('1명 수료, 2명 실패');
    expect(r.failures).toEqual(['직원9(9): 대기자', '사번 77: 신청 내역 없음']);
  });
  test('completed 0건 전원 실패', () => {
    const r = summarizeCompletion({ completed: [], failed: [{ employeeId: 1, reason: 'ALREADY_COMPLETED' }] } as CompletionResponse, roster);
    expect(r.message).toBe('0명 수료, 1명 실패');
  });
});

test('formatInstant와 formatDateTime', () => {
  const d = new Date(2026, 11, 1, 9, 5);
  expect(formatInstant(d.toISOString())).toBe('2026-12-01 09:05');
  // UTC Instant를 로컬 getter 값과 맞춘다 (시간대와 무관하게 성립)
  const utc = new Date('2026-12-01T00:05:00Z');
  const pad2 = (n: number) => String(n).padStart(2, '0');
  expect(formatInstant('2026-12-01T00:05:00Z')).toBe(
    `${utc.getFullYear()}-${pad2(utc.getMonth() + 1)}-${pad2(utc.getDate())} ${pad2(utc.getHours())}:${pad2(utc.getMinutes())}`,
  );
  expect(formatInstant(undefined)).toBe('');
  expect(formatInstant('bad')).toBe('');
  expect(formatDateTime('2026-12-01T09:00:00')).toBe('2026-12-01 09:00');
  expect(formatDateTime(undefined)).toBe('');
});
