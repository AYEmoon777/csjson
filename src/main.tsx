import { createRoot } from 'react-dom/client';
import App from './App.tsx';
import { AppErrorBoundary } from './components/AppErrorBoundary.tsx';
import { installGlobalCrashHandlers } from './lib/crashLogger.ts';
import { applyThemeModeToDocument, loadSavedThemeMode } from './lib/themeMode.ts';
import './index.css';

applyThemeModeToDocument(loadSavedThemeMode());
installGlobalCrashHandlers();

createRoot(document.getElementById('root')!).render(
  <AppErrorBoundary>
    <App />
  </AppErrorBoundary>
);
