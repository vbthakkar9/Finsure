import {
  Alert,
  InputAdornment,
  LinearProgress,
  Paper,
  Table,
  TableBody,
  TableCell,
  TableContainer,
  TableHead,
  TablePagination,
  TableRow,
  TextField,
  Toolbar,
  Typography,
} from '@mui/material';
import SearchIcon from '@mui/icons-material/Search';
import { useEffect, useState, type ReactNode } from 'react';
import { errorMessage } from '@/api/client';
import type { Column } from './DataTable';
import type { PageResult } from '@/types/api';

interface ServerDataTableProps<T> {
  /** The current page from the server (undefined while the first page loads). */
  data: PageResult<T> | undefined;
  loading?: boolean;
  error?: unknown;
  columns: Column<T>[];
  rowKey: (row: T) => string;
  onRowClick?: (row: T) => void;
  page: number;
  pageSize: number;
  onPageChange: (page: number) => void;
  onPageSizeChange: (size: number) => void;
  /** The search box is shown only when search and onSearchChange are given. */
  search?: string;
  /** Called with the debounced search term. */
  onSearchChange?: (term: string) => void;
  searchPlaceholder?: string;
  toolbar?: ReactNode;
  emptyMessage?: string;
}

/** Debounces a value (e.g. a search box) before it reaches the server. */
export function useDebouncedValue<T>(value: T, delay = 300): T {
  const [debounced, setDebounced] = useState(value);
  useEffect(() => {
    const id = setTimeout(() => setDebounced(value), delay);
    return () => clearTimeout(id);
  }, [value, delay]);
  return debounced;
}

/**
 * Table for large lists: the server searches, filters and pages. Sorting is the server's fixed
 * order (by name), so columns are not sortable here.
 */
export function ServerDataTable<T>({
  data, loading, error, columns, rowKey, onRowClick, page, pageSize, onPageChange, onPageSizeChange,
  search, onSearchChange, searchPlaceholder = 'Search', toolbar, emptyMessage = 'No records',
}: ServerDataTableProps<T>) {
  const [term, setTerm] = useState(search ?? '');
  const debounced = useDebouncedValue(term);
  useEffect(() => {
    if (onSearchChange && debounced !== (search ?? '')) onSearchChange(debounced);
  }, [debounced, search, onSearchChange]);

  const rows = data?.items ?? [];
  return (
    <Paper variant="outlined">
      <Toolbar sx={{ gap: 2, px: { xs: 2 }, py: 1.5, flexWrap: 'wrap' }}>
        {onSearchChange && <TextField
          value={term}
          onChange={(e) => setTerm(e.target.value)}
          placeholder={searchPlaceholder}
          sx={{ minWidth: 260, maxWidth: 360, flex: 1 }}
          slotProps={{ input: { startAdornment: <InputAdornment position="start"><SearchIcon fontSize="small" /></InputAdornment> } }}
          inputProps={{ 'aria-label': searchPlaceholder }}
        />}
        {toolbar}
      </Toolbar>
      {loading && <LinearProgress />}
      {error ? <Alert severity="error" sx={{ m: 2 }}>{errorMessage(error)}</Alert> : null}
      <TableContainer>
        <Table size="small">
          <TableHead>
            <TableRow>
              {columns.map((c) => <TableCell key={c.key} align={c.align} sx={{ width: c.width }}>{c.header}</TableCell>)}
            </TableRow>
          </TableHead>
          <TableBody>
            {rows.map((row) => (
              <TableRow
                key={rowKey(row)}
                hover={!!onRowClick}
                onClick={onRowClick ? () => onRowClick(row) : undefined}
                onKeyDown={onRowClick ? (e) => { if (e.key === 'Enter') onRowClick(row); } : undefined}
                tabIndex={onRowClick ? 0 : undefined}
                sx={{ cursor: onRowClick ? 'pointer' : 'default' }}
              >
                {columns.map((c) => <TableCell key={c.key} align={c.align}>{c.render(row)}</TableCell>)}
              </TableRow>
            ))}
            {!loading && rows.length === 0 && (
              <TableRow>
                <TableCell colSpan={columns.length}>
                  <Typography variant="body2" color="text.secondary" sx={{ py: 3, textAlign: 'center' }}>{emptyMessage}</Typography>
                </TableCell>
              </TableRow>
            )}
          </TableBody>
        </Table>
      </TableContainer>
      <TablePagination
        component="div"
        count={data?.totalItems ?? 0}
        page={data && page >= data.totalPages && data.totalPages > 0 ? data.totalPages - 1 : page}
        onPageChange={(_, p) => onPageChange(p)}
        rowsPerPage={pageSize}
        onRowsPerPageChange={(e) => onPageSizeChange(parseInt(e.target.value, 10))}
        rowsPerPageOptions={[10, 25, 50, 100]}
      />
    </Paper>
  );
}
