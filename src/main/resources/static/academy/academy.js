'use strict';

// Academia estática: navegación por pestañas con hash y ajustes de enlaces según dónde se sirva.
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
    home: 'Academia RFID ↔ MQTT · poncio-rfid-mqtt-lab',
    epc: 'EPC y SGTIN-96 · Academia RFID ↔ MQTT',
    llrp: 'LLRP en el cable · Academia RFID ↔ MQTT',
    rospec: 'ROSpec y su esquema · Academia RFID ↔ MQTT',
    mqtt: 'MQTT 5 en acción · Academia RFID ↔ MQTT',
    java: 'Java como puente · Academia RFID ↔ MQTT',
    challenges: 'Retos · Academia RFID ↔ MQTT',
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
  const inAcademyFolder = /\/academy\/?$/.test(location.pathname)
    || location.pathname.endsWith('/academy/index.html');
  document.querySelectorAll('[data-panel-link]').forEach((link) => {
    if (inAcademyFolder) {
      link.href = '../';
      link.textContent = 'Abrir laboratorio';
    } else {
      link.href = 'http://localhost:8080/';
      link.title = 'Ejecuta el proyecto en local para abrir el panel en localhost:8080';
      if (link.classList.contains('btn')) {
        link.textContent = 'Abrir laboratorio en local';
      } else if (link.dataset.panelLink !== undefined) {
        link.textContent = 'Panel local';
      }
    }
  });
}

window.Academy = { showTab, normalizeTab, mk };

wireNavigation();
wireLinks();
showTab(location.hash.slice(1), false);
