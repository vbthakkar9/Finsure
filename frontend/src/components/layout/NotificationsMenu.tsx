import { Badge, Box, Button, Divider, IconButton, List, ListItemButton, ListItemText, Popover, Typography } from '@mui/material';
import NotificationsNoneOutlinedIcon from '@mui/icons-material/NotificationsNoneOutlined';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { notificationApi } from '@/api/endpoints';
import { fromNow } from '@/utils/format';

export function NotificationsMenu() {
  const [anchor, setAnchor] = useState<HTMLElement | null>(null);
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const { data } = useQuery({ queryKey: ['notifications'], queryFn: notificationApi.list, refetchInterval: 60_000 });
  const invalidate = () => queryClient.invalidateQueries({ queryKey: ['notifications'] });
  const markRead = useMutation({ mutationFn: notificationApi.markRead, onSuccess: invalidate });
  const markAll = useMutation({ mutationFn: notificationApi.markAllRead, onSuccess: invalidate });

  const unread = data?.unreadCount ?? 0;
  return (
    <>
      <IconButton onClick={(e) => setAnchor(e.currentTarget)} aria-label={`Notifications (${unread} unread)`}>
        <Badge badgeContent={unread} color="secondary"><NotificationsNoneOutlinedIcon /></Badge>
      </IconButton>
      <Popover open={!!anchor} anchorEl={anchor} onClose={() => setAnchor(null)}
        anchorOrigin={{ vertical: 'bottom', horizontal: 'right' }} transformOrigin={{ vertical: 'top', horizontal: 'right' }}>
        <Box sx={{ width: 360, maxWidth: '90vw' }}>
          <Box sx={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', px: 2, py: 1.5 }}>
            <Typography variant="subtitle2">Notifications</Typography>
            <Button size="small" disabled={unread === 0 || markAll.isPending} onClick={() => markAll.mutate()}>Mark all read</Button>
          </Box>
          <Divider />
          {(data?.items.length ?? 0) === 0 ? (
            <Typography variant="body2" color="text.secondary" sx={{ p: 3, textAlign: 'center' }}>You're all caught up</Typography>
          ) : (
            <List dense disablePadding sx={{ maxHeight: 400, overflow: 'auto' }}>
              {data!.items.map((n) => (
                <ListItemButton key={n.id} alignItems="flex-start" sx={{ bgcolor: n.readAt ? 'transparent' : 'rgba(31,158,143,0.06)' }}
                  onClick={() => {
                    if (!n.readAt) markRead.mutate(n.id);
                    if (n.link) { navigate(n.link); setAnchor(null); }
                  }}>
                  <ListItemText
                    primary={n.title}
                    secondary={<>{n.message}<Typography component="span" variant="caption" display="block" color="text.secondary">{fromNow(n.createdAt)}</Typography></>}
                    slotProps={{ primary: { fontWeight: n.readAt ? 400 : 600, fontSize: '0.875rem' } }}
                  />
                </ListItemButton>
              ))}
            </List>
          )}
        </Box>
      </Popover>
    </>
  );
}
