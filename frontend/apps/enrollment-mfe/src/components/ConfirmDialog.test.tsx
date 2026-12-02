import { fireEvent, render, screen } from '@testing-library/react';
import { ConfirmDialog } from './ConfirmDialog';

const setup = (pending: boolean) => {
  const onConfirm = jest.fn();
  const onCancel = jest.fn();
  render(<ConfirmDialog title="제목" message="문구" confirmLabel="확인" pending={pending} onConfirm={onConfirm} onCancel={onCancel} />);
  return { onConfirm, onCancel };
};

test('W3 pending 중에는 버튼이 비활성이고 Esc로 닫히지 않는다', () => {
  const { onCancel } = setup(true);
  expect(screen.getByRole('button', { name: '확인' })).toBeDisabled();
  expect(screen.getByRole('button', { name: '취소' })).toBeDisabled();
  fireEvent.keyDown(screen.getByRole('dialog'), { key: 'Escape' });
  expect(onCancel).not.toHaveBeenCalled();
});

test('pending이 아니면 Esc로 닫힌다', () => {
  const { onCancel } = setup(false);
  fireEvent.keyDown(screen.getByRole('dialog'), { key: 'Escape' });
  expect(onCancel).toHaveBeenCalled();
});
