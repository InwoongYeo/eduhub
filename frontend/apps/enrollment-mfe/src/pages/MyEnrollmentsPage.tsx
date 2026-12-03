import { useState } from 'react';
import type { MyEnrollmentResponse, MyEnrollmentsStatusEnum } from '@eduhub/api-client';
import {
  Alert, Button, CircularProgress, MenuItem, Stack, Table, TableBody, TableCell, TableHead, TableRow, TextField,
  Typography,
} from '@mui/material';
import { ConfirmDialog } from '../components/ConfirmDialog';
import { ActionAlerts } from '../components/ActionAlerts';
import { cancelMessage, canCancel, formatDateTime, formatInstant, statusLabel } from '../domain/enrollmentView';
import { useEnrollmentActions } from '../hooks/useEnrollmentActions';
import { useMyEnrollments } from '../hooks/useMyEnrollments';

const FILTERS: { value: '' | MyEnrollmentsStatusEnum; label: string }[] = [
  { value: '', label: '전체' },
  { value: 'CONFIRMED', label: '확정' },
  { value: 'WAITING', label: '대기' },
  { value: 'CANCELLED', label: '취소' },
  { value: 'COMPLETED', label: '수료' },
];

/** 내 신청 내역 화면 (FR-07). 전체 목록(페이지 없음), 상태 필터, 취소. */
export function MyEnrollmentsPage({ onAuthError }: { onAuthError: () => void }) {
  const [filter, setFilter] = useState<'' | MyEnrollmentsStatusEnum>('');
  const { data, loading, error, reload } = useMyEnrollments(filter || undefined, onAuthError);
  const actions = useEnrollmentActions(onAuthError);
  const [cancelTarget, setCancelTarget] = useState<MyEnrollmentResponse>();
  const busy = actions.pending || loading; // 요청 중이거나 재조회 중에는 같은 요청을 다시 보내지 않는다
  const now = new Date();

  async function confirmCancel() {
    if (!cancelTarget) return;
    await actions.cancel(cancelTarget.sessionId);
    setCancelTarget(undefined);
    reload();
  }

  return (
    <Stack spacing={2}>
      <Typography variant="h5" component="h1">내 신청 내역</Typography>
      <TextField
        select
        label="상태"
        value={filter}
        onChange={(e) => {
          actions.clear(); // 이전 필터에서 낸 결과·실패 Alert는 지운다
          setFilter(e.target.value as '' | MyEnrollmentsStatusEnum);
        }}
        slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }}
        sx={{ maxWidth: 200 }}
      >
        {FILTERS.map((f) => (
          <MenuItem key={f.value} value={f.value}>{f.label}</MenuItem>
        ))}
      </TextField>
      {error && <Alert severity="error">{error}</Alert>}
      <ActionAlerts result={actions.result} error={actions.error} />
      {loading && !data ? (
        <CircularProgress />
      ) : data && data.length === 0 ? (
        <Typography>신청 내역이 없습니다</Typography>
      ) : (
        <Table>
          <TableHead>
            <TableRow>
              <TableCell>과정명</TableCell>
              <TableCell>회차 시작</TableCell>
              <TableCell>장소</TableCell>
              <TableCell>상태</TableCell>
              <TableCell>신청 일시</TableCell>
              <TableCell>동작</TableCell>
            </TableRow>
          </TableHead>
          <TableBody>
            {data?.map((e) => (
              <TableRow key={e.enrollmentId}>
                <TableCell>{e.courseTitle}</TableCell>
                <TableCell>{formatDateTime(e.sessionStartsAt)}</TableCell>
                <TableCell>{e.location}</TableCell>
                <TableCell>{statusLabel(e, now)}</TableCell>
                <TableCell>{formatInstant(e.appliedAt)}</TableCell>
                <TableCell>
                  {canCancel(e.status, e.sessionStartsAt, true, now) && (
                    <Button size="small" color="error" disabled={busy} onClick={() => setCancelTarget(e)}>취소</Button>
                  )}
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      )}
      {cancelTarget && (
        <ConfirmDialog
          title="신청 취소"
          message={cancelMessage(cancelTarget.status === 'WAITING')}
          confirmLabel="신청 취소"
          pending={busy}
          onConfirm={confirmCancel}
          onCancel={() => setCancelTarget(undefined)}
        />
      )}
    </Stack>
  );
}

// Module Federation 노출용 (shell이 기본 내보내기를 가져온다)
export default MyEnrollmentsPage;
