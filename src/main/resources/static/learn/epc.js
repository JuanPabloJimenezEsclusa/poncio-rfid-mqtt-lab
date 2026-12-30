'use strict';

// Réplica didáctica de Sgtin96.java: mismos bits, mismas validaciones, mismos ejemplos.
(function () {
  const { mk } = window.Learning;
  const HEADER = 0x30;
  // partition -> [company bits, company digits]
  const PARTITIONS = [[40, 12], [37, 11], [34, 10], [30, 9], [27, 8], [24, 7], [20, 6]];
  const BITS = 1n << 38n;

  function fail(message) {
    return { ok: false, error: message };
  }

  function pad(value, digits) {
    return String(value).padStart(digits, '0');
  }

  function decodeEpc(rawHex) {
    const hex = String(rawHex || '').replace(/[\s:]/g, '').toUpperCase();
    if (!/^[0-9A-F]{24}$/.test(hex)) {
      return fail('Un EPC tiene exactamente 24 dígitos hexadecimales (96 bits).');
    }
    const value = BigInt(`0x${hex}`);
    const header = Number(value >> 88n);
    const filter = Number((value >> 85n) & 7n);
    const partition = Number((value >> 82n) & 7n);
    if (header !== HEADER) {
      return fail(`Este EPC tiene cabecera 0x${header.toString(16).toUpperCase().padStart(2, '0')}; no es un SGTIN-96 (cabecera 0x30).`);
    }
    if (partition > 6) {
      return fail(`Partición inválida: ${partition}. SGTIN-96 solo define las particiones 0..6.`);
    }
    const [cBits, cDigits] = PARTITIONS[partition];
    const itemBits = 44 - cBits;
    const company = Number((value >> BigInt(82 - cBits)) & ((1n << BigInt(cBits)) - 1n));
    const item = Number((value >> 38n) & ((1n << BigInt(itemBits)) - 1n));
    const serial = Number(value & (BITS - 1n));
    const binary = value.toString(2).padStart(96, '0');
    const uri = `urn:epc:tag:sgtin-96:${filter}.${pad(company, cDigits)}.${pad(item, 13 - cDigits)}.${serial}`;
    const itemStart = 14 + cBits;
    const segments = [
      ['Header', 0, 8, '0x30', 'Cabecera GS1 que identifica un SGTIN-96'],
      ['Filter', 8, 11, String(filter), 'Filtro logístico: 0..7 según el tipo de unidad'],
      ['Partition', 11, 14, String(partition), 'Reparte los 44 bits entre prefijo y referencia'],
      ['Company prefix', 14, itemStart, String(company), `${cBits} bits · ${cDigits} dígitos`],
      ['Item reference', itemStart, 58, String(item), `${itemBits} bits`],
      ['Serial', 58, 96, String(serial), '38 bits: identifica una unidad concreta'],
    ].map(([name, startBit, endBit, valueText, description]) => ({
      name,
      startBit,
      endBit,
      binary: binary.slice(startBit, endBit),
      value: valueText,
      description,
    }));
    return {
      ok: true, hex, header, filter, partition, companyPrefix: company, itemReference: item,
      serial, companyPrefixBits: cBits, companyPrefixDigits: cDigits, tagUri: uri, binary, segments,
    };
  }

  function encodeEpc(filter, partition, company, item, serial) {
    if (!Number.isInteger(filter) || filter < 0 || filter > 7) {
      return fail('Filter debe ser un entero entre 0 y 7.');
    }
    if (!Number.isInteger(partition) || partition < 0 || partition > 6) {
      return fail('Partition debe ser un entero entre 0 y 6.');
    }
    if (![company, item, serial].every(Number.isSafeInteger)) {
      return fail('Company prefix, item y serial deben ser enteros.');
    }
    const [cBits] = PARTITIONS[partition];
    const itemBits = 44 - cBits;
    if (company < 0 || company >= 2 ** cBits) {
      return fail(`Company prefix no cabe en ${cBits} bits (máximo ${2 ** cBits - 1}).`);
    }
    if (item < 0 || !(BigInt(item) < (1n << BigInt(itemBits)))) {
      return fail(`Item reference no cabe en ${itemBits} bits.`);
    }
    if (serial < 0 || !(BigInt(serial) < BITS)) {
      return fail('Serial no cabe en 38 bits (máximo 274 877 906 943).');
    }
    let value = BigInt(HEADER);
    value = (value << 3n) | BigInt(filter);
    value = (value << 3n) | BigInt(partition);
    value = (value << BigInt(cBits)) | BigInt(company);
    value = (value << BigInt(itemBits)) | BigInt(item);
    value = (value << 38n) | BigInt(serial);
    const hex = value.toString(16).toUpperCase().padStart(24, '0');
    return { ok: true, hex, ...decodeEpc(hex) };
  }

  function renderDecoded(container, data) {
    container.replaceChildren();
    if (!data.ok) {
      container.append(mk('div', 'error-box', data.error));
      return;
    }
    const head = mk('div', 'result-head');
    head.append(mk('span', 'badge ok', 'SGTIN-96 válido'), mk('code', null, data.hex));
    container.append(head);

    const bits = mk('div', 'bits-map');
    bits.setAttribute('aria-label', 'Mapa de bits del EPC');
    data.segments.forEach((segment, index) => {
      const span = mk('span', `seg-${index}`, segment.name);
      span.style.flexGrow = String(segment.endBit - segment.startBit);
      span.title = `${segment.name}: bits ${segment.startBit}..${segment.endBit - 1} = ${segment.value}`;
      bits.append(span);
    });
    container.append(bits);

    const uri = mk('p', 'result-uri');
    uri.append(document.createTextNode('URI GS1 legible: '), mk('code', null, data.tagUri));
    container.append(uri);

    const grid = mk('div', 'field-grid');
    [
      ['Filter', data.filter],
      ['Partition', `${data.partition} (${data.companyPrefixDigits} dígitos de prefijo)`],
      ['Prefijo empresa', data.companyPrefix],
      ['Item reference', data.itemReference],
      ['Serial', data.serial],
      ['Binario (96 bits)', data.binary],
    ].forEach(([label, value]) => {
      const cell = mk('div', 'field-cell');
      cell.append(mk('span', null, label), mk('b', null, value));
      grid.append(cell);
    });
    container.append(grid);

    const wrap = mk('div', 'table-wrap');
    const table = mk('table', 'data');
    const thead = document.createElement('thead');
    const hrow = document.createElement('tr');
    ['Campo', 'Bits', 'Binario', 'Valor', 'Qué explica'].forEach((text) => hrow.append(mk('th', null, text)));
    thead.append(hrow);
    const tbody = document.createElement('tbody');
    data.segments.forEach((segment) => {
      const tr = document.createElement('tr');
      const range = mk('td');
      range.append(mk('code', null, `${segment.startBit}–${segment.endBit - 1}`));
      const bin = mk('td');
      bin.append(mk('code', null, segment.binary));
      tr.append(mk('td', null, segment.name), range, bin, mk('td', null, segment.value), mk('td', null, segment.description));
      tbody.append(tr);
    });
    table.append(thead, tbody);
    wrap.append(table);
    container.append(wrap);
  }

  function decodeFromInput() {
    renderDecoded(document.getElementById('epcResult'), decodeEpc(document.getElementById('epcHex').value));
  }

  function updatePartitionHint() {
    const partition = Number(document.getElementById('epcPartition').value);
    const [cBits, cDigits] = PARTITIONS[partition];
    const itemBits = 44 - cBits;
    document.getElementById('epcEncodeHint').textContent =
      `prefijo: ${cBits} bits (${cDigits} dígitos) · item: ${itemBits} bits`;
  }

  function encodeFromInputs() {
    const result = encodeEpc(
      Number(document.getElementById('epcFilter').value),
      Number(document.getElementById('epcPartition').value),
      Number(document.getElementById('epcCompany').value),
      Number(document.getElementById('epcItem').value),
      Number(document.getElementById('epcSerial').value));
    const box = document.getElementById('epcEncodeResult');
    if (!result.ok) {
      box.replaceChildren(mk('div', 'error-box', result.error));
      return;
    }
    box.replaceChildren();
    const head = mk('div', 'result-head');
    head.append(mk('span', 'badge ok', 'Generado'), mk('code', null, result.hex));
    const uri = mk('p', 'result-uri');
    uri.append(document.createTextNode('URI: '), mk('code', null, result.tagUri));
    const copy = mk('button', 'btn btn-sm', 'Usar en el desglose');
    copy.type = 'button';
    copy.addEventListener('click', () => {
      document.getElementById('epcHex').value = result.hex;
      decodeFromInput();
      document.getElementById('view-epc').scrollIntoView({ behavior: 'smooth', block: 'start' });
    });
    box.append(head, uri, copy);
  }

  function initEpc() {
    document.getElementById('epcDecode').addEventListener('click', decodeFromInput);
    document.getElementById('epcHex').addEventListener('keydown', (event) => {
      if (event.key === 'Enter') {
        decodeFromInput();
      }
    });
    document.getElementById('epcExample').addEventListener('click', () => {
      document.getElementById('epcHex').value = '3074257BF7194E4000001A85';
      decodeFromInput();
    });
    document.getElementById('epcNotSgtin').addEventListener('click', () => {
      document.getElementById('epcHex').value = 'E2801160600002054CC7A1B1';
      decodeFromInput();
    });
    document.getElementById('epcEncode').addEventListener('click', encodeFromInputs);
    document.getElementById('epcPartition').addEventListener('change', updatePartitionHint);
    updatePartitionHint();
    decodeFromInput();
    encodeFromInputs();
  }

  window.EpcLab = { decodeEpc, encodeEpc };
  if (typeof document !== 'undefined') {
    initEpc();
  }
})();
