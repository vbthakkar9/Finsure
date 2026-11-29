import { Alert, Box, ListSubheader, MenuItem, TextField } from '@mui/material';
import { useEffect, useMemo, useState } from 'react';
import { useBusinessContext } from '@/context/BusinessContext';
import { PageHeader } from '@/components/common/PageHeader';
import { ConfigAdmin } from '@/features/configuration/ConfigAdmin';
import { configLevels, defaultLevel, levelKey, type ConfigLevel } from '@/features/configuration/levels';

const LEVEL_PREFIX: Record<string, string> = { ORGANIZATION: 'Organization', COMPANY: 'Company', STORE: 'Store' };

/**
 * Configuration administration. The level is chosen here, independent of the top-bar selection,
 * so an administrator can configure any store while "All stores" is selected. The backend checks
 * CONFIG_VIEW / the setting's permission at the chosen level.
 */
export function SettingsPage() {
  const ctx = useBusinessContext();
  const levels = useMemo(() => configLevels(ctx.organization), [ctx.organization]);
  const [chosen, setChosen] = useState<string | null>(null);

  // Follow the top-bar selection until the user picks a level here.
  useEffect(() => {
    setChosen(null);
  }, [ctx.contextKey]);

  const level: ConfigLevel | null = (chosen ? levels.find((l) => levelKey(l) === chosen) : null) ?? defaultLevel(levels, ctx.selection);

  return (
    <>
      <PageHeader title="Settings"
        subtitle="Choose the level to configure. A store uses its own value, else its company's, else the organization's, else the platform default." />
      {!level ? <Alert severity="info">No organization, company or store is available to configure.</Alert> : (
        <>
          <Box sx={{ mb: 2, maxWidth: 480 }}>
            <TextField select fullWidth label="Configure" value={levelKey(level)} onChange={(e) => setChosen(e.target.value)}
              slotProps={{ select: { MenuProps: { slotProps: { paper: { sx: { maxHeight: 420 } } } } } }}>
              {levels.map((l) => (
                l.depth === 0 ? (
                  <MenuItem key={levelKey(l)} value={levelKey(l)}>{`Organization: ${l.label}`}</MenuItem>
                ) : (
                  <MenuItem key={levelKey(l)} value={levelKey(l)} sx={{ pl: 2 + l.depth * 2 }}>{`${LEVEL_PREFIX[l.scope]}: ${l.label}`}</MenuItem>
                )
              ))}
              {levels.length === 0 && <ListSubheader>No levels</ListSubheader>}
            </TextField>
          </Box>
          <ConfigAdmin key={levelKey(level)} scope={level.scope} scopeId={level.id} />
        </>
      )}
    </>
  );
}
