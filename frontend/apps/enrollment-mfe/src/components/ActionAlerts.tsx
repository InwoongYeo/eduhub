import { Alert } from '@mui/material';
import type { ActionResult } from '../hooks/useEnrollmentActions';

/** 신청·취소 결과와 실패를 Alert로 보여 준다 */
export function ActionAlerts({ result, error }: { result?: ActionResult; error?: string }) {
  return (
    <>
      {result?.kind === 'CONFIRMED' && <Alert severity="success">신청이 확정되었습니다</Alert>}
      {result?.kind === 'WAITING' && (
        <Alert severity="info">정원이 차서 대기 {result.waitingNo ?? '?'}번으로 등록되었습니다</Alert>
      )}
      {result?.kind === 'CANCELLED' && <Alert severity="success">신청이 취소되었습니다</Alert>}
      {error && <Alert severity="error">{error}</Alert>}
    </>
  );
}
