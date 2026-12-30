'use strict';

// Enlaces de la ruta interactiva al panel: local y Render siempre visibles; local solo activo si responde.
(function () {
  const LOCAL_LAB_URL = 'http://localhost:8080/';
  const RENDER_LAB_URL = 'https://poncio-rfid-mqtt-lab.onrender.com/';
  const PROBE_TIMEOUT_MS = 1200;

  async function probeLocal(fetchImpl = fetch, timeoutMs = PROBE_TIMEOUT_MS) {
    if (typeof fetchImpl !== 'function') {
      return false;
    }
    const controller = typeof AbortController === 'function' ? new AbortController() : null;
    let timer;
    try {
      const probe = fetchImpl(LOCAL_LAB_URL, {
        mode: 'no-cors',
        cache: 'no-store',
        credentials: 'omit',
        signal: controller ? controller.signal : undefined,
      });
      const timeout = new Promise((_, reject) => {
        timer = setTimeout(() => {
          if (controller) {
            controller.abort();
          }
          reject(new Error('local panel probe timeout'));
        }, timeoutMs);
      });
      await Promise.race([probe, timeout]);
      return true;
    } catch (_) {
      return false;
    } finally {
      clearTimeout(timer);
    }
  }

  function setLocalAvailable(link, available) {
    if (available) {
      link.href = LOCAL_LAB_URL;
      link.removeAttribute('aria-disabled');
      link.removeAttribute('tabindex');
      link.title = 'Abrir el laboratorio en http://localhost:8080';
      link.setAttribute('aria-label', 'Panel local');
    } else {
      link.removeAttribute('href');
      link.setAttribute('aria-disabled', 'true');
      link.setAttribute('tabindex', '0');
      link.title = 'Local no disponible: arranca la app en local para usar localhost:8080';
      link.setAttribute('aria-label', 'Panel local no disponible');
    }
  }

  function wireLabLinks() {
    const localLinks = document.querySelectorAll('[data-panel-access="local"]');
    const renderLinks = document.querySelectorAll('[data-panel-access="render"]');
    renderLinks.forEach((link) => {
      link.href = RENDER_LAB_URL;
      link.title = 'Abrir la demo pública en Render';
      link.setAttribute('aria-label', 'Panel en Render');
    });
    localLinks.forEach((link) => {
      setLocalAvailable(link, false);
      link.addEventListener('click', (event) => {
        if (link.getAttribute('aria-disabled') === 'true') {
          event.preventDefault();
        }
      });
    });
    let pending = null;
    const resolve = () => {
      if (!pending) {
        pending = probeLocal().then((available) => {
          localLinks.forEach((link) => setLocalAvailable(link, available));
          return available;
        });
      }
      return pending;
    };
    resolve();
    return resolve;
  }

  window.PanelLink = { LOCAL_LAB_URL, RENDER_LAB_URL, probeLocal, wireLabLinks };
})();
