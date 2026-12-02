import { fireEvent, render, screen } from '@testing-library/react';
import { ConfirmDialog } from './ConfirmDialog';

const renderDialog = (props: Partial<Parameters<typeof ConfirmDialog>[0]> = {}) => {
  const onCancel = jest.fn();
  const onConfirm = jest.fn();
  render(
    <ConfirmDialog
      title="회차 종료"
      message="종료합니다."
      confirmLabel="종료"
      pending={false}
      onConfirm={onConfirm}
      onCancel={onCancel}
      {...props}
    />,
  );
  return { onCancel, onConfirm };
};

test('기본 취소 라벨과 Esc 닫기', () => {
  const { onCancel } = renderDialog();

  expect(screen.getByRole('button', { name: '취소' })).toBeEnabled();
  fireEvent.keyDown(screen.getByRole('dialog'), { key: 'Escape' });

  expect(onCancel).toHaveBeenCalledTimes(1);
});

test('cancelLabel을 바꿀 수 있다', () => {
  renderDialog({ cancelLabel: '닫기', confirmColor: 'primary' });

  expect(screen.getByRole('button', { name: '닫기' })).toBeInTheDocument();
  expect(screen.queryByRole('button', { name: '취소' })).not.toBeInTheDocument();
});

test('confirmDisabled는 확인 버튼만 막고 취소·Esc는 동작한다', () => {
  const { onCancel, onConfirm } = renderDialog({ confirmDisabled: true });

  expect(screen.getByRole('button', { name: '종료' })).toBeDisabled();
  expect(screen.getByRole('button', { name: '취소' })).toBeEnabled();
  fireEvent.click(screen.getByRole('button', { name: '취소' }));
  fireEvent.keyDown(screen.getByRole('dialog'), { key: 'Escape' });

  expect(onCancel).toHaveBeenCalledTimes(2);
  expect(onConfirm).not.toHaveBeenCalled();
});

test('pending 중에는 Esc로 닫히지 않고 버튼이 비활성이다', () => {
  const { onCancel } = renderDialog({ pending: true });

  fireEvent.keyDown(screen.getByRole('dialog'), { key: 'Escape' });

  expect(onCancel).not.toHaveBeenCalled();
  expect(screen.getByRole('button', { name: '취소' })).toBeDisabled();
  expect(screen.getByRole('button', { name: '종료' })).toBeDisabled();
});
