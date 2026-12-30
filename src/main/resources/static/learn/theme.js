'use strict';

// Tema claro/oscuro persistente; por defecto sigue la preferencia del sistema.
(function () {
  const STORAGE_KEY = 'poncio-rfid-theme';
  const root = document.documentElement;
  const media = typeof window.matchMedia === 'function'
    ? window.matchMedia('(prefers-color-scheme: dark)')
    : null;

  function savedTheme() {
    try {
      const value = localStorage.getItem(STORAGE_KEY);
      return value === 'light' || value === 'dark' ? value : null;
    } catch (_) {
      return null;
    }
  }

  function preferredTheme() {
    return savedTheme() || (media && media.matches ? 'dark' : 'light');
  }

  function apply(theme) {
    const resolved = theme === 'dark' ? 'dark' : 'light';
    root.dataset.theme = resolved;
    const dark = resolved === 'dark';
    document.querySelectorAll('[data-theme-toggle]').forEach((button) => {
      button.setAttribute('aria-label', dark ? 'Cambiar a modo claro' : 'Cambiar a modo oscuro');
      button.title = dark ? 'Cambiar a modo claro' : 'Cambiar a modo oscuro';
    });
  }

  function set(theme, persist) {
    apply(theme);
    if (persist) {
      try {
        localStorage.setItem(STORAGE_KEY, theme === 'dark' ? 'dark' : 'light');
      } catch (_) {
        /* storage unavailable: keep the theme for this page view */
      }
    }
  }

  function toggle() {
    set(root.dataset.theme === 'dark' ? 'light' : 'dark', true);
  }

  window.Theme = { STORAGE_KEY, apply, set, toggle };

  apply(preferredTheme());

  if (media && typeof media.addEventListener === 'function') {
    media.addEventListener('change', (event) => {
      if (!savedTheme()) {
        apply(event.matches ? 'dark' : 'light');
      }
    });
  }

  document.addEventListener('DOMContentLoaded', () => {
    apply(root.dataset.theme || preferredTheme());
    document.querySelectorAll('[data-theme-toggle]').forEach((button) => {
      button.addEventListener('click', toggle);
    });
  });
})();
