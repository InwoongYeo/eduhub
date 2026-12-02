import { Alert, Button, Dialog, DialogActions, DialogContent, DialogContentText, DialogTitle } from '@mui/material';

interface ConfirmDialogProps {
  title: string;
  message: string;
  confirmLabel: string;
  pending: boolean;
  error?: string;
  onConfirm: () => void;
  onCancel: () => void;
}

/** 신청 취소처럼 되돌릴 수 없는 작업의 확인 대화상자. 요청 중에는 닫히지 않는다. 렌더링하면 열린다. */
export function ConfirmDialog({ title, message, confirmLabel, pending, error, onConfirm, onCancel }: ConfirmDialogProps) {
  return (
    <Dialog open onClose={pending ? undefined : onCancel}>
      <DialogTitle>{title}</DialogTitle>
      <DialogContent>
        <DialogContentText>{message}</DialogContentText>
        {error && <Alert severity="error" sx={{ mt: 2 }}>{error}</Alert>}
      </DialogContent>
      <DialogActions>
        <Button onClick={onCancel} disabled={pending}>취소</Button>
        <Button color="error" onClick={onConfirm} disabled={pending}>{confirmLabel}</Button>
      </DialogActions>
    </Dialog>
  );
}
