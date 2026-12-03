import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { CssBaseline } from '@mui/material';
import { SessionProvider } from '@eduhub/common';
import { App } from './App';

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <CssBaseline />
    <SessionProvider>
      <App />
    </SessionProvider>
  </StrictMode>,
);
