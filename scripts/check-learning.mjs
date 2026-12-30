#!/usr/bin/env node
// Comprobación rápida de la ruta interactiva estática: sintaxis ya validada por node --check,
// aquí se ejecutan los algoritmos puros y se revisan enlaces/activos locales.
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import vm from 'node:vm';
import { fileURLToPath } from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const learning = path.join(root, 'src/main/resources/static/learn');

const sandbox = {
  window: { Learning: { mk: () => null } },
  console,
  setTimeout,
  clearTimeout,
};
vm.createContext(sandbox);
for (const file of ['panel-link.js', 'epc.js', 'llrp.js', 'rospec.js', 'mqtt.js', 'java.js', 'challenges.js']) {
  const code = fs.readFileSync(path.join(learning, file), 'utf8');
  vm.runInContext(code, sandbox, { filename: file });
}

// Panel: usa local solo cuando el puerto 8080 responde; si no, Render.
const { PanelLink } = sandbox.window;
assert.equal(PanelLink.LOCAL_LAB_URL, 'http://localhost:8080/');
assert.equal(PanelLink.RENDER_LAB_URL, 'https://poncio-rfid-mqtt-lab.onrender.com/');
assert.equal(await PanelLink.probeLocal(async () => ({})), true);
assert.equal(await PanelLink.probeLocal(async () => { throw new Error('offline'); }), false);
assert.equal(await PanelLink.probeLocal(() => new Promise(() => {}), 10), false);

// EPC: mismo vector que Sgtin96Test y el estándar GS1.
const { EpcLab } = sandbox.window;
const decoded = EpcLab.decodeEpc('3074257BF7194E4000001A85');
assert.equal(decoded.ok, true);
assert.equal(decoded.tagUri, 'urn:epc:tag:sgtin-96:3.0614141.812345.6789');
assert.equal(decoded.filter, 3);
assert.equal(decoded.partition, 5);
assert.equal(decoded.companyPrefix, 614141);
assert.equal(decoded.itemReference, 812345);
assert.equal(decoded.serial, 6789);
assert.equal(decoded.segments.length, 6);
assert.equal(decoded.binary.length, 96);

const encoded = EpcLab.encodeEpc(3, 5, 614141, 812345, 6789);
assert.equal(encoded.ok, true);
assert.equal(encoded.hex, '3074257BF7194E4000001A85');
for (let partition = 0; partition <= 6; partition++) {
  const built = EpcLab.encodeEpc(1, partition, 1234, 5, 274877906943);
  assert.equal(built.ok, true, `partition ${partition}`);
  assert.deepEqual(EpcLab.decodeEpc(built.hex).tagUri, `urn:epc:tag:sgtin-96:1.${String(1234).padStart([12, 11, 10, 9, 8, 7, 6][partition], '0')}.${String(5).padStart(13 - [12, 11, 10, 9, 8, 7, 6][partition], '0')}.274877906943`);
}
assert.equal(EpcLab.decodeEpc('E2801160600002054CC7A1B1').ok, false);
assert.equal(EpcLab.decodeEpc('1234').ok, false);
assert.equal(EpcLab.encodeEpc(1, 5, 1 << 24, 1, 1).ok, false);

// LLRP: mismas tramas congeladas que LlrpWireFormatTest / LlrpMessages.
const { LlrpLab } = sandbox.window;
const start = LlrpLab.parseLlrp('04160000000E0000002A00000001');
assert.equal(start.ok, true);
assert.equal(start.messageName, 'START_ROSPEC');
assert.equal(start.messageType, 22);
assert.equal(start.messageId, 42);
assert.equal(start.lengthValid, true);
assert.equal(start.parameters[0].summary, '1');
assert.equal(LlrpLab.buildStartRoSpec(42, 1), '04160000000E0000002A00000001');

const report = LlrpLab.parseLlrp('043D000000310000000500F000278D3074257BF7194E4000001A85890000000181000386CC8200060A24181E4000880004');
assert.equal(report.messageName, 'RO_ACCESS_REPORT');
const tvNames = report.parameters[0].children.map((p) => p.name);
for (const name of ['EPC-96', 'ROSpecID', 'AntennaID', 'PeakRSSI', 'FirstSeenTimestampUTC', 'TagSeenCount']) {
  assert.ok(tvNames.includes(name), `TV ${name}`);
}
const add = LlrpLab.parseLlrp('04140000004B0000000100B1004100000007000000B2001200B300050000B60009000000000000B700180001000000B80009000000000000BA000700010100ED000D01000000EE00069680');
assert.match(add.parameters[0].summary, /ROSpecID = 7/);
assert.deepEqual(Array.from(add.parameters[0].children, (p) => p.name), ['ROBoundarySpec', 'AISpec', 'ROReportSpec']);
assert.equal(LlrpLab.parseLlrp('1234').ok, false);
assert.equal(LlrpLab.parseLlrp('04160001000E0000002A00000001').lengthValid, false);

// ROSpec: mismo vector que LlrpWireFormatTest/LearningControllerTest y transiciones legales.
const { RoSpecLab } = sandbox.window;
assert.equal(
  RoSpecLab.buildAddRoSpec(7, 1),
  '04140000004B0000000100B1004100000007000000B2001200B300050000B60009000000000000B700180001000000B80009000000000000BA000700010100ED000D01000000EE00069680');
const addRoSpec = LlrpLab.parseLlrp(RoSpecLab.buildAddRoSpec(7, 1));
assert.equal(addRoSpec.messageName, 'ADD_ROSPEC');
assert.equal(addRoSpec.parameters[0].name, 'ROSpec');
assert.equal(addRoSpec.parameters[0].summary, 'ROSpecID = 7');
assert.deepEqual(Array.from(addRoSpec.parameters[0].children, (p) => p.name),
  ['ROBoundarySpec', 'AISpec', 'ROReportSpec']);

assert.equal(RoSpecLab.nextState('NONE', 'ADD_ROSPEC').state, 'DISABLED');
assert.equal(RoSpecLab.nextState('NONE', 'START_ROSPEC').ok, false);
assert.equal(RoSpecLab.nextState('DISABLED', 'ENABLE_ROSPEC').state, 'INACTIVE');
assert.equal(RoSpecLab.nextState('DISABLED', 'START_ROSPEC').ok, false);
assert.equal(RoSpecLab.nextState('DISABLED', 'DISABLE_ROSPEC').ok, false);
assert.equal(RoSpecLab.nextState('INACTIVE', 'START_ROSPEC').state, 'ACTIVE');
assert.equal(RoSpecLab.nextState('INACTIVE', 'DISABLE_ROSPEC').state, 'DISABLED');
assert.equal(RoSpecLab.nextState('INACTIVE', 'STOP_ROSPEC').ok, false);
assert.equal(RoSpecLab.nextState('ACTIVE', 'STOP_ROSPEC').state, 'INACTIVE');
assert.equal(RoSpecLab.nextState('ACTIVE', 'DISABLE_ROSPEC').ok, false);
assert.equal(RoSpecLab.nextState('DISABLED', 'DELETE_ROSPEC').state, 'NONE');
assert.equal(RoSpecLab.nextState('DISABLED', 'ADD_ROSPEC').ok, false);
const lifecycle = RoSpecLab.lifecycle(7);
assert.deepEqual(Array.from(lifecycle, (f) => f.command),
  ['DELETE_ROSPEC', 'ADD_ROSPEC', 'ENABLE_ROSPEC', 'START_ROSPEC', 'STOP_ROSPEC', 'DISABLE_ROSPEC', 'DELETE_ROSPEC']);
assert.equal(lifecycle[1].hex, RoSpecLab.buildAddRoSpec(7, 2));
assert.equal(RoSpecLab.schema.roSpec.type, 177);
assert.deepEqual(Array.from(RoSpecLab.schema.roSpec.children, (p) => p.type), [178, 183, 237]);

// MQTT: wildcards + y #, exclusión de topics $ del sistema, casos límite.
const { MqttLab } = sandbox.window;
assert.equal(MqttLab.topicMatches('rfid/#', 'rfid/reader-01/reads'), true);
assert.equal(MqttLab.topicMatches('rfid/+/reads', 'rfid/reader-01/reads'), true);
assert.equal(MqttLab.topicMatches('rfid/+/reads', 'rfid/reader-01/status'), false);
assert.equal(MqttLab.topicMatches('rfid/+/reads', 'rfid/a/b/reads'), false);
assert.equal(MqttLab.topicMatches('rfid/#', 'rfid'), true);
assert.equal(MqttLab.topicMatches('#', '$SYS/broker/uptime'), false);
assert.equal(MqttLab.topicMatches('rfid/reader-01/cmd', 'rfid/reader-01/cmd'), true);

// HTML: cada pestaña tiene su vista y los activos locales existen; sin innerHTML dinámico.
const html = fs.readFileSync(path.join(learning, 'index.html'), 'utf8');
const tabs = [...html.matchAll(/data-tab="([^"]+)"/g)].map((m) => m[1]);
const views = [...html.matchAll(/data-view="([^"]+)"/g)].map((m) => m[1]);
assert.deepEqual(tabs, views);
assert.equal([...html.matchAll(/data-panel-access="local"/g)].length, 3);
assert.equal([...html.matchAll(/data-panel-access="render"/g)].length, 3);
assert.ok(!html.includes('data-panel-link'), 'la ruta interactiva no debe conservar el selector antiguo');
assert.ok(/src="theme\.js(?:\?[^"]*)?"/.test(html) && html.includes('data-theme-toggle'), 'la ruta interactiva debe cargar el tema');
for (const match of html.matchAll(/(?:src|href)="([^"#]+)"/g)) {
  const target = match[1];
  if (/^(https?:|mailto:|data:)/.test(target)) {
    continue;
  }
  const resolved = path.resolve(learning, target.split('?')[0]);
  assert.ok(fs.existsSync(resolved), `activo/enlace local inexistente: ${target}`);
}
// Cada lección debe cerrar con fuentes oficiales de alta calidad.
const viewsWithSources = html.split(/<section class="view"/).slice(1);
let sourceBlocks = 0;
for (const section of viewsWithSources) {
  const view = section.match(/data-view="([^"]+)"/)[1];
  if (view === 'home') {
    continue;
  }
  const block = section.match(/<details class="official-sources">([\s\S]*?)<\/details>/);
  assert.ok(block, `la lección ${view} debe incluir fuentes oficiales`);
  sourceBlocks += 1;
  const links = [...block[1].matchAll(/href="([^"]+)"/g)].map((m) => m[1]);
  assert.ok(links.length >= 2, `la lección ${view} debe ofrecer al menos dos fuentes`);
  for (const link of links) {
    const official = /^https:\/\/(www\.gs1\.org|docs\.oasis-open\.org|hivemq\.github\.io|docs\.oracle\.com|docs\.spring\.io)\//.test(link)
      || /^https:\/\/github\.com\/JuanPabloJimenezEsclusa\/poncio-rfid-mqtt-lab\//.test(link);
    assert.ok(official, `fuente no oficial en ${view}: ${link}`);
  }
}
assert.equal(sourceBlocks, 6, 'las seis lecciones deben tener bloque de fuentes');

for (const file of ['panel-link.js', 'learning.js', 'epc.js', 'llrp.js', 'rospec.js', 'mqtt.js', 'java.js', 'challenges.js']) {
  const source = fs.readFileSync(path.join(learning, file), 'utf8');
  assert.ok(!source.includes('innerHTML'), `${file} no debe usar innerHTML`);
}
console.log('Ruta interactiva OK: EPC, LLRP, MQTT, enlaces y activos verificados.');
