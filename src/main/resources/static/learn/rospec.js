'use strict';

// Laboratorio ROSpec: esquema TLV, transiciones legales y constructor de ADD_ROSPEC.
(function () {
  const ROSPEC_STATES = ['NONE', 'DISABLED', 'INACTIVE', 'ACTIVE'];
  const TRANSITIONS = {
    DISABLED: { ENABLE_ROSPEC: 'INACTIVE' },
    INACTIVE: { START_ROSPEC: 'ACTIVE', DISABLE_ROSPEC: 'DISABLED' },
    ACTIVE: { STOP_ROSPEC: 'INACTIVE' },
  };
  const COMMANDS = {
    ADD_ROSPEC: 20, DELETE_ROSPEC: 21, START_ROSPEC: 22, STOP_ROSPEC: 23,
    ENABLE_ROSPEC: 24, DISABLE_ROSPEC: 25,
  };

  function u8(value) {
    return [value & 0xFF];
  }

  function u16(value) {
    return [(value >>> 8) & 0xFF, value & 0xFF];
  }

  function u32(value) {
    return [
      Math.floor(value / 0x1000000) & 0xFF,
      (value >>> 16) & 0xFF,
      (value >>> 8) & 0xFF,
      value & 0xFF,
    ];
  }

  function concat(...arrays) {
    const out = [];
    arrays.forEach((part) => out.push(...part));
    return out;
  }

  function hexOf(bytes) {
    return bytes.map((b) => (b & 0xFF).toString(16).toUpperCase().padStart(2, '0')).join('');
  }

  function tlv(type, ...parts) {
    const value = concat(...parts);
    return concat(u16(type & 0x3FF), u16(4 + value.length), value);
  }

  function message(type, messageId, body) {
    const total = 10 + body.length;
    const first = (3 << 10) | type;
    return hexOf(concat(u16(first), u32(total), u32(messageId), body));
  }

  function normalizePrefix(prefix) {
    const value = String(prefix || '').trim().toUpperCase();
    if (!value) {
      return '';
    }
    return /^[0-9A-F]+$/.test(value) ? value : null;
  }

  function bytesFromHex(hex) {
    const out = [];
    for (let index = 0; index < hex.length; index += 2) {
      out.push(parseInt(hex.slice(index, index + 2), 16));
    }
    return out;
  }

  function inventorySpec(prefix) {
    if (!prefix) {
      return tlv(186, u16(1), u8(1));
    }
    const maskHex = prefix.length % 2 === 0 ? prefix : `${prefix}0`;
    const mask = tlv(332, u8(0x40), u16(0), u16(prefix.length * 4), bytesFromHex(maskHex));
    const action = tlv(334, u8(0));
    const filter = tlv(331, u8(0), mask, action);
    const command = tlv(330, u8(0), filter);
    const antenna = tlv(222, u16(0), command);
    return tlv(186, u16(1), u8(1), antenna);
  }

  function addRoSpecBody(roSpecId, epcPrefix) {
    const prefix = normalizePrefix(epcPrefix);
    if (prefix === null) {
      throw new Error('El prefijo EPC debe ser hexadecimal.');
    }
    const startTrigger = tlv(179, u8(0));
    const stopTrigger = tlv(182, u8(0), u32(0));
    const boundary = tlv(178, startTrigger, stopTrigger);
    const aiStop = tlv(184, u8(0), u32(0));
    const inventory = inventorySpec(prefix);
    const aiSpec = tlv(183, u16(1), u16(0), aiStop, inventory);
    const selector = 0x8000 | 0x1000 | 0x0400 | 0x0200 | 0x0080;
    const content = tlv(238, u16(selector));
    const report = tlv(237, u8(1), u16(0), content);
    return tlv(177, u32(roSpecId), u8(0), u8(0), boundary, aiSpec, report);
  }

  function buildAddRoSpec(roSpecId, messageId, epcPrefix) {
    return message(COMMANDS.ADD_ROSPEC, messageId || 1, addRoSpecBody(roSpecId, epcPrefix));
  }

  function commandFrame(command, roSpecId, messageId) {
    if (command === 'ADD_ROSPEC') {
      return buildAddRoSpec(roSpecId, messageId);
    }
    const type = COMMANDS[command];
    const body = command === 'DELETE_ROSPEC' && roSpecId === 0 ? u32(0) : u32(roSpecId);
    return message(type, messageId, body);
  }

  function nextState(state, command) {
    if (command === 'ADD_ROSPEC') {
      return state === 'NONE'
        ? { ok: true, state: 'DISABLED' }
        : { ok: false, state, error: 'ADD_ROSPEC: ya existe una ROSpec con ese ID' };
    }
    if (command === 'DELETE_ROSPEC') {
      return state === 'NONE'
        ? { ok: false, state, error: 'DELETE_ROSPEC: no hay ROSpec que borrar' }
        : { ok: true, state: 'NONE' };
    }
    const target = TRANSITIONS[state] && TRANSITIONS[state][command];
    if (target) {
      return { ok: true, state: target };
    }
    return {
      ok: false, state,
      error: `${command}: ilegal en ${state} (M_FieldError 101)`,
    };
  }

  function lifecycle(roSpecId) {
    const steps = [
      ['clear', 'DELETE_ROSPEC', 0, '—', 'Borra todas las ROSpec previas (ID 0 = todas)'],
      ['add', 'ADD_ROSPEC', roSpecId, 'DISABLED', 'Añade la ROSpec; nace DISABLED'],
      ['enable', 'ENABLE_ROSPEC', roSpecId, 'INACTIVE', 'Habilita la ROSpec para poder arrancarla'],
      ['start', 'START_ROSPEC', roSpecId, 'ACTIVE', 'Empieza a emitir RO_ACCESS_REPORT'],
      ['stop', 'STOP_ROSPEC', roSpecId, 'INACTIVE', 'Detiene el inventario'],
      ['disable', 'DISABLE_ROSPEC', roSpecId, 'DISABLED', 'Vuelve a DISABLED'],
      ['remove', 'DELETE_ROSPEC', roSpecId, '—', 'Elimina la ROSpec del lector'],
    ];
    return steps.map(([step, command, targetId, expectedState, explanation], index) => ({
      step, command, type: COMMANDS[command], expectedState, explanation,
      hex: commandFrame(command, targetId, index + 1),
    }));
  }

  const SCHEMA = {
    header: [
      ['Reserved', '3 bits', 'Debe viajar a cero'],
      ['Version', '3 bits', '3 = LLRP 2.0, 2 = negociación, 1 = sesión inicial'],
      ['MessageType', '10 bits', '20 ADD_ROSPEC, 22 START_ROSPEC, 61 RO_ACCESS_REPORT...'],
      ['Length', '32 bits', 'Bytes totales, cabecera incluida'],
      ['MessageId', '32 bits', 'Casa petición con respuesta'],
    ],
    roSpec: {
      type: 177, name: 'ROSpec', kind: 'TLV',
      fields: [['ROSpecID', 'u32'], ['Priority', 'u8'], ['CurrentState', 'u8 (0 DISABLED, 1 INACTIVE, 2 ACTIVE)']],
      summary: 'Receta completa de una sesión de inventario.',
      children: [
        {
          type: 178, name: 'ROBoundarySpec', kind: 'TLV', fields: [],
          summary: 'Cuándo empieza y termina la ROSpec completa.',
          children: [
            {
              type: 179, name: 'ROSpecStartTrigger', kind: 'TLV',
              fields: [['ROSpecStartTriggerType', 'u8: 0 Null (host), 1 Immediate, 2 Periodic...']],
              summary: 'Disparador de inicio.', children: [],
            },
            {
              type: 182, name: 'ROSpecStopTrigger', kind: 'TLV',
              fields: [['ROSpecStopTriggerType', 'u8: 0 Null (host), 1 Duration...'], ['DurationTriggerValue', 'u32 ms']],
              summary: 'Disparador de fin.', children: [],
            },
          ],
        },
        {
          type: 183, name: 'AISpec', kind: 'TLV',
          fields: [['AntennaCount', 'u16'], ['AntennaIDs', 'u16[] (0 = todas)']],
          summary: 'Qué antenas escuchan en esta parte de la ROSpec.',
          children: [
            {
              type: 184, name: 'AISpecStopTrigger', kind: 'TLV',
              fields: [['AISpecStopTriggerType', 'u8'], ['DurationTriggerValue', 'u32 ms']],
              summary: 'Cuándo termina esta AISpec.', children: [],
            },
            {
              type: 186, name: 'InventoryParameterSpec', kind: 'TLV',
              fields: [['InventoryParameterSpecID', 'u16'], ['ProtocolID', 'u8: 1 = EPCglobal C1G2']],
              summary: 'Parámetros de inventario para las antenas.',
              children: [{
                type: 222, name: 'AntennaConfiguration', kind: 'TLV',
                fields: [['AntennaID', 'u16 (0 = todas)']],
                summary: 'Configuración de antena; en la ROSpec puede llevar el filtro C1G2.',
                children: [{
                  type: 330, name: 'C1G2InventoryCommand', kind: 'TLV',
                  fields: [['TagInventoryStateAware', 'u8: 0 = lo gestiona el lector']],
                  summary: 'Comando de inventario Gen2.',
                  children: [{
                    type: 331, name: 'C1G2Filter', kind: 'TLV',
                    fields: [['T', 'u2: 0 = sin truncar']],
                    summary: 'Filtro Select opcional.',
                    children: [
                      {
                        type: 332, name: 'C1G2TagInventoryMask', kind: 'TLV',
                        fields: [['MB', 'u2: 1 = EPC'], ['Pointer', 'u16: 0'], ['MaskBitCount', 'u16: bits del prefijo * 4'], ['TagMask', 'bytes del prefijo']],
                        summary: 'Máscara del filtro EPC.', children: [],
                      },
                      {
                        type: 334, name: 'C1G2TagInventoryStateUnawareFilterAction', kind: 'TLV',
                        fields: [['Action', 'u8: 0 = incluir coincidencias']],
                        summary: 'Acción del filtro.', children: [],
                      },
                    ],
                  }],
                }],
              }],
            },
          ],
        },
        {
          type: 237, name: 'ROReportSpec', kind: 'TLV',
          fields: [['ROReportTrigger', 'u8: 1 = upon N tags or end of AISpec'], ['N', 'u16']],
          summary: 'Cuándo se emite el RO_ACCESS_REPORT y qué contiene.',
          children: [
            {
              type: 238, name: 'TagReportContentSelector', kind: 'TLV',
              fields: [['Selector bits', 'u16: 0x9680 = ROSpecID+Antenna+RSSI+FirstSeen+SeenCount']],
              summary: 'Máscara de campos opcionales del informe.', children: [],
            },
          ],
        },
      ],
    },
    messages: [
      [3, 'SET_READER_CONFIG', 'host → lector'],
      [13, 'SET_READER_CONFIG_RESPONSE', 'lector → host'],
      [46, 'GET_SUPPORTED_VERSION', 'host → lector (Ver=2)'],
      [56, 'GET_SUPPORTED_VERSION_RESPONSE', 'lector → host (Ver=2)'],
      [47, 'SET_PROTOCOL_VERSION', 'host → lector (Ver=2)'],
      [57, 'SET_PROTOCOL_VERSION_RESPONSE', 'lector → host (Ver=2)'],
      [20, 'ADD_ROSPEC', 'host → lector'], [21, 'DELETE_ROSPEC', 'host → lector'],
      [22, 'START_ROSPEC', 'host → lector'], [23, 'STOP_ROSPEC', 'host → lector'],
      [24, 'ENABLE_ROSPEC', 'host → lector'], [25, 'DISABLE_ROSPEC', 'host → lector'],
      [30, 'ADD_ROSPEC_RESPONSE', 'lector → host'], [31, 'DELETE_ROSPEC_RESPONSE', 'lector → host'],
      [32, 'START_ROSPEC_RESPONSE', 'lector → host'], [33, 'STOP_ROSPEC_RESPONSE', 'lector → host'],
      [34, 'ENABLE_ROSPEC_RESPONSE', 'lector → host'], [35, 'DISABLE_ROSPEC_RESPONSE', 'lector → host'],
      [61, 'RO_ACCESS_REPORT', 'lector → host'],
    ],
    tv: [
      ['EPC-96', '13', '12 B', 'EPC del tag'],
      ['ROSpecID', '9', '4 B', 'ROSpec que produjo la lectura'],
      ['AntennaID', '1', '2 B', 'Antena que vio el tag'],
      ['PeakRSSI', '6', '1 B', 'Potencia recibida en dBm'],
      ['FirstSeenTimestampUTC', '2', '8 B', 'Primera vez visto (µs UTC)'],
      ['TagSeenCount', '8', '2 B', 'Veces visto en la ronda'],
    ],
  };

  let state = 'NONE';
  let logs = [];

  function renderStates() {
    const box = document.getElementById('rospecStates');
    if (!box) {
      return;
    }
    box.replaceChildren();
    ROSPEC_STATES.forEach((name, index) => {
      const pill = window.Learning.mk('span', `state-pill${name === state ? ' current' : ''}`, name);
      box.append(pill);
      if (index < ROSPEC_STATES.length - 1) {
        box.append(window.Learning.mk('span', 'state-arrow', '→'));
      }
    });
  }

  function renderLog() {
    const box = document.getElementById('rospecLog');
    if (!box) {
      return;
    }
    box.replaceChildren();
    if (!logs.length) {
      box.append(window.Learning.mk('div', 'log-empty', 'Pulsa un comando para recorrer la máquina de estados.'));
      return;
    }
    logs.forEach((line) => {
      const row = window.Learning.mk('div', `log-line ${line.css || ''}`);
      row.append(window.Learning.mk('time', null, line.time),
        window.Learning.mk('span', 'kind', line.kind),
        window.Learning.mk('span', 'text', line.text));
      box.append(row);
    });
  }

  function currentRoSpecId() {
    const input = document.getElementById('rospecId');
    const value = Number(input ? input.value : 1);
    return Number.isSafeInteger(value) && value >= 1 && value <= 0xFFFFFFFF ? value : 1;
  }

  function runCommand(command) {
    const id = currentRoSpecId();
    const result = nextState(state, command);
    let hex;
    if (command === 'ADD_ROSPEC') {
      hex = buildAddRoSpec(id, 1);
    } else if (command === 'DELETE_ROSPEC') {
      hex = message(COMMANDS.DELETE_ROSPEC, 1, u32(0));
    } else {
      hex = commandFrame(command, id, 1);
    }
    const time = new Date().toLocaleTimeString('es-ES', { hour12: false });
    if (result.ok) {
      state = result.state;
      logs.unshift({
        time, kind: 'ok', css: 'delivery',
        text: `${command}(${id}) → ${state} · M_Success · ${hex}`,
      });
    } else {
      logs.unshift({
        time, kind: 'error', css: 'warn',
        text: `${result.error} · ${hex}`,
      });
    }
    logs = logs.slice(0, 30);
    renderStates();
    renderLog();
  }

  function renderBuilt(hex, id, prefix) {
    const box = document.getElementById('rospecBuilt');
    if (!box) {
      return;
    }
    box.replaceChildren();
    if (!hex) {
      box.append(window.Learning.mk('div', 'error-box', 'ROSpecID inválido o prefijo EPC no hexadecimal.'));
      return;
    }
    const head = window.Learning.mk('div', 'result-head');
    head.append(window.Learning.mk('span', 'badge ok', 'ADD_ROSPEC'),
      window.Learning.mk('code', null, hex));
    const filterText = prefix ? ` · filtro EPC ${prefix}` : ' · sin filtro';
    const meta = window.Learning.mk('p', 'source-link',
      `ROSpecID ${id}${filterText} · ${hex.length / 2} bytes · cabecera 10 B + ROSpec TLV ${hex.length / 2 - 10} B`);
    box.append(head, meta);
  }

  function buildFromInput() {
    const id = Number(document.getElementById('rospecBuildId').value);
    const prefixInput = document.getElementById('rospecBuildFilter');
    const prefix = normalizePrefix(prefixInput ? prefixInput.value : '');
    const valid = Number.isSafeInteger(id) && id >= 1 && id <= 0xFFFFFFFF && prefix !== null;
    const hex = valid ? buildAddRoSpec(id, 1, prefix) : '';
    renderBuilt(hex, id, prefix);
    return hex;
  }

  function renderParam(parent, param, openFirst) {
    const details = document.createElement('details');
    details.className = 'schema-node';
    if (openFirst) {
      details.open = true;
    }
    const summary = document.createElement('summary');
    summary.append(window.Learning.mk('span', 'tag-pill', `${param.kind} ${param.type}`),
      window.Learning.mk('b', null, param.name));
    details.append(summary);
    details.append(window.Learning.mk('p', 'muted compact', param.summary));
    if (param.fields.length) {
      const table = document.createElement('table');
      table.className = 'data';
      const tbody = document.createElement('tbody');
      param.fields.forEach(([name, format]) => {
        const tr = document.createElement('tr');
        tr.append(window.Learning.mk('td', null, name), window.Learning.mk('td', null, format));
        tbody.append(tr);
      });
      table.append(tbody);
      const wrap = document.createElement('div');
      wrap.className = 'table-wrap';
      wrap.append(table);
      details.append(wrap);
    }
    if (param.children.length) {
      const children = document.createElement('div');
      children.className = 'schema-children';
      param.children.forEach((child) => renderParam(children, child, false));
      details.append(children);
    }
    parent.append(details);
  }

  function renderSchema() {
    const treeBox = document.getElementById('rospecSchema');
    const msgBox = document.getElementById('rospecMessages');
    const tvBox = document.getElementById('rospecTv');
    if (!treeBox || !msgBox || !tvBox) {
      return;
    }
    treeBox.replaceChildren();
    const headTable = document.createElement('table');
    headTable.className = 'data';
    const headBody = document.createElement('tbody');
    SCHEMA.header.forEach(([name, bits, why]) => {
      const tr = document.createElement('tr');
      tr.append(window.Learning.mk('td', null, name), window.Learning.mk('td', null, bits),
        window.Learning.mk('td', null, why));
      headBody.append(tr);
    });
    headTable.append(headBody);
    const headWrap = document.createElement('div');
    headWrap.className = 'table-wrap';
    headWrap.append(headTable);
    treeBox.append(window.Learning.mk('h3', 'minor-title', 'Cabecera LLRP (10 bytes)'), headWrap);
    treeBox.append(window.Learning.mk('h3', 'minor-title', 'Árbol de parámetros de ADD_ROSPEC'));
    renderParam(treeBox, SCHEMA.roSpec, true);

    msgBox.replaceChildren();
    msgBox.append(window.Learning.mk('h3', 'minor-title', 'Mensajes del ciclo de vida'));
    const msgTable = document.createElement('table');
    msgTable.className = 'data';
    const thead = document.createElement('thead');
    const hrow = document.createElement('tr');
    ['Tipo', 'Mensaje', 'Dirección'].forEach((t) => hrow.append(window.Learning.mk('th', null, t)));
    thead.append(hrow);
    const msgBody = document.createElement('tbody');
    SCHEMA.messages.forEach(([type, name, dir]) => {
      const tr = document.createElement('tr');
      tr.append(window.Learning.mk('td', null, type), window.Learning.mk('td', null, name),
        window.Learning.mk('td', null, dir));
      msgBody.append(tr);
    });
    msgTable.append(thead, msgBody);
    const msgWrap = document.createElement('div');
    msgWrap.className = 'table-wrap';
    msgWrap.append(msgTable);
    msgBox.append(msgWrap);

    tvBox.replaceChildren();
    tvBox.append(window.Learning.mk('h3', 'minor-title', 'Campos TV de TagReportData'));
    const tvTable = document.createElement('table');
    tvTable.className = 'data';
    const tvHead = document.createElement('thead');
    const tvRow = document.createElement('tr');
    ['TV', 'Tipo', 'Bytes', 'Significado'].forEach((t) => tvRow.append(window.Learning.mk('th', null, t)));
    tvHead.append(tvRow);
    const tvBody = document.createElement('tbody');
    SCHEMA.tv.forEach(([name, type, bytes, what]) => {
      const tr = document.createElement('tr');
      tr.append(window.Learning.mk('td', null, name), window.Learning.mk('td', null, type),
        window.Learning.mk('td', null, bytes), window.Learning.mk('td', null, what));
      tvBody.append(tr);
    });
    tvTable.append(tvHead, tvBody);
    tvBox.append(tvTable);
  }

  function normalizeFrames(frames) {
    return frames.map((f) => ({
      step: f.step,
      command: f.command || f.messageName,
      type: f.type !== undefined ? f.type : f.messageType,
      expectedState: f.expectedState,
      explanation: f.explanation,
      hex: f.hex,
    }));
  }

  function renderPlanTable(frames) {
    const table = document.getElementById('rospecPlan');
    if (!table) {
      return;
    }
    table.replaceChildren();
    const thead = document.createElement('thead');
    const hrow = document.createElement('tr');
    ['Paso', 'Comando', 'Tipo', 'Estado esperado', 'Bytes (hex)', 'Explicación']
      .forEach((t) => hrow.append(window.Learning.mk('th', null, t)));
    thead.append(hrow);
    const tbody = document.createElement('tbody');
    frames.forEach((frame) => {
      const tr = document.createElement('tr');
      const hexCell = document.createElement('td');
      hexCell.append(window.Learning.mk('code', null, frame.hex));
      tr.append(window.Learning.mk('td', null, frame.step), window.Learning.mk('td', null, frame.command),
        window.Learning.mk('td', null, frame.type), window.Learning.mk('td', null, frame.expectedState),
        hexCell, window.Learning.mk('td', null, frame.explanation));
      tbody.append(tr);
    });
    table.append(thead, tbody);
  }

  let planRequest = 0;

  function renderPlan() {
    const table = document.getElementById('rospecPlan');
    if (!table) {
      return;
    }
    const id = Number(document.getElementById('rospecId')?.value) || 1;
    const local = lifecycle(id);
    renderPlanTable(local);
    const badge = document.getElementById('rospecPlanStatus');
    if (badge) {
      badge.textContent = 'modo estático';
      badge.className = 'badge';
    }
    syncServerPlan(id, ++planRequest);
  }

  async function syncServerPlan(id, request) {
    if (typeof fetch !== 'function' || typeof window === 'undefined' || !window.location) {
      return;
    }
    if (!/^https?:$/.test(window.location.protocol)) {
      return;
    }
    try {
      const response = await fetch(`/api/learning/llrp/rospec?roSpecId=${id}`);
      if (!response.ok || request !== planRequest) {
        return;
      }
      const plan = await response.json();
      const badge = document.getElementById('rospecPlanStatus');
      if (!plan || !Array.isArray(plan.frames) || plan.frames.length !== 7) {
        if (badge) {
          badge.textContent = 'Java API: respuesta inesperada';
          badge.className = 'badge warn';
        }
        return;
      }
      const frames = normalizeFrames(plan.frames);
      const matches = plan.roSpecId === id && frames[1].hex === buildAddRoSpec(id, 2);
      renderPlanTable(frames);
      if (badge) {
        badge.textContent = matches ? 'Java API ✓ 7 frames coinciden' : 'Java API: datos distintos';
        badge.className = `badge ${matches ? 'ok' : 'warn'}`;
      }
    } catch (e) {
      // GitHub Pages o sin backend: se queda el plan estático validado por check-learning.
    }
  }

  function initRoSpec() {
    if (!document.getElementById('rospecStates')) {
      return;
    }
    document.querySelectorAll('[data-rospec-cmd]').forEach((button) => {
      button.addEventListener('click', () => runCommand(button.dataset.rospecCmd));
    });
    document.getElementById('rospecReset').addEventListener('click', () => {
      state = 'NONE';
      logs = [];
      renderStates();
      renderLog();
    });
    document.getElementById('rospecId').addEventListener('input', renderPlan);
    document.getElementById('rospecBuild').addEventListener('click', buildFromInput);
    document.getElementById('rospecAnalyze').addEventListener('click', () => {
      const hex = buildFromInput();
      if (!hex) {
        return;
      }
      window.Learning.showTab('llrp', true);
      if (window.LlrpLab && window.LlrpLab.analyzeHex) {
        window.LlrpLab.analyzeHex(hex);
      }
      document.getElementById('llrpResult').scrollIntoView({ behavior: 'smooth', block: 'center' });
    });
    renderStates();
    renderLog();
    renderSchema();
    renderPlan();
    buildFromInput();
  }

  window.RoSpecLab = {
    buildAddRoSpec, commandFrame, lifecycle, nextState, states: ROSPEC_STATES, schema: SCHEMA,
  };
  if (typeof document !== 'undefined') {
    initRoSpec();
  }
})();
