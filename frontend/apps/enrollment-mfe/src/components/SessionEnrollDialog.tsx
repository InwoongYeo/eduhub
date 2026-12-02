import { useState } from 'react';
import type { SessionResponse } from '@eduhub/api-client';
import {
  Alert, Button, Chip, CircularProgress, Dialog, DialogActions, DialogContent, DialogTitle, Stack, Table, TableBody,
  TableCell, TableHead, TableRow, Typography,
} from '@mui/material';
import { cancelMessage, formatDateTime, sessionView } from '../domain/enrollmentView';
import { useCourseSessions } from '../hooks/useCourseSessions';
import { useEnrollmentActions } from '../hooks/useEnrollmentActions';
import { ActionAlerts } from './ActionAlerts';
import { ConfirmDialog } from './ConfirmDialog';

interface SessionEnrollDialogProps {
  courseId: number;
  onAuthError: () => void;
  onClose: () => void;
}

/** 과정 설명과 회차 표. 회차별 내 상태·동작은 sessionView가 정한다 (설계 3.1). 렌더링하면 열린다. */
export function SessionEnrollDialog({ courseId, onAuthError, onClose }: SessionEnrollDialogProps) {
  const { course, mineBySession, loading, error: loadError, reload } = useCourseSessions(courseId, onAuthError);
  const actions = useEnrollmentActions(onAuthError);
  const [cancelTarget, setCancelTarget] = useState<SessionResponse>();
  const busy = actions.pending || loading; // 요청 중이거나 재조회 중에는 같은 요청을 다시 보내지 않는다
  const now = new Date();

  async function enroll(session: SessionResponse) {
    if (session.id === undefined) return;
    await actions.enroll(session.id); // 성공·실패 모두 남은 자리·순번이 바뀌었을 수 있어 다시 불러온다
    reload();
  }

  async function confirmCancel() {
    if (!cancelTarget || cancelTarget.id === undefined) return;
    await actions.cancel(cancelTarget.id);
    setCancelTarget(undefined);
    reload();
  }

  const cancelWaiting = cancelTarget?.id !== undefined && mineBySession.get(cancelTarget.id)?.status === 'WAITING';

  return (
    <Dialog open onClose={actions.pending ? undefined : onClose} fullWidth maxWidth="md">
      <DialogTitle>{course?.title ?? '과정 정보'}</DialogTitle>
      <DialogContent>
        <Stack spacing={2}>
          {loadError && <Alert severity="error">{loadError}</Alert>}
          <ActionAlerts result={actions.result} error={actions.error} />
          {loading && !course && <CircularProgress />}
          {course && (
            <>
              <Typography>{course.description}</Typography>
              {!course.sessions?.length && <Typography>등록된 회차가 없습니다</Typography>}
              <Table size="small">
                <TableHead>
                  <TableRow>
                    <TableCell>회차</TableCell>
                    <TableCell>일정</TableCell>
                    <TableCell>장소</TableCell>
                    <TableCell>정원</TableCell>
                    <TableCell>남은 자리</TableCell>
                    <TableCell>내 상태</TableCell>
                    <TableCell>동작</TableCell>
                  </TableRow>
                </TableHead>
                <TableBody>
                  {course.sessions?.map((s) => {
                    const view = sessionView(s, s.id === undefined ? undefined : mineBySession.get(s.id), now);
                    return (
                      <TableRow key={s.id}>
                        <TableCell>{s.sessionNo}</TableCell>
                        <TableCell>{formatDateTime(s.startsAt)} ~ {formatDateTime(s.endsAt)}</TableCell>
                        <TableCell>{s.location}</TableCell>
                        <TableCell>{s.capacity}</TableCell>
                        <TableCell>{s.remainingSeats}</TableCell>
                        <TableCell>{view.chip && <Chip label={view.chip} size="small" />}</TableCell>
                        <TableCell>
                          {view.action === 'ENROLL' && (
                            <Button size="small" variant="contained" disabled={busy} onClick={() => enroll(s)}>신청</Button>
                          )}
                          {view.action === 'WAITLIST' && (
                            <Stack spacing={0.5} alignItems="flex-start">
                              <Button size="small" variant="contained" disabled={busy} onClick={() => enroll(s)}>대기 신청</Button>
                              {view.rejoin && (
                                <Typography variant="caption" color="text.secondary">이전 순번은 되돌리지 않습니다</Typography>
                              )}
                            </Stack>
                          )}
                          {view.action === 'CANCEL' && (
                            <Button size="small" color="error" disabled={busy} onClick={() => setCancelTarget(s)}>취소</Button>
                          )}
                          {view.note}
                        </TableCell>
                      </TableRow>
                    );
                  })}
                </TableBody>
              </Table>
            </>
          )}
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose} disabled={actions.pending}>닫기</Button>
      </DialogActions>
      {cancelTarget && (
        <ConfirmDialog
          title="신청 취소"
          message={cancelMessage(cancelWaiting)}
          confirmLabel="신청 취소"
          pending={busy}
          onConfirm={confirmCancel}
          onCancel={() => setCancelTarget(undefined)}
        />
      )}
    </Dialog>
  );
}
