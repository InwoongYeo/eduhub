import { Alert, Button, Dialog, DialogActions, DialogContent, DialogContentText, DialogTitle } from '@mui/material';

interface ConfirmDialogProps {
  title: string;
  message: string;
  confirmLabel: string;
  cancelLabel?: string;
  confirmColor?: 'error' | 'primary';
  pending: boolean;
  /** 확인 버튼만 막는다. 취소·Esc는 그대로 동작한다. */
  confirmDisabled?: boolean;
  error?: string;
  onConfirm: () => void;
  onCancel: () => void;
}

/** 종료·수료처럼 되돌릴 수 없는 작업의 확인 대화상자. 렌더링하면 열린다. 요청 중에는 닫히지 않는다. */
export function ConfirmDialog({
  title, message, confirmLabel, cancelLabel = '취소', confirmColor = 'error', pending, confirmDisabled = false, error, onConfirm, onCancel,
}: ConfirmDialogProps) {
  return (
    <Dialog open onClose={pending ? undefined : onCancel}>
      <DialogTitle>{title}</DialogTitle>
      <DialogContent>
        <DialogContentText>{message}</DialogContentText>
        {error && <Alert severity="error" sx={{ mt: 2 }}>{error}</Alert>}
      </DialogContent>
      <DialogActions>
        <Button onClick={onCancel} disabled={pending}>{cancelLabel}</Button>
        <Button color={confirmColor} onClick={onConfirm} disabled={pending || confirmDisabled}>{confirmLabel}</Button>
      </DialogActions>
    </Dialog>
  );
}
