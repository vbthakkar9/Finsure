import { Box, Paper, Stack, Typography } from '@mui/material';
import { Outlet } from 'react-router-dom';
import { brand } from '@/app/theme';

export function AuthLayout() {
  return (
    <Box sx={{ minHeight: '100vh', display: 'grid', gridTemplateColumns: { xs: '1fr', md: '1.1fr 1fr' } }}>
      <Box sx={{
        display: { xs: 'none', md: 'flex' }, flexDirection: 'column', justifyContent: 'space-between', p: 6, color: '#fff',
        background: `linear-gradient(150deg, ${brand.navyDark} 0%, ${brand.navy} 55%, ${brand.navyLight} 100%)`,
      }}>
        <Stack direction="row" spacing={1.5} alignItems="center">
          <Box component="img" src="/favicon.svg" alt="" sx={{ width: 40, height: 40 }} />
          <Typography variant="h5" sx={{ fontWeight: 700 }}>Finsure</Typography>
        </Stack>
        <Box sx={{ maxWidth: 480 }}>
          <Typography variant="h4" sx={{ fontWeight: 700, fontSize: '2.1rem', lineHeight: 1.25 }}>
            Run every pharmacy you own from one place.
          </Typography>
          <Typography sx={{ mt: 2, opacity: 0.85 }}>
            Multi-store, multi-company and multi-GSTIN pharmacy management with store-level access control,
            built for Indian healthcare businesses.
          </Typography>
        </Box>
        <Typography variant="caption" sx={{ opacity: 0.6 }}>© {new Date().getFullYear()} Finsure</Typography>
      </Box>
      <Box sx={{ display: 'flex', alignItems: 'center', justifyContent: 'center', p: { xs: 2, sm: 4 }, bgcolor: 'background.default' }}>
        <Paper variant="outlined" sx={{ width: '100%', maxWidth: 480, p: { xs: 3, sm: 4 } }}>
          <Outlet />
        </Paper>
      </Box>
    </Box>
  );
}
