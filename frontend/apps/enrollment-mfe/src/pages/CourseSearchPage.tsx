import { useState } from 'react';
import {
  Alert, Chip, CircularProgress, Stack, Table, TableBody, TableCell, TableHead, TablePagination, TableRow, TextField,
  Typography,
} from '@mui/material';
import { SessionEnrollDialog } from '../components/SessionEnrollDialog';
import { useOpenCourses } from '../hooks/useOpenCourses';

const PAGE_SIZE = 10;

/** 과정 찾기 화면 (FR-01, 운영 중 과정만). 행을 누르면 회차 표 대화상자가 열린다. */
export function CourseSearchPage({ onAuthError }: { onAuthError: () => void }) {
  const [keyword, setKeyword] = useState('');
  const [page, setPage] = useState(0); // MUI TablePagination도 0부터 시작
  const [courseId, setCourseId] = useState<number>();
  const { data, loading, error } = useOpenCourses({ keyword, page, size: PAGE_SIZE });

  return (
    <Stack spacing={2}>
      <Typography variant="h5" component="h1">과정 찾기</Typography>
      <TextField
        label="과정명 검색"
        value={keyword}
        onChange={(e) => {
          setKeyword(e.target.value);
          setPage(0); // 검색 조건이 바뀌면 첫 페이지부터
        }}
        sx={{ maxWidth: 320 }}
      />
      {error && <Alert severity="error">{error}</Alert>}
      {loading ? (
        <CircularProgress />
      ) : (
        <Table>
          <TableHead>
            <TableRow>
              <TableCell>과정명</TableCell>
              <TableCell>분류</TableCell>
              <TableCell>상태</TableCell>
              <TableCell>회차 수</TableCell>
            </TableRow>
          </TableHead>
          <TableBody>
            {data?.content.map((c) => (
              <TableRow key={c.id} hover sx={{ cursor: 'pointer' }} onClick={() => setCourseId(c.id)}>
                <TableCell>{c.title}</TableCell>
                <TableCell>{c.category}</TableCell>
                <TableCell>
                  {c.status === 'OPEN' ? <Chip label="운영중" color="success" size="small" /> : <Chip label="종료" size="small" />}
                </TableCell>
                <TableCell>{c.sessionCount}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      )}
      {!loading && !error && data?.content.length === 0 && <Typography>검색 결과가 없습니다</Typography>}
      <TablePagination
        component="div"
        count={data?.totalElements ?? 0}
        page={page}
        rowsPerPage={PAGE_SIZE}
        rowsPerPageOptions={[PAGE_SIZE]}
        onPageChange={(_, p) => setPage(p)}
      />
      {courseId !== undefined && (
        // key: 과정이 바뀌면 새로 마운트해 이전 과정의 표·결과가 남지 않게 한다
        <SessionEnrollDialog
          key={courseId}
          courseId={courseId}
          onAuthError={onAuthError}
          onClose={() => setCourseId(undefined)}
        />
      )}
    </Stack>
  );
}

// Module Federation 노출용 (shell이 기본 내보내기를 가져온다)
export default CourseSearchPage;
