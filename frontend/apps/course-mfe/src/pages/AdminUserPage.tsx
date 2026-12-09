import { useEffect, useState } from 'react';
import type { AdminUserResponse } from '@eduhub/api-client';
import {
  Alert, Button, Chip, CircularProgress, MenuItem, Stack, Table, TableBody, TableCell, TableHead, TablePagination, TableRow, TextField, Typography,
} from '@mui/material';
import { useSession } from '@eduhub/common';
import { ConfirmDialog } from '../components/ConfirmDialog';
import { actionOf, deactivationMessage, roleLabel } from '../domain/userAdminView';
import { useAdminUsers } from '../hooks/useAdminUsers';
import { useUserActivation } from '../hooks/useUserActivation';

const PAGE_SIZE = 20;

type ActiveFilter = '' | 'true' | 'false'; // 빈 값은 전체

/** 사용자 관리 화면 (D-68). 데이터는 훅에서만 받는다. 401·403이면 onUnauthorized를 호출한다. */
export function AdminUserPage({ onUnauthorized }: { onUnauthorized: () => void }) {
  const { user: me } = useSession();
  const myId = me?.employeeId;

  const [keyword, setKeyword] = useState('');
  const [activeFilter, setActiveFilter] = useState<ActiveFilter>('');
  const [page, setPage] = useState(0); // API와 MUI 모두 0부터, 표시만 +1
  const [reloadKey, setReloadKey] = useState(0);
  const [target, setTarget] = useState<AdminUserResponse>();
  const [notice, setNotice] = useState<string>();

  const active = activeFilter === '' ? undefined : activeFilter === 'true';
  const list = useAdminUsers({ keyword, active, page, size: PAGE_SIZE, reloadKey });
  const activation = useUserActivation();

  const unauthorized = list.unauthorized || activation.unauthorized;
  useEffect(() => {
    if (unauthorized) onUnauthorized();
  }, [unauthorized, onUnauthorized]);

  // 마지막 쪽의 마지막 행이 처리돼(예: 활성 필터에서 비활성화) 현재 쪽이 범위를 벗어나면 마지막 쪽으로 옮긴다
  const totalPages = list.data?.totalPages;
  useEffect(() => {
    if (!list.loading && totalPages !== undefined && page > 0 && page >= totalPages) {
      setPage(Math.max(0, totalPages - 1));
    }
  }, [list.loading, totalPages, page]);

  const reloadList = () => setReloadKey((k) => k + 1);
  const busyAny = activation.pendingId !== undefined; // 진행 중에는 모든 행의 동작을 막는다

  function openDeactivate(user: AdminUserResponse) {
    if (busyAny) return;
    activation.clearError();
    setNotice(undefined);
    setTarget(user);
  }

  async function confirmDeactivate() {
    if (busyAny || !target || target.id === undefined) return;
    const result = await activation.deactivate(target.id);
    setTarget(undefined);
    if (!result) return;
    if (result.ok) setNotice(deactivationMessage(target.name ?? '', result.data));
    if (!result.ok && result.auth) return; // 인증 오류면 shell이 로그인으로 보낸다
    reloadList(); // 실패(404·409)해도 최신 상태를 다시 본다
  }

  async function reactivate(user: AdminUserResponse) {
    if (busyAny || user.id === undefined) return;
    activation.clearError();
    setNotice(undefined);
    const result = await activation.activate(user.id);
    if (!result) return;
    if (result.ok) setNotice('다시 활성화했습니다. 취소된 신청은 복구되지 않습니다.');
    if (!result.ok && result.auth) return;
    reloadList();
  }

  return (
    <Stack spacing={2}>
      <Typography variant="h5" component="h1">사용자 관리</Typography>
      <Stack direction="row" spacing={2} alignItems="center">
        <TextField
          label="이름·이메일 검색"
          value={keyword}
          slotProps={{ htmlInput: { maxLength: 100 } }}
          onChange={(e) => {
            setKeyword(e.target.value);
            setPage(0);
            setNotice(undefined);
          }}
        />
        <TextField
          select
          label="상태"
          value={activeFilter}
          onChange={(e) => {
            setActiveFilter(e.target.value as ActiveFilter);
            setPage(0);
            setNotice(undefined);
          }}
          sx={{ minWidth: 160 }}
        >
          <MenuItem value="">전체</MenuItem>
          <MenuItem value="true">활성</MenuItem>
          <MenuItem value="false">비활성</MenuItem>
        </TextField>
      </Stack>
      {notice && <Alert severity="success">{notice}</Alert>}
      {activation.error && <Alert severity="error">{activation.error}</Alert>}
      {list.error && <Alert severity="error">{list.error}</Alert>}
      {list.loading ? (
        <CircularProgress />
      ) : (
        <Table>
          <TableHead>
            <TableRow>
              <TableCell>이름</TableCell>
              <TableCell>이메일</TableCell>
              <TableCell>역할</TableCell>
              <TableCell>상태</TableCell>
              <TableCell>등록일</TableCell>
              <TableCell />
            </TableRow>
          </TableHead>
          <TableBody>
            {list.data?.content.length === 0 && (
              <TableRow>
                <TableCell colSpan={6} align="center">조건에 맞는 사용자가 없습니다.</TableCell>
              </TableRow>
            )}
            {list.data?.content.map((u) => {
              const action = actionOf(u, myId);
              return (
                <TableRow key={u.id}>
                  <TableCell>{u.name}</TableCell>
                  <TableCell>{u.email}</TableCell>
                  <TableCell>{roleLabel(u.role)}</TableCell>
                  <TableCell>
                    {u.active
                      ? <Chip label="활성" color="success" size="small" />
                      : <Chip label="비활성" size="small" />}
                  </TableCell>
                  <TableCell>{u.createdAt?.slice(0, 10)}</TableCell>
                  <TableCell>
                    {action === 'self' && (
                      <>
                        <Typography component="span" variant="body2" sx={{ mr: 1 }}>본인 계정</Typography>
                        <Button size="small" color="error" disabled>비활성화</Button>
                      </>
                    )}
                    {action === 'deactivate' && (
                      <Button size="small" color="error" disabled={busyAny} onClick={() => openDeactivate(u)}>비활성화</Button>
                    )}
                    {action === 'activate' && (
                      <Button size="small" disabled={busyAny} onClick={() => void reactivate(u)}>다시 활성화</Button>
                    )}
                  </TableCell>
                </TableRow>
              );
            })}
          </TableBody>
        </Table>
      )}
      <TablePagination
        component="div"
        count={list.data?.totalElements ?? 0}
        page={page}
        rowsPerPage={PAGE_SIZE}
        rowsPerPageOptions={[PAGE_SIZE]}
        onPageChange={(_, p) => {
          setPage(p);
          setNotice(undefined);
        }}
      />

      {target && (
        <ConfirmDialog
          title="사용자 비활성화"
          message={`${target.name} (${target.email}) 사용자를 비활성화합니다. 시작 전 회차의 확정·대기 신청이 취소되고 빈자리는 대기자에게 넘어갑니다. 다시 활성화해도 취소된 신청은 되돌아오지 않습니다.`}
          confirmLabel="비활성화"
          pending={activation.pendingId !== undefined}
          onConfirm={() => void confirmDeactivate()}
          onCancel={() => setTarget(undefined)}
        />
      )}
    </Stack>
  );
}

// Module Federation 노출용 (shell이 기본 내보내기를 가져온다)
export default AdminUserPage;
