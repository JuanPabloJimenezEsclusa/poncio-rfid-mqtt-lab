'use strict';

// The panel is just another MQTT client: it subscribes to the bus and publishes commands.
// Nothing here talks HTTP to the app.

const $ = (id) => document.getElementById(id);
const MAX_LOG = 200;
const WINDOW_MS = 5000;
const CHART_WINDOW_SECONDS = 30;
const CHART_MAX_EPCS = 8;

const state = {
  client: null,
  readers: new Map(), // readerId -> last status payload
  tags: new Map(),    // epc -> {uri, antenna, rssi, seen, last, slots: Map<second, {count, rssi}>}
  reads: [],          // timestamps of the last reads, for the rate
  fields: new Map(),  // readerId -> tags in the RF field
  dirty: true,
  config: {},
};

let pendingTimer = 0;
let lastChartSlot = -1;

const GUIDE_KEY = 'poncio-rfid-lab-guide';
const GUIDE_RESET_MS = 3000;
let guideResetTimer = 0;

function updateGuideProgress() {
  const all = document.querySelectorAll('#guideSteps li');
  const done = document.querySelectorAll('#guideSteps li.done').length;
  $('guideProgress').textContent = `${done}/${all.length}`;
}

function completeStep(key) {
  const item = document.querySelector(`#guideSteps [data-step="${key}"]`);
  if (!item || item.classList.contains('done')) {
    return;
  }
  item.classList.add('done');
  updateGuideProgress();
  try {
    const saved = new Set(JSON.parse(localStorage.getItem(GUIDE_KEY) || '[]'));
    saved.add(key);
    localStorage.setItem(GUIDE_KEY, JSON.stringify([...saved]));
  } catch (e) {
    /* storage unavailable: progress lives only in memory */
  }
}

function restoreGuide() {
  try {
    const saved = JSON.parse(localStorage.getItem(GUIDE_KEY) || '[]');
    saved.forEach((key) => {
      const item = document.querySelector(`#guideSteps [data-step="${key}"]`);
      if (item) {
        item.classList.add('done');
      }
    });
  } catch (e) {
    /* ignore corrupted storage */
  }
  updateGuideProgress();
}

function cancelGuideReset() {
  clearTimeout(guideResetTimer);
  const button = $('resetGuide');
  delete button.dataset.confirm;
  button.classList.remove('is-confirming');
  button.textContent = 'Reiniciar ruta';
}

function resetGuide() {
  const button = $('resetGuide');
  if (button.dataset.confirm !== 'true') {
    button.dataset.confirm = 'true';
    button.classList.add('is-confirming');
    button.textContent = '¿Reiniciar? Pulsa otra vez';
    guideResetTimer = setTimeout(cancelGuideReset, GUIDE_RESET_MS);
    return;
  }
  cancelGuideReset();
  document.querySelectorAll('#guideSteps li.done').forEach((item) => item.classList.remove('done'));
  try {
    localStorage.removeItem(GUIDE_KEY);
  } catch (e) {
    /* storage unavailable: only the visible progress is cleared */
  }
  updateGuideProgress();
  $('guideResetStatus').textContent = 'Ruta de aprendizaje reiniciada.';
}

const root = () => ($('root').value || 'rfid').trim().replace(/\/+$/, '');
const reader = () => $('reader').value;
const badge = (el, text, cls) => {
  el.textContent = text;
  el.className = 'badge ' + (cls || '');
};

// ---- connection ----

function defaultUrl() {
  const scheme = location.protocol === 'https:' ? 'wss' : 'ws';
  return `${scheme}://${location.hostname}:${scheme === 'wss' ? 9443 : 9001}`;
}

async function loadUiConfig() {
  const params = new URLSearchParams(location.search);
  if (/^https?:$/.test(location.protocol)) {
    try {
      const response = await fetch('/api/lab/config', { headers: { Accept: 'application/json' } });
      if (response.ok) {
        state.config = await response.json();
        if (state.config.wsUrl) {
          $('url').value = state.config.wsUrl;
        }
        if (state.config.topicRoot) {
          $('root').value = state.config.topicRoot;
          $('filter').value = `${state.config.topicRoot}/#`;
          $('pubTopic').value = `${state.config.topicRoot}/reader-01/cmd`;
        }
        if (state.config.learningUrl) {
          document.querySelectorAll('[data-learning-link]').forEach((a) => { a.href = state.config.learningUrl; });
        }
        if (state.config.repositoryUrl) {
          document.querySelectorAll('[data-repo-link]').forEach((a) => { a.href = state.config.repositoryUrl; });
        }
      }
    } catch (e) {
      /* static hosting: keep defaults and query parameters */
    }
  }
  if (params.get('ws')) {
    $('url').value = params.get('ws');
  }
  if (params.get('root')) {
    const rootValue = params.get('root').replace(/\/+$/, '');
    $('root').value = rootValue;
    $('filter').value = `${rootValue}/#`;
    $('pubTopic').value = `${rootValue}/reader-01/cmd`;
  }
}

function setEnabled(on) {
  document.querySelectorAll('[data-cmd],[data-sim],#playScenario,#publish,#subscribe,#setPower,#setFilter')
    .forEach((b) => {
      b.disabled = !on;
    });
}

// Visual only: the command buttons wait for the reader's status, or ~3 s.
function setPending(on) {
  clearTimeout(pendingTimer);
  pendingTimer = on ? setTimeout(() => setPending(false), 3000) : 0;
  document.querySelectorAll('[data-cmd]').forEach((b) => {
    b.disabled = on || !(state.client && state.client.connected);
    b.setAttribute('aria-busy', String(on));
  });
}

function connect() {
  const persistent = $('persist').checked;
  const opts = {
    clientId: 'panel-' + Math.random().toString(16).slice(2, 8),
    protocolVersion: 5,
    clean: !persistent,
    connectTimeout: 4000,
    reconnectPeriod: 3000,
  };
  if (persistent) {
    opts.properties = { sessionExpiryInterval: 300 }; // queued QoS 1 survives a reload
  }
  const user = $('user').value.trim();
  if (user) {
    opts.username = user;
    opts.password = $('pass').value;
  }

  state.client = mqtt.connect(($('url').value || defaultUrl()).trim(), opts);
  const c = state.client;
  c.on('connect', () => {
    badge($('badge-mqtt'), persistent ? 'MQTT on · sesión' : 'MQTT on', 'ok');
    $('connect').textContent = 'Desconectar';
    setEnabled(true);
    setPending(false);
    completeStep('connect');
    subscribe();
  });
  c.on('reconnect', () => badge($('badge-mqtt'), 'MQTT reconectando', 'warn'));
  c.on('close', () => {
    badge($('badge-mqtt'), 'MQTT off', 'err');
    badge($('badge-state'), '-', '');
    badge($('badge-llrp'), 'LLRP ?', '');
    setEnabled(false);
    $('connect').textContent = 'Conectar';
  });
  c.on('error', (e) => badge($('badge-mqtt'), 'MQTT error: ' + e.message, 'err'));
  c.on('message', onMessage);
}

function disconnect() {
  state.client.end(true);
  state.client = null;
  badge($('badge-mqtt'), 'MQTT off', 'err');
  setEnabled(false);
  $('connect').textContent = 'Conectar';
}

function subscribe() {
  const c = state.client;
  if (!c || !c.connected) {
    return;
  }
  c.subscribe($('filter').value.trim() || `${root()}/#`, { qos: 1 });
}

// ---- incoming ----

function onMessage(topic, payload, packet) {
  const text = payload.toString();
  logMessage(topic, text, packet);

  const parts = topic.split('/');
  if (parts.length < 3) {
    return;
  }
  const id = parts[1];
  const kind = parts.slice(2).join('/');
  if (kind === 'status') {
    try {
      const status = JSON.parse(text);
      state.readers.set(id, status);
      renderReaders();
      if (id === reader()) {
        renderReaderState(status);
        setPending(false);
        if (status.state === 'INVENTORY_RUNNING') {
          completeStep('inventory');
        }
      }
    } catch (e) {
      /* not JSON: ignore */
    }
  } else if (kind === 'field') {
    try {
      state.fields.set(id, JSON.parse(text).tagsInField);
      renderField();
    } catch (e) {
      /* ignore */
    }
  } else if (kind === 'config') {
    try {
      const config = JSON.parse(text);
      $('power').value = config.antennas && config.antennas[0] ? config.antennas[0].powerDbm : 27;
      $('epcFilter').value = config.filter || '';
    } catch (e) {
      /* ignore */
    }
  } else if (kind === 'reads') {
    onReads(text);
  }
}

function onReads(text) {
  let batch;
  try {
    batch = JSON.parse(text);
  } catch (e) {
    return;
  }
  const now = Date.now();
  const nowSlot = Math.floor(now / 1000);
  const oldestSlot = nowSlot - (CHART_WINDOW_SECONDS - 1);
  if ((batch.reads || []).length) {
    completeStep('reads');
  }
  for (const r of batch.reads || []) {
    const prev = state.tags.get(r.epc);
    const slots = prev ? prev.slots : new Map();
    for (const slot of slots.keys()) {
      if (slot < oldestSlot) {
        slots.delete(slot);
      }
    }
    const bucket = slots.get(nowSlot) || { count: 0, rssi: r.rssi };
    const increment = r.seenCount || 1;
    bucket.count += increment;
    if (typeof r.rssi === 'number' && (typeof bucket.rssi !== 'number' || r.rssi > bucket.rssi)) {
      bucket.rssi = r.rssi;
    }
    slots.set(nowSlot, bucket);
    state.tags.set(r.epc, {
      uri: r.uri,
      antenna: r.antenna,
      rssi: r.rssi,
      seen: (prev ? prev.seen : 0) + increment,
      last: now,
      slots,
    });
    state.reads.push(now);
  }
  state.dirty = true;
}

// ---- rendering ----

function renderReaders() {
  const sel = $('reader');
  const ids = [...state.readers.keys()].sort();
  if (sel.dataset.ids === ids.join(',')) {
    return;
  }
  sel.dataset.ids = ids.join(',');
  const keep = sel.value;
  sel.textContent = '';
  if (!ids.length) {
    sel.append(new Option('(ningún lector)', ''));
    return;
  }
  for (const id of ids) {
    sel.append(new Option(id, id));
  }
  sel.value = ids.includes(keep) ? keep : ids[0];
  renderReaderState(state.readers.get(sel.value) || {});
}

function renderReaderState(status) {
  const st = status.state || '?';
  const broken = st === 'OFFLINE' || st === 'DISCONNECTED';
  // verde = leyendo, ámbar = conectado pero parado, gris = conectado en reposo, rojo = caído
  const cls = st === 'INVENTORY_RUNNING' ? 'ok' : broken ? 'err'
    : (st === 'INVENTORY_STOPPED' || st === 'ROSPEC_DISABLED') ? 'warn' : '';
  badge($('badge-state'), st, cls);
  badge($('badge-llrp'), broken ? 'LLRP sin conexión' : 'LLRP ok', broken ? 'err' : 'ok');
}

function renderField() {
  const n = state.fields.get(reader());
  $('kField').textContent = n === undefined ? '-' : n;
}

function rssiClass(rssi) {
  if (typeof rssi !== 'number') {
    return 'rssi-mid';
  }
  if (rssi >= -55) {
    return 'rssi-strong';
  }
  return rssi >= -70 ? 'rssi-mid' : 'rssi-weak';
}

function renderReadsChart(epcs) {
  const box = $('readsChart');
  const body = $('readsChartBody');
  const meta = $('readsChartMeta');
  if (!box || !body || !meta) {
    return;
  }
  if (!epcs.length) {
    box.hidden = true;
    body.replaceChildren();
    meta.textContent = '';
    return;
  }
  box.hidden = false;
  const ranked = epcs.map((epc) => ({ epc, tag: state.tags.get(epc) }))
    .sort((left, right) => right.tag.seen - left.tag.seen || left.epc.localeCompare(right.epc));
  const visible = ranked.slice(0, CHART_MAX_EPCS);
  const nowSlot = Math.floor(Date.now() / 1000);
  const firstSlot = nowSlot - (CHART_WINDOW_SECONDS - 1);
  let maxCell = 0;
  for (const { tag } of visible) {
    for (const [slot, bucket] of tag.slots || []) {
      if (slot >= firstSlot && bucket.count > maxCell) {
        maxCell = bucket.count;
      }
    }
  }
  const omitted = ranked.length - visible.length;
  meta.textContent = `${omitted > 0 ? `Top ${visible.length} de ${ranked.length} EPC · ` : ''}últimos ${CHART_WINDOW_SECONDS} s · 1 columna = 1 s`;
  const fragment = document.createDocumentFragment();
  for (const { epc, tag } of visible) {
    const row = document.createElement('button');
    row.type = 'button';
    row.className = 'heat-row';
    const rssiText = typeof tag.rssi === 'number' ? `${tag.rssi} dBm` : 'desconocido';
    row.title = `EPC ${epc} · ${tag.seen} lecturas · pulsa para inspeccionar`;
    row.setAttribute('aria-label', `EPC ${epc}, ${tag.seen} lecturas, RSSI ${rssiText}. Pulsa para inspeccionar.`);
    row.onclick = () => inspectEpc(epc);

    const label = el('span', 'heat-label');
    label.append(
      el('b', null, epc),
      el('small', null, tag.uri ? tag.uri.replace('urn:epc:tag:sgtin-96:', '') : 'no es SGTIN-96'));

    const cells = el('span', 'heat-cells');
    cells.setAttribute('aria-hidden', 'true');
    for (let slot = firstSlot; slot <= nowSlot; slot += 1) {
      const bucket = (tag.slots || new Map()).get(slot);
      const cell = el('span', 'heat-cell');
      if (bucket && bucket.count > 0) {
        cell.classList.add('has-reads', rssiClass(bucket.rssi));
        cell.style.opacity = (0.28 + 0.72 * (bucket.count / Math.max(1, maxCell))).toFixed(2);
        const time = new Date(slot * 1000).toLocaleTimeString('es-ES', { hour12: false });
        const cellRssi = typeof bucket.rssi === 'number' ? `${bucket.rssi} dBm` : 'RSSI desconocido';
        cell.title = `${time} · ${bucket.count} ${bucket.count === 1 ? 'lectura' : 'lecturas'} · ${cellRssi}`;
      }
      cells.append(cell);
    }

    const stats = el('span', 'heat-meta');
    stats.append(el('b', null, tag.seen), el('small', null, typeof tag.rssi === 'number' ? `${tag.rssi} dBm` : '—'));
    row.append(label, cells, stats);
    fragment.append(row);
  }
  body.replaceChildren(fragment);
}

function renderTags() {
  const body = $('rows');
  const epcs = [...state.tags.keys()].sort();
  $('tagCount').textContent = epcs.length ? `(${epcs.length})` : '';
  renderReadsChart(epcs);
  const fragment = document.createDocumentFragment();
  for (const epc of epcs) {
    const t = state.tags.get(epc);
    const tr = document.createElement('tr');
    tr.className = 'tag-row';
    tr.tabIndex = 0;
    tr.title = 'Pulsa para ver el desglose de bits del EPC';
    tr.onclick = () => inspectEpc(epc);
    tr.onkeydown = (event) => {
      if (event.key === 'Enter' || event.key === ' ') {
        event.preventDefault();
        inspectEpc(epc);
      }
    };

    // el EPC y su SGTIN van en la misma celda, en dos lineas: caben enteros y se leen mejor
    const id = document.createElement('td');
    id.className = 'tag-id';
    const code = document.createElement('b');
    code.textContent = epc;
    const sgtin = document.createElement('span');
    sgtin.textContent = t.uri ? t.uri.replace('urn:epc:tag:sgtin-96:', '') : 'no es SGTIN-96';
    sgtin.title = t.uri || '';
    id.append(code, sgtin);
    tr.append(id);

    const cells = [t.antenna, t.rssi, t.seen,
      new Date(t.last).toLocaleTimeString('es-ES', { hour12: false })];
    for (const value of cells) {
      const td = document.createElement('td');
      td.textContent = value;
      tr.append(td);
    }
    fragment.append(tr);
  }
  if (!epcs.length) {
    const tr = document.createElement('tr');
    tr.className = 'empty';
    const td = document.createElement('td');
    td.colSpan = 5;
    td.textContent = 'Aún no hay lecturas. Pulsa Inventario o carga un escenario.';
    tr.append(td);
    fragment.append(tr);
  }
  body.replaceChildren(fragment);
}

function logMessage(topic, text, packet) {
  const box = $('log');
  const entry = document.createElement('div');
  entry.className = 'entry';
  entry.dataset.kind = topic.split('/').pop(); // colour rail only; MQTT data untouched

  const head = document.createElement('span');
  head.className = 't';
  head.textContent = new Date().toLocaleTimeString() + ' ';

  const name = document.createElement('b');
  name.textContent = topic;

  const meta = document.createElement('span');
  meta.className = 'q';
  meta.textContent = ` q${packet.qos}${packet.retain ? ' retained' : ''}`;

  const body = document.createElement('div');
  body.textContent = text.length > 160 ? text.slice(0, 160) + '…' : text;

  entry.append(head, name, meta, body);
  entry.onclick = () => showDetail(topic, text, packet);
  box.prepend(entry);
  while (box.childElementCount > MAX_LOG) {
    box.lastElementChild.remove();
  }
}

const DETAIL_NOTES = {
  reads: 'Lote de lecturas RFID: cada elemento es un EPC leído por una antena con su RSSI y contador.',
  status: 'Estado del lector: retained y QoS 1; si el bridge desaparece, el broker publica el LWT OFFLINE.',
  field: 'Tamaño del campo RF simulado: retained para que un panel nuevo vea el estado real al entrar.',
  config: 'Configuración vigente del lector (potencia, filtro Select y memorias): retained.',
  cmd: 'Comando del panel: viaja con QoS 1 y normalmente responseTopic + correlationData (patrón petición/respuesta MQTT 5).',
  sim: 'Orden didáctica al simulador: cambiar tags, potencia o filtro sin tocar hardware.',
  reply: 'Respuesta al comando: conserva correlationData para que el emisor sepa a qué petición contesta.',
};

function showDetail(topic, text, packet) {
  completeStep('inspect');
  const p = packet.properties || {};
  const props = {
    qos: packet.qos,
    retained: !!packet.retain,
    messageExpiryInterval: p.messageExpiryInterval,
    contentType: p.contentType,
    responseTopic: p.responseTopic,
    correlationData: p.correlationData ? new TextDecoder().decode(p.correlationData) : undefined,
    userProperties: p.userProperties,
  };
  const kind = topic.split('/').pop();
  $('detailKind').textContent = kind || 'mensaje';
  $('detailTools').hidden = false;
  const notes = [DETAIL_NOTES[kind]].filter(Boolean);
  if (props.retained) {
    notes.push('Retained: el broker conserva el último valor de este topic y lo entrega nada más suscribirse.');
  }
  if (props.qos === 0) {
    notes.push('QoS 0: como mucho una vez; si el consumidor no sigue el ritmo, el mensaje se pierde (a propósito en reads).');
  } else if (props.qos === 1) {
    notes.push('QoS 1: al menos una vez; el emisor espera PUBACK y puede haber duplicados.');
  } else if (props.qos === 2) {
    notes.push('QoS 2: exactamente una vez; más intercambios de control para evitar duplicados.');
  }
  if (p.responseTopic) {
    notes.push('responseTopic: indica al receptor dónde responder sin conocer el topic de vuelta.');
  }
  if (p.correlationData) {
    notes.push('correlationData: bytes que permiten casar la respuesta con la petición.');
  }
  if (p.userProperties) {
    notes.push('userProperties: metadatos clave/valor propios de MQTT 5 (aquí readerId y schema).');
  }
  if (p.contentType) {
    notes.push('contentType: declara el formato del payload (application/json).');
  }
  if (p.messageExpiryInterval) {
    notes.push(`messageExpiryInterval (${p.messageExpiryInterval} s): el broker descarta comandos caducados.`);
  }
  const lines = [
    `topic: ${topic}`,
    `nota: ${notes.join(' ') || 'Mensaje MQTT publicado en el bus del laboratorio.'}`,
    `properties: ${JSON.stringify(props, null, 2)}`,
    '',
    'payload:',
    pretty(text),
  ];
  $('detail').textContent = lines.join('\n');
}

function pretty(text) {
  try {
    return JSON.stringify(JSON.parse(text), null, 2);
  } catch (e) {
    return text;
  }
}

function el(tag, className, text) {
  const node = document.createElement(tag);
  if (className) {
    node.className = className;
  }
  if (text !== undefined && text !== null) {
    node.textContent = String(text);
  }
  return node;
}

async function inspectEpc(hex) {
  const dialog = $('epcDialog');
  const body = $('epcBody');
  body.replaceChildren(el('p', 'epc-loading', 'Consultando al servicio Java de EPC…'));
  if (!dialog.open) {
    dialog.showModal();
  }
  try {
    const response = await fetch(`/api/learning/epc/${encodeURIComponent(hex)}`, {
      headers: { Accept: 'application/json' },
    });
    const data = await response.json();
    if (!response.ok) {
      throw new Error(data.error || `HTTP ${response.status}`);
    }
    renderEpcExplanation(body, data);
    completeStep('epc');
  } catch (error) {
    body.replaceChildren(
      el('div', 'epc-lead', null),
      el('div', 'epc-error', `No se pudo inspeccionar el EPC: ${error.message}`));
    body.firstElementChild.append(el('code', null, hex));
  }
}

function renderEpcExplanation(body, data) {
  body.replaceChildren();
  const lead = el('div', 'epc-lead');
  lead.append(el('code', null, data.hex));
  if (!data.sgtin96) {
    lead.append(el('p', null, 'EPC válido de 96 bits, pero no sigue el esquema GS1 SGTIN-96.'));
    body.append(lead, el('div', 'epc-error', data.error || 'Cabecera no reconocida como SGTIN-96.'));
    return;
  }
  lead.append(el('p', null, data.tagUri));
  body.append(lead);

  const bits = el('div', 'epc-bits');
  bits.setAttribute('aria-label', 'Mapa de bits del EPC');
  data.segments.forEach((segment, index) => {
    const part = el('span', `s${index % 6}`, segment.name);
    part.style.flexGrow = String(segment.endBit - segment.startBit);
    part.title = `${segment.name}: bits ${segment.startBit}..${segment.endBit - 1} = ${segment.value}`;
    bits.append(part);
  });
  body.append(bits);

  const grid = el('div', 'epc-grid');
  [
    ['Filter', data.filter],
    ['Partition', data.partition],
    ['Prefijo empresa', `${data.companyPrefixBits} bits · ${data.companyPrefixDigits} dígitos`],
    ['Company prefix', data.companyPrefix],
    ['Item reference', data.itemReference],
    ['Serial', data.serial],
  ].forEach(([label, value]) => {
    const cell = el('div', 'epc-cell');
    cell.append(el('span', null, label), el('b', null, value));
    grid.append(cell);
  });
  body.append(grid);

  const table = el('table', 'epc-table');
  const head = document.createElement('thead');
  const headRow = document.createElement('tr');
  ['Campo', 'Bits', 'Binario', 'Valor', 'Qué explica'].forEach((text) => headRow.append(el('th', null, text)));
  head.append(headRow);
  const tbody = document.createElement('tbody');
  data.segments.forEach((segment) => {
    const row = document.createElement('tr');
    row.append(el('td', null, segment.name));
    const range = el('td', null);
    range.append(el('code', null, `${segment.startBit}–${segment.endBit - 1}`));
    row.append(range);
    const bin = el('td', null);
    bin.append(el('code', null, segment.binary));
    row.append(bin, el('td', null, segment.value), el('td', null, segment.description));
    tbody.append(row);
  });
  table.append(head, tbody);
  body.append(table);
}

// ---- outgoing ----

function requestId() {
  return 'req-' + Date.now().toString(36);
}

function target() {
  const r = reader();
  if (!r) {
    alert('No hay ningún lector visible. Espera un status retenido o cambia la raíz de topics.');
    return null;
  }
  return `${root()}/${r}`;
}

function command(action) {
  const t = target();
  if (!t || !state.client) {
    return;
  }
  const id = requestId();
  setPending(true);
  state.client.publish(`${t}/cmd`, JSON.stringify({ action, requestId: id }), {
    qos: 1,
    properties: {
      messageExpiryInterval: 5, // a start delivered 30 s late must not start anything
      responseTopic: `${root()}/panel/reply`,
      correlationData: new TextEncoder().encode(id),
    },
  });
}

function simulate(action, extra) {
  const t = target();
  if (!t || !state.client) {
    return;
  }
  state.client.publish(`${t}/sim`, JSON.stringify(Object.assign({ action }, extra || {})), { qos: 1 });
  if (action === 'addTags' || action === 'removeTags' || action === 'clear' || action === 'script') {
    completeStep('field');
  }
  if (action === 'power' || action === 'filter') {
    completeStep('rf');
  }
}

function publishFree() {
  const topic = $('pubTopic').value.trim();
  if (!topic || !state.client) {
    return;
  }
  const props = {};
  const expiry = Number($('pubExpiry').value);
  if (expiry > 0) {
    props.messageExpiryInterval = expiry;
  }
  const response = $('pubResponse').value.trim();
  if (response) {
    props.responseTopic = response;
  }
  state.client.publish(topic, $('pubPayload').value, {
    qos: Number($('pubQos').value),
    retain: $('pubRetain').checked,
    properties: Object.keys(props).length ? props : undefined,
  });
}

// ---- wiring ----

$('url').value = defaultUrl();
$('pubTopic').value = 'rfid/reader-01/cmd';
loadUiConfig();

$('connect').onclick = () => (state.client ? disconnect() : connect());
$('subscribe').onclick = subscribe;
$('publish').onclick = publishFree;
$('copyDetail').onclick = async () => {
  const button = $('copyDetail');
  try {
    await navigator.clipboard.writeText($('detail').textContent);
    button.textContent = 'Copiado';
  } catch (e) {
    button.textContent = 'No disponible';
  }
  setTimeout(() => { button.textContent = 'Copiar detalle'; }, 1500);
};
$('closeEpc').onclick = () => $('epcDialog').close();
$('epcDialog').addEventListener('click', (event) => {
  if (event.target === $('epcDialog')) {
    $('epcDialog').close();
  }
});

document.querySelectorAll('[data-cmd]').forEach((b) => {
  b.onclick = () => command(b.dataset.cmd);
});
document.querySelectorAll('[data-sim]').forEach((b) => {
  b.onclick = () => simulate(b.dataset.sim, b.dataset.count ? { count: Number(b.dataset.count) } : {});
});
$('playScenario').onclick = () => {
  const name = $('scenario').value.trim();
  if (name) {
    simulate('script', { name });
  }
};
$('setPower').onclick = () => {
  simulate('power', {
    antenna: Number($('antennaSel').value) || 0,
    dbm: Number($('power').value),
  });
};
$('setFilter').onclick = () => {
  const prefix = $('epcFilter').value.trim();
  simulate('filter', { epcPrefix: prefix });
};
$('resetTags').onclick = () => {
  state.tags.clear();
  state.reads = [];
  state.dirty = true;
};
$('resetGuide').onclick = resetGuide;
$('reader').onchange = () => {
  renderReaderState(state.readers.get(reader()) || {});
  renderField();
};

setInterval(() => {
  if (!state.dirty && !state.tags.size) {
    return;
  }
  const now = Date.now();
  state.reads = state.reads.filter((t) => now - t < WINDOW_MS);
  $('kRate').textContent = (state.reads.length / (WINDOW_MS / 1000)).toFixed(1);
  $('kUnique').textContent = state.tags.size;
  if (state.dirty) {
    state.dirty = false;
    renderTags();
    lastChartSlot = Math.floor(now / 1000);
  } else {
    const currentSlot = Math.floor(now / 1000);
    if (state.tags.size && currentSlot !== lastChartSlot) {
      renderReadsChart([...state.tags.keys()]);
      lastChartSlot = currentSlot;
    }
  }
}, 500);

restoreGuide();
setEnabled(false);