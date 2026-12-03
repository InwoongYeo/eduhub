import { fireEvent, render, screen } from '@testing-library/react';
import { RemoteBoundary } from './RemoteBoundary';

test('load가 거부되면 오류 문구를 보이고, 다시 시도하면 load를 다시 불러 화면을 보인다', async () => {
  jest.spyOn(console, 'error').mockImplementation(() => {});
  const load = jest
    .fn()
    .mockRejectedValueOnce(new Error('network'))
    .mockResolvedValue({ default: () => <div>원격 화면</div> });
  render(<RemoteBoundary load={load} componentProps={{}} />);
  expect(await screen.findByText('화면을 불러오지 못했습니다.')).toBeInTheDocument();
  expect(load).toHaveBeenCalledTimes(1);
  fireEvent.click(screen.getByRole('button', { name: '다시 시도' }));
  expect(await screen.findByText('원격 화면')).toBeInTheDocument();
  expect(load).toHaveBeenCalledTimes(2);
});
