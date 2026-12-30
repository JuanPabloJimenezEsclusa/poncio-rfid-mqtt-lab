'use strict';

// Réplica didáctica de LlrpLearningService.java: cabecera de 10 bytes y árbol TLV/TV.
(function () {
  const { mk } = window.Learning;
  const HEADER_LEN = 10;
  const MESSAGE_NAMES = {
    3: 'SET_READER_CONFIG', 4: 'CLOSE_CONNECTION_RESPONSE', 13: 'SET_READER_CONFIG_RESPONSE',
    14: 'CLOSE_CONNECTION', 20: 'ADD_ROSPEC', 21: 'DELETE_ROSPEC',
    22: 'START_ROSPEC', 23: 'STOP_ROSPEC', 24: 'ENABLE_ROSPEC', 25: 'DISABLE_ROSPEC', 30: 'ADD_ROSPEC_RESPONSE',
    31: 'DELETE_ROSPEC_RESPONSE', 32: 'START_ROSPEC_RESPONSE', 33: 'STOP_ROSPEC_RESPONSE',
    34: 'ENABLE_ROSPEC_RESPONSE', 35: 'DISABLE_ROSPEC_RESPONSE', 46: 'GET_SUPPORTED_VERSION',
    47: 'SET_PROTOCOL_VERSION', 56: 'GET_SUPPORTED_VERSION_RESPONSE',
    57: 'SET_PROTOCOL_VERSION_RESPONSE', 61: 'RO_ACCESS_REPORT', 62: 'KEEPALIVE',
    63: 'READER_EVENT_NOTIFICATION', 72: 'KEEPALIVE_ACK', 100: 'ERROR_MESSAGE',
  };
  const PARAM_NAMES = {
    128: 'UTCTimestamp', 177: 'ROSpec', 178: 'ROBoundarySpec', 179: 'ROSpecStartTrigger',
    182: 'ROSpecStopTrigger', 183: 'AISpec', 184: 'AISpecStopTrigger',
    186: 'InventoryParameterSpec', 222: 'AntennaConfiguration', 224: 'RFTransmitter',
    237: 'ROReportSpec', 238: 'TagReportContentSelector', 240: 'TagReportData',
    241: 'EPCData', 246: 'ReaderEventNotificationData', 256: 'ConnectionAttemptEvent',
    287: 'LLRPStatus', 330: 'C1G2InventoryCommand', 331: 'C1G2Filter',
    332: 'C1G2TagInventoryMask', 334: 'C1G2TagInventoryStateUnawareFilterAction',
  };
  const CONTAINERS = new Set([177, 178, 183, 186, 222, 237, 240, 246, 330, 331]);
  const ROSPEC_COMMANDS = new Set([21, 22, 23, 24, 25]);
  const TV_LENGTHS = { 1: 2, 2: 8, 6: 1, 8: 2, 9: 4, 13: 12 };
  const TV_NAMES = {
    1: 'AntennaID', 2: 'FirstSeenTimestampUTC', 6: 'PeakRSSI', 8: 'TagSeenCount',
    9: 'ROSpecID', 13: 'EPC-96',
  };

  function versionValidForMessage(version, type) {
    if (type === 47 || type === 57) {
      return version === 2;
    }
    if (type === 46 || type === 56) {
      return version === 2 || version === 3;
    }
    return version === 1 || version === 3;
  }

  const hexOf = (bytes) => Array.from(bytes, (b) => (b & 0xFF).toString(16).toUpperCase().padStart(2, '0')).join('');
  const u16 = (data, p) => ((data[p] & 0xFF) << 8) | (data[p + 1] & 0xFF);
  const u32 = (data, p) => ((data[p] & 0xFF) * 0x1000000) + ((data[p + 1] & 0xFF) << 16)
    + ((data[p + 2] & 0xFF) << 8) + (data[p + 3] & 0xFF);
  const u64 = (data, p) => BigInt(u32(data, p)) * 0x100000000n + BigInt(u32(data, p + 4));
  const bytesFrom = (hex) => {
    const out = [];
    for (let i = 0; i < hex.length; i += 2) {
      out.push(parseInt(hex.slice(i, i + 2), 16));
    }
    return out;
  };

  function parseLlrp(rawHex) {
    const clean = String(rawHex || '').replace(/[\s:]/g, '');
    if (!/^([0-9a-fA-F]{2})+$/.test(clean)) {
      return { ok: false, error: 'La trama LLRP debe ser hexadecimal y tener un número par de dígitos.' };
    }
    if (clean.length < HEADER_LEN * 2) {
      return { ok: false, error: 'La cabecera LLRP ocupa 10 bytes (20 dígitos hexadecimales).' };
    }
    const data = bytesFrom(clean);
    const first = u16(data, 0);
    const version = (first >> 10) & 7;
    const type = first & 0x3FF;
    const length = u32(data, 2);
    const messageId = u32(data, 6);
    const actualLength = data.length;
    const warnings = [];
    const versionValid = versionValidForMessage(version, type);
    const lengthValid = length === actualLength && length >= HEADER_LEN && length <= (1 << 20);
    if (!versionValid) {
      warnings.push(`Versión LLRP ${version} no válida para ${MESSAGE_NAMES[type] || `tipo ${type}`}; la negociación usa Ver = 2 y LLRP 2.0 usa Ver = 3.`);
    }
    if (!lengthValid) {
      warnings.push(`La longitud declarada (${length}) no coincide con los bytes recibidos (${actualLength}).`);
    }
    const headerBinary = (BigInt(first) << 64n) | (BigInt(u32(data, 2)) << 32n) | BigInt(u32(data, 6));
    const headerBits = headerBinary.toString(2).padStart(80, '0');
    const header = [
      ['Reservado', 0, 3, String(parseInt(headerBits.slice(0, 3), 2)), 'Debe viajar a cero'],
      ['Versión', 3, 6, String(version), 'Versión del protocolo; 3 = LLRP 2.0, 2 = negociación, 1 = sesión inicial'],
      ['Tipo', 6, 16, String(type), MESSAGE_NAMES[type] || `Desconocido-${type}`],
      ['Longitud', 16, 48, String(length), 'Bytes totales, cabecera incluida'],
      ['Message ID', 48, 80, String(messageId), 'Casa cada petición con su respuesta'],
    ].map(([name, startBit, endBit, value, description]) => ({
      name, startBit, endBit, binary: headerBits.slice(startBit, endBit), value, description,
    }));
    const body = data.slice(HEADER_LEN);
    let parameters;
    if (type === 3 && body.length) {
      parameters = [{
        kind: 'U8', type: 0, name: 'ResetToFactoryDefault', offset: 0, length: 1,
        valueHex: hexOf(body.slice(0, 1)), summary: String((body[0] & 0x80) !== 0), children: [],
      }, ...parseMixed(body, 1, body.length, 0, warnings)];
    } else if (type === 47 && body.length) {
      parameters = [{
        kind: 'U8', type: 0, name: 'ProtocolVersion', offset: 0, length: 1,
        valueHex: hexOf(body.slice(0, 1)), summary: String(body[0] & 0xFF), children: [],
      }];
    } else if (type === 56 && body.length >= 2) {
      parameters = [
        {
          kind: 'U8', type: 0, name: 'CurrentVersion', offset: 0, length: 1,
          valueHex: hexOf(body.slice(0, 1)), summary: String(body[0] & 0xFF), children: [],
        },
        {
          kind: 'U8', type: 0, name: 'SupportedVersion', offset: 1, length: 1,
          valueHex: hexOf(body.slice(1, 2)), summary: String(body[1] & 0xFF), children: [],
        },
        ...parseMixed(body, 2, body.length, 0, warnings),
      ];
    } else if (type === 56) {
      warnings.push('GET_SUPPORTED_VERSION_RESPONSE necesita CurrentVersion y SupportedVersion.');
      parameters = [];
    } else {
      parameters = ROSPEC_COMMANDS.has(type) && body.length
        ? (body.length >= 4 ? [{
          kind: 'U32', type: 0, name: 'ROSpecID', offset: 0, length: 4,
          valueHex: hexOf(body.slice(0, 4)), summary: String(u32(body, 0)), children: [],
        }] : [])
        : parseMixed(body, 0, body.length, 0, warnings);
    }
    if (ROSPEC_COMMANDS.has(type) && body.length < 4) {
      warnings.push('El cuerpo de este mensaje debería contener un ROSpecID de 4 bytes.');
    }
    return {
      ok: true, hex: hexOf(data), version, messageType: type,
      messageName: MESSAGE_NAMES[type] || `DESCONOCIDO-${type}`, messageId, length,
      actualLength, lengthValid, versionValid, header, warnings, parameters,
    };
  }

  function parseMixed(data, from, to, depth, warnings) {
    const out = [];
    let p = from;
    while (p < to) {
      if ((data[p] & 0x80) !== 0) {
        const tvType = data[p] & 0x7F;
        const valueLen = TV_LENGTHS[tvType];
        if (!valueLen || p + 1 + valueLen > to) {
          warnings.push(`Parámetro TV desconocido o truncado en el offset ${p}.`);
          break;
        }
        const value = data.slice(p + 1, p + 1 + valueLen);
        out.push({
          kind: 'TV', type: tvType, name: TV_NAMES[tvType] || `TV-${tvType}`, offset: p,
          length: 1 + valueLen, valueHex: hexOf(value), summary: summarizeTv(tvType, value), children: [],
        });
        p += 1 + valueLen;
      } else {
        if (p + 4 > to) {
          warnings.push(`Cabecera TLV truncada en el offset ${p}.`);
          break;
        }
        const type = u16(data, p) & 0x3FF;
        const len = u16(data, p + 2);
        if (len < 4 || p + len > to) {
          warnings.push(`Parámetro TLV con longitud inválida en el offset ${p}.`);
          break;
        }
        const value = data.slice(p + 4, p + len);
        let children = [];
        if (CONTAINERS.has(type) && depth < 6) {
          children = containerChildren(type, value, depth, warnings);
        }
        out.push({
          kind: 'TLV', type, name: PARAM_NAMES[type] || `TLV-${type}`, offset: p, length: len,
          valueHex: hexOf(value), summary: summarizeTlv(type, value), children,
        });
        p += len;
      }
    }
    return out;
  }

  function containerChildren(type, value, depth, warnings) {
    let start = 0;
    if (type === 177) {
      start = 6;
    } else if (type === 183) {
      start = value.length >= 2 ? 2 + 2 * u16(value, 0) : value.length;
    } else if (type === 186) {
      start = 3;
    } else if (type === 222) {
      start = 2;
    } else if (type === 330 || type === 331) {
      start = 1;
    } else if (type === 237) {
      start = 3;
    }
    if (start >= value.length) {
      return [];
    }
    return parseMixed(value, start, value.length, depth + 1, warnings);
  }

  function summarizeTv(type, value) {
    if (type === 13) {
      return `EPC = ${hexOf(value)}`;
    }
    if (type === 1) {
      return `Antena = ${u16(value, 0)}`;
    }
    if (type === 6) {
      return `RSSI = ${(value[0] << 24) >> 24} dBm`;
    }
    if (type === 2) {
      return `Primera vez (µs UTC) = ${u64(value, 0)}`;
    }
    if (type === 8) {
      return `Veces visto = ${u16(value, 0)}`;
    }
    if (type === 9) {
      return `ROSpecID = ${u32(value, 0)}`;
    }
    return '';
  }

  function summarizeTlv(type, value) {
    if (type === 287 && value.length >= 4) {
      const code = u16(value, 0);
      const textLen = u16(value, 2);
      const text = new TextDecoder().decode(new Uint8Array(value.slice(4, 4 + Math.min(textLen, value.length - 4))));
      return `LLRPStatus = ${code}${text ? ` (${text})` : ''}`;
    }
    if (type === 241 && value.length >= 2) {
      return `Bits EPC = ${u16(value, 0)}`;
    }
    if (type === 177 && value.length >= 4) {
      return `ROSpecID = ${u32(value, 0)}`;
    }
    if (type === 222 && value.length >= 2) {
      return `Antena = ${u16(value, 0)}`;
    }
    if (type === 224 && value.length >= 6) {
      return `TransmitPower = ${u16(value, 4)} · HopTable = ${u16(value, 0)} · Channel = ${u16(value, 2)}`;
    }
    if (type === 332 && value.length >= 5) {
      return `MB = ${(value[0] >> 6) & 3} · Pointer = ${u16(value, 1)} · bits = ${u16(value, 3)} · mask = ${hexOf(value.slice(5))}`;
    }
    if (type === 334 && value.length >= 1) {
      return `Action = ${value[0] & 0xFF}`;
    }
    return '';
  }

  function renderParameters(container, parameters) {
    if (!parameters.length) {
      container.append(mk('p', 'muted compact', 'Sin parámetros en el cuerpo.'));
      return;
    }
    const list = mk('ul', 'param-tree');
    parameters.forEach((param) => {
      const item = mk('li', 'param-item');
      const head = mk('div', 'param-head');
      head.append(mk('span', 'tag-pill', param.kind), mk('b', null, param.name));
      const meta = mk('span', 'param-meta', `tipo ${param.type} · offset ${param.offset} · ${param.length} B · valor ${param.valueHex || '—'}`);
      head.append(meta);
      item.append(head);
      if (param.summary) {
        item.append(mk('div', 'param-summary', param.summary));
      }
      if (param.children && param.children.length) {
        const children = mk('ul');
        renderParameters(children, param.children);
        item.append(children.firstElementChild);
      }
      list.append(item);
    });
    container.append(list);
  }

  function renderLlrp(container, result) {
    container.replaceChildren();
    if (!result.ok) {
      container.append(mk('div', 'error-box', result.error));
      return;
    }
    const head = mk('div', 'result-head');
    head.append(
      mk('span', `badge ${result.versionValid && result.lengthValid ? 'ok' : 'warn'}`, result.messageName),
      mk('span', 'tag-pill', `tipo ${result.messageType} · id ${result.messageId} · ${result.actualLength} bytes`),
    );
    container.append(head);
    result.warnings.forEach((warning) => container.append(mk('div', 'warn-box', warning)));

    const byteWrap = mk('div');
    byteWrap.append(mk('p', 'source-link', 'Bytes en el cable (cabecera azul, cuerpo verde):'));
    const grid = mk('div', 'byte-grid');
    bytesFrom(result.hex).forEach((byte, index) => {
      const cell = mk('span', `byte ${index < HEADER_LEN ? 'head' : 'body'}`);
      cell.append(mk('span', null, byte.toString(16).toUpperCase().padStart(2, '0')), mk('small', null, index));
      cell.title = `Offset ${index}: 0x${byte.toString(16).toUpperCase().padStart(2, '0')} (${byte})`;
      grid.append(cell);
    });
    byteWrap.append(grid);
    container.append(byteWrap);

    const fieldWrap = mk('div', 'table-wrap');
    const table = mk('table', 'data');
    const thead = document.createElement('thead');
    const hrow = document.createElement('tr');
    ['Cabecera', 'Bits', 'Binario', 'Valor', 'Significado'].forEach((text) => hrow.append(mk('th', null, text)));
    thead.append(hrow);
    const tbody = document.createElement('tbody');
    result.header.forEach((field) => {
      const tr = document.createElement('tr');
      const bin = mk('td');
      bin.append(mk('code', null, field.binary));
      tr.append(mk('td', null, field.name), mk('td', null, `${field.startBit}–${field.endBit - 1}`),
        bin, mk('td', null, field.value), mk('td', null, field.description));
      tbody.append(tr);
    });
    table.append(thead, tbody);
    fieldWrap.append(table);
    container.append(fieldWrap);

    const paramsTitle = mk('p', 'source-link', 'Parámetros del cuerpo (TLV/TV en árbol):');
    container.append(paramsTitle);
    const params = mk('div');
    renderParameters(params, result.parameters);
    container.append(params);
  }

  function buildStartRoSpec(messageId, roSpecId) {
    const total = 14;
    const first = (3 << 10) | 22;
    const bytes = [
      (first >> 8) & 0xFF, first & 0xFF,
      (total >>> 24) & 0xFF, (total >>> 16) & 0xFF, (total >>> 8) & 0xFF, total & 0xFF,
      (messageId >>> 24) & 0xFF, (messageId >>> 16) & 0xFF, (messageId >>> 8) & 0xFF, messageId & 0xFF,
      (roSpecId >>> 24) & 0xFF, (roSpecId >>> 16) & 0xFF, (roSpecId >>> 8) & 0xFF, roSpecId & 0xFF,
    ];
    return hexOf(bytes);
  }

  function analyzeCurrent() {
    renderLlrp(document.getElementById('llrpResult'), parseLlrp(document.getElementById('llrpHex').value));
  }

  function analyzeHex(hex) {
    const input = document.getElementById('llrpHex');
    if (input) {
      input.value = hex;
      analyzeCurrent();
    }
  }

  const SAMPLES = {
    supported: '082E0000000A00000001',
    setVersion: '082F0000000B0000000203',
    setReaderConfig: '0C030000001B000000010000DE0010000100E0000A00000000000C',
    start: '0C160000000E0000002A00000001',
    report: '0C3D000000310000000500F000278D3074257BF7194E4000001A85890000000181000386CC8200060A24181E4000880004',
    add: '0C140000004B0000000100B1004100000007000000B2001200B300050000B60009000000000000B700180001000000B80009000000000000BA000700010100ED000D01000000EE00069680',
    addFilter: '0C140000006B0000000100B1006100000007000000B2001200B300050000B60009000000000000B700380001000000B80009000000000000BA002700010100DE00200000014A001A00014B001500014C000B4000000010E280014E00050000ED000D01000000EE00069680',
  };

  function initLlrp() {
    document.querySelectorAll('[data-llrp-sample]').forEach((button) => {
      button.addEventListener('click', () => {
        document.getElementById('llrpHex').value = SAMPLES[button.dataset.llrpSample];
        analyzeCurrent();
      });
    });
    document.getElementById('llrpClear').addEventListener('click', () => {
      document.getElementById('llrpHex').value = '0C160000000E';
      analyzeCurrent();
    });
    document.getElementById('llrpAnalyze').addEventListener('click', analyzeCurrent);
    document.getElementById('llrpBuild').addEventListener('click', () => {
      const messageId = Number(document.getElementById('llrpBuildId').value) >>> 0;
      const roSpecId = Number(document.getElementById('llrpBuildRoSpec').value) >>> 0;
      const hex = buildStartRoSpec(messageId, roSpecId);
      const box = document.getElementById('llrpBuilt');
      box.replaceChildren();
      const head = mk('div', 'result-head');
      head.append(mk('span', 'badge ok', 'START_ROSPEC'), mk('code', null, hex));
      const use = mk('button', 'btn btn-sm', 'Analizar esta trama');
      use.type = 'button';
      use.addEventListener('click', () => {
        document.getElementById('llrpHex').value = hex;
        analyzeCurrent();
        document.getElementById('llrpResult').scrollIntoView({ behavior: 'smooth', block: 'center' });
      });
      box.append(head, use);
    });
    analyzeCurrent();
    document.getElementById('llrpBuild').click();
  }

  window.LlrpLab = { parseLlrp, buildStartRoSpec, analyzeHex };
  if (typeof document !== 'undefined') {
    initLlrp();
  }
})();
