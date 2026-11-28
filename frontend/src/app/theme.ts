import { createTheme } from '@mui/material/styles';

/** Finsure design tokens: white/light-grey surfaces, deep-blue navigation, teal accent. */
export const brand = {
  navy: '#0B2E59',
  navyDark: '#082244',
  navyLight: '#16457F',
  teal: '#1F9E8F',
  surface: '#F5F7FA',
  border: '#E3E8EF',
  textMuted: '#5B6B7F',
};

export const theme = createTheme({
  palette: {
    mode: 'light',
    primary: { main: brand.navy, dark: brand.navyDark, light: brand.navyLight, contrastText: '#FFFFFF' },
    secondary: { main: brand.teal, contrastText: '#FFFFFF' },
    background: { default: brand.surface, paper: '#FFFFFF' },
    text: { primary: '#14213D', secondary: brand.textMuted },
    divider: brand.border,
    success: { main: '#2E7D4F' },
    warning: { main: '#B26A00' },
    error: { main: '#C0392B' },
  },
  typography: {
    fontFamily: '"Inter", "Segoe UI", system-ui, -apple-system, sans-serif',
    h4: { fontWeight: 700, fontSize: '1.6rem', letterSpacing: '-0.01em' },
    h5: { fontWeight: 650, fontSize: '1.3rem' },
    h6: { fontWeight: 600, fontSize: '1.05rem' },
    subtitle2: { fontWeight: 600 },
    button: { textTransform: 'none', fontWeight: 600 },
    body2: { fontSize: '0.875rem' },
  },
  shape: { borderRadius: 10 },
  components: {
    MuiButton: { defaultProps: { disableElevation: true }, styleOverrides: { root: { borderRadius: 8 } } },
    MuiPaper: {
      defaultProps: { elevation: 0 },
      styleOverrides: { root: { backgroundImage: 'none' }, outlined: { borderColor: brand.border } },
    },
    MuiCard: { defaultProps: { variant: 'outlined' } },
    MuiTextField: { defaultProps: { size: 'small', fullWidth: true } },
    MuiSelect: { defaultProps: { size: 'small' } },
    MuiTableCell: {
      styleOverrides: {
        head: { fontWeight: 600, color: brand.textMuted, backgroundColor: '#FAFBFC', fontSize: '0.8rem' },
      },
    },
    MuiChip: { styleOverrides: { root: { fontWeight: 500 } } },
    MuiTooltip: { defaultProps: { arrow: true } },
  },
});
