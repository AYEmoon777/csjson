export type AppThemeMode = 'light' | 'dark';

const STORAGE_KEY = 'sf_theme_mode_v1';

export function loadSavedThemeMode(): AppThemeMode {
  try {
    const raw = localStorage.getItem(STORAGE_KEY);
    if (raw === 'dark' || raw === 'light') return raw;
  } catch {
    // ignore storage errors
  }
  return 'light';
}

export function applyThemeModeToDocument(mode: AppThemeMode): void {
  if (typeof document === 'undefined') return;
  const root = document.documentElement;
  if (mode === 'dark') {
    root.classList.add('dark');
    root.style.colorScheme = 'dark';
  } else {
    root.classList.remove('dark');
    root.style.colorScheme = 'light';
  }
  const metaTheme = document.querySelector('meta[name="theme-color"]');
  if (metaTheme) {
    metaTheme.setAttribute('content', mode === 'dark' ? '#060A16' : '#0E3B95');
  }
}

export function saveAndApplyThemeMode(mode: AppThemeMode): void {
  try {
    localStorage.setItem(STORAGE_KEY, mode);
  } catch {
    // ignore storage errors
  }
  applyThemeModeToDocument(mode);
}
