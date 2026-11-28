import { Autocomplete, Box, InputAdornment, TextField, Typography } from '@mui/material';
import SearchIcon from '@mui/icons-material/Search';
import { useMemo } from 'react';
import { useNavigate } from 'react-router-dom';
import { useBusinessContext } from '@/context/BusinessContext';
import { usePermissions } from '@/hooks/usePermissions';
import { NAV_ITEMS } from './navigation';

interface SearchOption {
  id: string;
  label: string;
  group: string;
  hint?: string;
  go: () => void;
}

/**
 * Global search over what exists in this release: pages, companies and stores the user can
 * access. Module records (products, invoices ...) will be added as those modules ship.
 */
export function GlobalSearch() {
  const navigate = useNavigate();
  const ctx = useBusinessContext();
  const { canAny } = usePermissions();

  const options = useMemo<SearchOption[]>(() => {
    const result: SearchOption[] = NAV_ITEMS.filter((n) => !n.anyOf || canAny(...n.anyOf)).map((n) => ({
      id: `page-${n.path}`, label: n.label, group: 'Pages', go: () => navigate(n.path),
    }));
    for (const company of ctx.organization?.companies ?? []) {
      if (company.fullAccess) {
        result.push({ id: `c-${company.id}`, label: company.name, group: 'Companies', hint: 'Open company',
          go: () => navigate(`/companies/${company.id}`) });
      }
      for (const store of company.stores) {
        result.push({ id: `s-${store.id}`, label: store.name, group: 'Stores', hint: [store.code, store.city].filter(Boolean).join(' · '),
          go: () => navigate(`/stores/${store.id}`) });
      }
    }
    return result;
  }, [ctx.organization, canAny, navigate]);

  return (
    <Autocomplete
      size="small"
      options={options}
      groupBy={(o) => o.group}
      getOptionLabel={(o) => o.label}
      onChange={(_, value) => value?.go()}
      value={null}
      blurOnSelect
      clearOnBlur
      sx={{ width: { xs: 160, md: 300 } }}
      renderOption={(props, option) => {
        const { key, ...rest } = props as typeof props & { key: string };
        return (
          <Box component="li" key={key} {...rest}>
            <Box>
              <Typography variant="body2">{option.label}</Typography>
              {option.hint && <Typography variant="caption" color="text.secondary">{option.hint}</Typography>}
            </Box>
          </Box>
        );
      }}
      renderInput={(params) => (
        <TextField
          {...params}
          placeholder="Search pages, stores…"
          slotProps={{
            input: {
              ...params.InputProps,
              startAdornment: <InputAdornment position="start"><SearchIcon fontSize="small" /></InputAdornment>,
            },
            htmlInput: { ...params.inputProps, 'aria-label': 'Global search' },
          }}
          sx={{ bgcolor: 'background.paper' }}
        />
      )}
    />
  );
}
