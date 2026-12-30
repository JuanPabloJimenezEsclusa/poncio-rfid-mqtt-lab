'use strict';

// Ruta interactiva estática: navegación por pestañas con hash y ajustes de enlaces según dónde se sirva.
const TABS = ['home', 'epc', 'llrp', 'rospec', 'mqtt', 'java', 'challenges'];

function normalizeTab(name) {
  return TABS.includes(name) ? name : 'home';
}

function showTab(name, updateHash) {
  const tab = normalizeTab(name);
  document.querySelectorAll('.tab').forEach((button) => {
    button.setAttribute('aria-selected', String(button.dataset.tab === tab));
  });
  document.querySelectorAll('.view').forEach((view) => {
    view.hidden = view.dataset.view !== tab;
  });
  if (updateHash && location.hash !== `#${tab}`) {
    history.replaceState(null, '', `#${tab}`);
  }
  const title = {
    home: 'Ruta interactiva RFID ↔ MQTT · poncio-rfid-mqtt-lab',
    epc: 'EPC y SGTIN-96 · Ruta interactiva RFID ↔ MQTT',
    llrp: 'LLRP en el cable · Ruta interactiva RFID ↔ MQTT',
    rospec: 'ROSpec y su esquema · Ruta interactiva RFID ↔ MQTT',
    mqtt: 'MQTT 5 en acción · Ruta interactiva RFID ↔ MQTT',
    java: 'Java como puente · Ruta interactiva RFID ↔ MQTT',
    challenges: 'Retos · Ruta interactiva RFID ↔ MQTT',
  }[tab];
  document.title = title;
  const heading = document.querySelector(`#view-${tab} h1`);
  if (heading) {
    heading.setAttribute('tabindex', '-1');
    heading.focus({ preventScroll: true });
  }
  window.scrollTo(0, 0);
}

function mk(tag, className, text) {
  const node = document.createElement(tag);
  if (className) {
    node.className = className;
  }
  if (text !== undefined && text !== null) {
    node.textContent = String(text);
  }
  return node;
}

function wireNavigation() {
  document.querySelectorAll('.tab').forEach((button) => {
    button.addEventListener('click', () => showTab(button.dataset.tab, true));
  });
  document.querySelectorAll('[data-goto]').forEach((button) => {
    button.addEventListener('click', () => showTab(button.dataset.goto, true));
  });
  window.addEventListener('hashchange', () => showTab(location.hash.slice(1), false));
}

function wireLinks() {
  if (window.PanelLink && window.PanelLink.wireLabLinks) {
    window.PanelLink.wireLabLinks();
  }
}

window.Learning = { showTab, normalizeTab, mk };

wireNavigation();
wireLinks();
showTab(location.hash.slice(1), false);
