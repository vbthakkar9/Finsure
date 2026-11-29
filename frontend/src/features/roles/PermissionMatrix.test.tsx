import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';
import { PermissionMatrix, grantableAt } from './PermissionMatrix';
import type { Permission } from '@/types/api';

const PERMISSIONS: Permission[] = [
  { code: 'USER_MANAGE', name: 'Manage users', description: null, moduleCode: 'PLATFORM', category: 'USER', scopeLevel: 'ORGANIZATION' },
  { code: 'COMPANY_VIEW', name: 'View companies', description: null, moduleCode: 'PLATFORM', category: 'COMPANY', scopeLevel: 'COMPANY' },
  { code: 'STORE_VIEW', name: 'View stores', description: null, moduleCode: 'PLATFORM', category: 'STORE', scopeLevel: 'STORE' },
  { code: 'STORE_MANAGE', name: 'Manage stores', description: null, moduleCode: 'PLATFORM', category: 'STORE', scopeLevel: 'STORE' },
];

describe('grantableAt', () => {
  it('matches the backend scope rule', () => {
    expect(grantableAt('ORGANIZATION', 'ORGANIZATION')).toBe(true);
    expect(grantableAt('ORGANIZATION', 'COMPANY')).toBe(false);
    expect(grantableAt('COMPANY', 'COMPANY')).toBe(true);
    expect(grantableAt('COMPANY', 'STORE')).toBe(false);
    expect(grantableAt('STORE', 'STORE')).toBe(true);
  });
});

describe('PermissionMatrix', () => {
  it('shows only permissions grantable at the role level', () => {
    render(<PermissionMatrix permissions={PERMISSIONS} roleScope="STORE" selected={new Set()} onChange={vi.fn()}
      held={new Set(PERMISSIONS.map((p) => p.code))} />);
    expect(screen.getByLabelText('View stores')).toBeInTheDocument();
    expect(screen.queryByLabelText('Manage users')).not.toBeInTheDocument();
    expect(screen.queryByLabelText('View companies')).not.toBeInTheDocument();
  });

  it('disables permissions the current user does not hold and toggles held ones', async () => {
    const onChange = vi.fn();
    render(<PermissionMatrix permissions={PERMISSIONS} roleScope="STORE" selected={new Set(['STORE_VIEW'])} onChange={onChange}
      held={new Set(['STORE_VIEW'])} />);
    expect(screen.getByLabelText('Manage stores')).toBeDisabled();
    await userEvent.click(screen.getByLabelText('View stores'));
    expect(onChange).toHaveBeenCalledWith(new Set());
  });
});
