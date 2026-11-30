import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';
import { ServerDataTable } from './ServerDataTable';
import type { PageResult } from '@/types/api';

interface Row { id: string; name: string }

const page = (items: Row[], totalItems: number, pageNo = 0): PageResult<Row> =>
  ({ items, page: pageNo, size: 2, totalItems, totalPages: Math.ceil(totalItems / 2) });

describe('ServerDataTable', () => {
  const columns = [{ key: 'name', header: 'Name', render: (r: Row) => r.name }];

  it('shows the server page and asks for the next page', async () => {
    const onPageChange = vi.fn();
    render(<ServerDataTable<Row> data={page([{ id: '1', name: 'Dolo 650' }, { id: '2', name: 'Calpol' }], 3)} columns={columns}
      rowKey={(r) => r.id} page={0} pageSize={2} onPageChange={onPageChange} onPageSizeChange={vi.fn()} search=""
      onSearchChange={vi.fn()} />);
    expect(screen.getByText('Dolo 650')).toBeInTheDocument();
    expect(screen.getByText('1–2 of 3')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: /next page/i }));
    expect(onPageChange).toHaveBeenCalledWith(1);
  });

  it('sends the search term once typing pauses', async () => {
    const onSearchChange = vi.fn();
    render(<ServerDataTable<Row> data={page([], 0)} columns={columns} rowKey={(r) => r.id} page={0} pageSize={2}
      onPageChange={vi.fn()} onPageSizeChange={vi.fn()} search="" onSearchChange={onSearchChange}
      searchPlaceholder="Search products" emptyMessage="Nothing here" />);
    expect(screen.getByText('Nothing here')).toBeInTheDocument();
    await userEvent.type(screen.getByRole('textbox', { name: 'Search products' }), 'para');
    await waitFor(() => expect(onSearchChange).toHaveBeenCalledWith('para'));
    expect(onSearchChange).toHaveBeenCalledTimes(1);
  });
});
