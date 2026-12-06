import {
  Alert, Box, Button, Dialog, DialogActions, DialogContent, DialogTitle, LinearProgress, Link, Stack, Table,
  TableBody, TableCell, TableContainer, TableHead, TableRow, Typography,
} from '@mui/material';
import UploadFileIcon from '@mui/icons-material/UploadFile';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useRef, useState } from 'react';
import { useSnackbar } from 'notistack';
import { productApi } from '@/api/endpoints';
import { errorMessage } from '@/api/client';
import type { ProductImportResult } from '@/types/api';

interface Props {
  open: boolean;
  onClose: () => void;
}

/**
 * Imports products from an Excel sheet. Choosing a file runs a preview that lists every row's
 * problems; the import (all rows in one go) is possible only when no row has an error.
 */
export function ProductImportDialog({ open, onClose }: Props) {
  const { enqueueSnackbar } = useSnackbar();
  const queryClient = useQueryClient();
  const input = useRef<HTMLInputElement>(null);
  const [file, setFile] = useState<File | null>(null);
  const [preview, setPreview] = useState<ProductImportResult | null>(null);

  const check = useMutation({
    mutationFn: (f: File) => productApi.importFile(f, true),
    onSuccess: setPreview,
    onError: () => setPreview(null),
  });
  const run = useMutation({
    mutationFn: (f: File) => productApi.importFile(f, false),
    onSuccess: (result) => {
      if (result.imported) {
        enqueueSnackbar(`${result.createdCount} products imported`, { variant: 'success' });
        void queryClient.invalidateQueries({ queryKey: ['products'] });
        close();
      } else {
        setPreview(result);
      }
    },
  });
  const template = useMutation({
    mutationFn: productApi.downloadImportTemplate,
    onError: (e) => enqueueSnackbar(errorMessage(e), { variant: 'error' }),
  });

  const close = () => {
    setFile(null);
    setPreview(null);
    check.reset();
    run.reset();
    onClose();
  };

  const choose = (f: File | undefined) => {
    if (!f) return;
    setFile(f);
    setPreview(null);
    run.reset();
    check.mutate(f);
  };

  const busy = check.isPending || run.isPending;
  const clean = !!preview && preview.errors.length === 0;
  const error = check.error ?? run.error;

  return (
    <Dialog open={open} onClose={busy ? undefined : close} maxWidth="md" fullWidth>
      <DialogTitle>Import products from Excel</DialogTitle>
      <DialogContent>
        <Stack spacing={2}>
          <Typography variant="body2" color="text.secondary">
            Fill in the template (one product per row) and upload it. Units, tax categories, manufacturers and
            categories must already exist in Product setup; the template’s “Lists” sheet shows the valid values.
            Nothing is imported unless every row is valid.{' '}
            <Link component="button" type="button" onClick={() => template.mutate()} disabled={template.isPending}>
              Download template
            </Link>
          </Typography>

          <Box>
            <input
              ref={input}
              type="file"
              hidden
              accept=".xlsx,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
              data-testid="import-file"
              onChange={(e) => { choose(e.target.files?.[0]); e.target.value = ''; }}
            />
            <Button variant="outlined" startIcon={<UploadFileIcon />} onClick={() => input.current?.click()} disabled={busy}>
              {file ? 'Choose another file' : 'Choose Excel file'}
            </Button>
            {file && <Typography component="span" variant="body2" sx={{ ml: 2 }}>{file.name}</Typography>}
          </Box>

          {busy && <LinearProgress />}
          {error && <Alert severity="error">{errorMessage(error)}</Alert>}

          {preview && clean && (
            <Alert severity="success">
              {preview.totalRows} {preview.totalRows === 1 ? 'row' : 'rows'} read, all valid. Ready to import.
            </Alert>
          )}
          {preview && !clean && (
            <>
              <Alert severity="warning">
                {preview.totalRows} rows read: {preview.errors.length} {preview.errors.length === 1 ? 'problem' : 'problems'} in{' '}
                {preview.totalRows - preview.validRows} {preview.totalRows - preview.validRows === 1 ? 'row' : 'rows'}.
                Fix the rows in Excel and upload again.
              </Alert>
              <TableContainer sx={{ maxHeight: 320 }}>
                <Table size="small" stickyHeader aria-label="Import problems">
                  <TableHead>
                    <TableRow>
                      <TableCell width={70}>Row</TableCell>
                      <TableCell width={160}>Column</TableCell>
                      <TableCell>Problem</TableCell>
                    </TableRow>
                  </TableHead>
                  <TableBody>
                    {preview.errors.map((e, i) => (
                      <TableRow key={i}>
                        <TableCell>{e.row}</TableCell>
                        <TableCell>{e.column ?? '-'}</TableCell>
                        <TableCell>{e.message}</TableCell>
                      </TableRow>
                    ))}
                  </TableBody>
                </Table>
              </TableContainer>
            </>
          )}
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={close} disabled={busy}>Cancel</Button>
        <Button variant="contained" disabled={!clean || busy || !file} onClick={() => file && run.mutate(file)}>
          {clean ? `Import ${preview.totalRows} ${preview.totalRows === 1 ? 'product' : 'products'}` : 'Import'}
        </Button>
      </DialogActions>
    </Dialog>
  );
}
