import { useEffect, useState } from 'react';
import {
  Alert, Button, Checkbox, Chip, CircularProgress, Dialog, DialogActions, DialogContent, DialogTitle, Stack, Table,
  TableBody, TableCell, TableHead, TableRow, Typography,
} from '@mui/material';
import {
  MAX_COMPLETIONS, entryStatusLabel, formatDateTime, formatInstant, isStarted, selectableIds, summarizeCompletion,
} from '../domain/rosterView';
import { useCompletion } from '../hooks/useCompletion';
import { useRoster } from '../hooks/useRoster';
import { ConfirmDialog } from './ConfirmDialog';

interface RosterDialogProps {
  sessionId: number;
  onAuthError: () => void;
  onClose: () => void;
}

/** 회차 명단·수료 처리 대화상자 (FR-08 UI, D-48). 렌더링하면 열린다. */
export function RosterDialog({ sessionId, onAuthError, onClose }: RosterDialogProps) {
  const roster = useRoster(sessionId, onAuthError);
  const completion = useCompletion(onAuthError);
  const [selected, setSelected] = useState<Set<number>>(new Set());
  const [confirming, setConfirming] = useState(false);
  const [outcome, setOutcome] = useState<ReturnType<typeof summarizeCompletion>>();

  const { data } = roster;
  const started = isStarted(data?.startsAt, new Date());
  const busy = completion.pending || roster.loading;
  const selectable = data ? selectableIds(data) : [];
  // 재조회로 선택 불가가 된 사번은 세지 않는다
  const chosen = selectable.filter((id) => selected.has(id));
  const k = chosen.length;
  const tooMany = k > MAX_COMPLETIONS;
  const checkDisabled = !started || busy;

  const toggleAll = () => setSelected(k === selectable.length ? new Set() : new Set(selectable));
  const toggleOne = (id: number) => {
    const next = new Set(selected);
    if (next.has(id)) next.delete(id);
    else next.add(id);
    setSelected(next);
  };

  // 재조회로 선택이 모두 사라지면 확인 대화상자도 닫는다 (낡은 선택으로 재요청 방지)
  useEffect(() => {
    if (confirming && k === 0) setConfirming(false);
  }, [confirming, k]);

  async function confirm() {
    if (!data) return;
    if (chosen.length === 0) {
      setConfirming(false);
      return;
    }
    const result = await completion.complete(sessionId, chosen);
    if (result === undefined) return; // 진행 중이라 무시된 호출
    if (result !== null) {
      setConfirming(false);
      setOutcome(summarizeCompletion(result, data));
      setSelected(new Set());
    }
    roster.reload();
  }

  return (
    <Dialog open onClose={completion.pending ? undefined : onClose} fullWidth maxWidth="md">
      <DialogTitle>{data ? `${data.courseTitle} ${data.sessionNo}회차 명단` : '회차 명단'}</DialogTitle>
      <DialogContent>
        {roster.error && <Alert severity="error">{roster.error}</Alert>}
        {roster.loading && !data && <CircularProgress />}
        {data && (
          <Stack spacing={2}>
            <Stack direction="row" spacing={1} alignItems="center" flexWrap="wrap">
              <Typography variant="body2">{formatDateTime(data.startsAt)} ~ {formatDateTime(data.endsAt)}</Typography>
              <Typography variant="body2">· {data.location}</Typography>
              {data.sessionStatus === 'OPEN'
                ? <Chip label="운영중" color="success" size="small" />
                : <Chip label="종료" size="small" />}
              <Typography variant="body2">확정 {data.confirmedCount}/{data.capacity}명</Typography>
              <Typography variant="body2">대기 {data.waiting.length}명</Typography>
            </Stack>
            {!started && <Alert severity="info">회차 시작 후 수료 처리할 수 있습니다.</Alert>}
            {outcome && (
              <Alert severity={outcome.severity}>
                {outcome.message}
                {outcome.failures.length > 0 && (
                  <ul>
                    {outcome.failures.map((f) => <li key={f}>{f}</li>)}
                  </ul>
                )}
              </Alert>
            )}
            <Typography variant="subtitle1" component="h3">확정·수료자</Typography>
            <Table size="small" aria-label="확정·수료자 명단">
              <TableHead>
                <TableRow>
                  <TableCell padding="checkbox">
                    <Checkbox
                      checked={selectable.length > 0 && k === selectable.length}
                      indeterminate={k > 0 && k < selectable.length}
                      disabled={checkDisabled || selectable.length === 0}
                      onChange={toggleAll}
                      inputProps={{ 'aria-label': '전체 선택' }}
                    />
                  </TableCell>
                  <TableCell>사번</TableCell>
                  <TableCell>이름</TableCell>
                  <TableCell>이메일</TableCell>
                  <TableCell>신청 일시</TableCell>
                  <TableCell>상태</TableCell>
                </TableRow>
              </TableHead>
              <TableBody>
                {data.confirmed.length === 0 && (
                  <TableRow><TableCell colSpan={6}>확정된 신청자가 없습니다.</TableCell></TableRow>
                )}
                {data.confirmed.map((e) => (
                  <TableRow key={e.enrollmentId}>
                    <TableCell padding="checkbox">
                      {e.status === 'CONFIRMED' && (
                        <Checkbox
                          checked={selected.has(e.employeeId)}
                          disabled={checkDisabled}
                          onChange={() => toggleOne(e.employeeId)}
                          inputProps={{ 'aria-label': `${e.name}(${e.employeeId}) 선택` }}
                        />
                      )}
                    </TableCell>
                    <TableCell>{e.employeeId}</TableCell>
                    <TableCell>{e.name}</TableCell>
                    <TableCell>{e.email}</TableCell>
                    <TableCell>{formatInstant(e.appliedAt)}</TableCell>
                    <TableCell>
                      <Chip
                        label={entryStatusLabel(e, started)}
                        color={e.status === 'COMPLETED' ? 'success' : 'primary'}
                        size="small"
                      />
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
            <Typography variant="subtitle1" component="h3">대기자</Typography>
            <Table size="small" aria-label="대기자 명단">
              <TableHead>
                <TableRow>
                  <TableCell>순번</TableCell>
                  <TableCell>사번</TableCell>
                  <TableCell>이름</TableCell>
                  <TableCell>이메일</TableCell>
                  <TableCell>신청 일시</TableCell>
                  <TableCell>상태</TableCell>
                </TableRow>
              </TableHead>
              <TableBody>
                {data.waiting.length === 0 && (
                  <TableRow><TableCell colSpan={6}>대기자가 없습니다.</TableCell></TableRow>
                )}
                {data.waiting.map((e) => (
                  <TableRow key={e.enrollmentId}>
                    <TableCell>{e.waitingNo}</TableCell>
                    <TableCell>{e.employeeId}</TableCell>
                    <TableCell>{e.name}</TableCell>
                    <TableCell>{e.email}</TableCell>
                    <TableCell>{formatInstant(e.appliedAt)}</TableCell>
                    <TableCell>{entryStatusLabel(e, started)}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </Stack>
        )}
      </DialogContent>
      <DialogActions sx={{ flexDirection: 'column', alignItems: 'flex-end' }}>
        {tooMany && (
          <Typography variant="body2" color="error">한 번에 {MAX_COMPLETIONS}명까지 처리할 수 있습니다.</Typography>
        )}
        <Stack direction="row" spacing={1}>
          <Button
            variant="contained"
            disabled={k === 0 || !started || busy || tooMany}
            onClick={() => {
              completion.clearError();
              setOutcome(undefined);
              setConfirming(true);
            }}
          >
            선택한 {k}명 수료 처리
          </Button>
          <Button onClick={onClose} disabled={completion.pending}>닫기</Button>
        </Stack>
      </DialogActions>
      {confirming && (
        <ConfirmDialog
          title="수료 처리"
          message={`${k}명을 수료 처리합니다. 수료는 취소할 수 없습니다.`}
          confirmLabel="수료 처리"
          cancelLabel="닫기"
          confirmColor="primary"
          pending={completion.pending}
          confirmDisabled={roster.loading}
          error={completion.error}
          onConfirm={confirm}
          onCancel={() => setConfirming(false)}
        />
      )}
    </Dialog>
  );
}
