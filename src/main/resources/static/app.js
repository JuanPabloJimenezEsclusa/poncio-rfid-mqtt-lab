'use strict';

// The panel is just another MQTT client: it subscribes to the bus and publishes commands.
// Nothing here talks HTTP to the app.

const $ = (id) => document.getElementById(id);
const MAX_LOG = 200;
const WINDOW_MS = 5000;

const state = {
  client: null,
  readers: new Map(), // readerId -> last status payload
  tags: new Map(),    // epc -> {uri, antenna, rssi, seen, last}
  reads: [],          // timestamps of the last reads, for the rate
  fields: new Map(),  // readerId -> tags in the RF field
  dirty: true,
};

let pendingTimer = 0;

const root = () => ($('root').value || 'rfid').trim().replace(/\/+$/, '');
const reader = () => $('reader').value;
const badge = (el, text, cls) => {
  el.textContent = text;
  el.className = 'badge ' + (cls || '');
};

// ---- connection ----

function defaultUrl() {
  return `ws://${location.hostname}:9001`;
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
  for (const r of batch.reads || []) {
    const prev = state.tags.get(r.epc);
    state.tags.set(r.epc, {
      uri: r.uri,
      antenna: r.antenna,
      rssi: r.rssi,
      seen: (prev ? prev.seen : 0) + (r.seenCount || 1),
      last: now,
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
  const cls = st === 'INVENTORY_RUNNING' ? 'ok' : broken ? 'err' : st === 'INVENTORY_STOPPED' ? 'warn' : '';
  badge($('badge-state'), st, cls);
  badge($('badge-llrp'), broken ? 'LLRP sin conexión' : 'LLRP ok', broken ? 'err' : 'ok');
}

function renderField() {
  const n = state.fields.get(reader());
  $('kField').textContent = n === undefined ? '-' : n;
}

function renderTags() {
  const body = $('rows');
  const epcs = [...state.tags.keys()].sort();
  $('tagCount').textContent = epcs.length ? `(${epcs.length})` : '';
  const fragment = document.createDocumentFragment();
  for (const epc of epcs) {
    const t = state.tags.get(epc);
    const tr = document.createElement('tr');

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

function showDetail(topic, text, packet) {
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
  $('detail').textContent = `topic: ${topic}\nproperties: ${JSON.stringify(props, null, 2)}\n\npayload:\n${pretty(text)}`;
}

function pretty(text) {
  try {
    return JSON.stringify(JSON.parse(text), null, 2);
  } catch (e) {
    return text;
  }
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

$('connect').onclick = () => (state.client ? disconnect() : connect());
$('subscribe').onclick = subscribe;
$('publish').onclick = publishFree;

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
$('setPower').onclick = () => simulate('power', {
  antenna: Number($('antennaSel').value) || 0,
  dbm: Number($('power').value),
});
$('setFilter').onclick = () => simulate('filter', { epcPrefix: $('epcFilter').value.trim() });
$('resetTags').onclick = () => {
  state.tags.clear();
  state.reads = [];
  state.dirty = true;
};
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
  }
}, 500);

setEnabled(false);