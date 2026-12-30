'use strict';

// Recorrido interactivo por las etapas Java del proyecto: cada paso apunta a clase y método reales.
(function () {
  const { mk } = window.Learning;
  const STAGES = [
    {
      id: 'campo', title: '1 · Campo RF', file: 'reader/VirtualLlrpReader.java',
      text: 'El lector mantiene un Map de tags virtuales (EPC, TID y USER). En cada tick aplica los eventos del escenario, filtra por prefijo Select y decide con potencia y azar si un tag se “ve”.',
      code: `synchronized List<TagRead> readRound() {
  tick++;
  applyDueEvents();
  for (VirtualTag t : field.values()) {
    if (!epcPrefix.get().isEmpty() && !t.epc().startsWith(epcPrefix.get())) continue;
    TagRead read = sample(t, now); // potencia -> probabilidad + RSSI
    if (read != null) reads.add(read);
  }
  return reads;
}`,
    },
    {
      id: 'llrp', title: '2 · Mensaje LLRP', file: 'llrp/LlrpMessages.java',
      text: 'Cada lectura se empaqueta como un TagReportData (TLV 240) con parámetros TV: EPC-96, ROSpecID, antena, RSSI, primera vez y contador. Después la cabecera de 10 bytes envuelve el cuerpo.',
      code: `body.raw(tlv(P_TAG_REPORT_DATA,
    tv(TV_EPC_96, HEX.parseHex(r.epcHex())),
    tv(TV_ROSPEC_ID, new Bytes().u32(roSpecId).toBytes()),
    tv(TV_ANTENNA_ID, new Bytes().u16(r.antennaId()).toBytes()),
    tv(TV_PEAK_RSSI, new Bytes().u8(r.peakRssi()).toBytes()),
    /* ... */));`,
    },
    {
      id: 'tcp', title: '3 · TCP y parseo', file: 'llrp/Llrp.java · bridge/LlrpClient.java',
      text: 'Antes del inventario, LlrpClient negocia LLRP 2.0 con GET_SUPPORTED_VERSION y SET_PROTOCOL_VERSION (Ver=2) y fija Ver=3. Llrp.read valida la versión según el mensaje (1 inicial, 2 negociación, 3 LLRP 2.0) y la longitud (entre 10 B y 1 MB) antes de reservar memoria.',
      code: `public static Message read(DataInputStream in) throws IOException {
  int first = in.readUnsignedShort();
  int version = (first >> 10) & 0x7;
  if (!isSupportedVersion(version))
    throw new IOException("Unsupported LLRP version " + version);
  long len = in.readInt() & 0xFFFFFFFFL;
  if (len < HEADER_LEN || len > MAX_MESSAGE_LEN) throw new IOException("Invalid length");
  int id = in.readInt();
  byte[] body = new byte[(int) len - HEADER_LEN];
  in.readFully(body);
  return new Message(version, first & 0x3FF, id, body);
}`,
    },
    {
      id: 'epc', title: '4 · EPC → URI GS1', file: 'bridge/MqttGateway.java → epc/Sgtin96.java',
      text: 'Antes de publicar, el gateway intenta convertir cada EPC a URI GS1. Si no es SGTIN-96, deja uri como null en lugar de romper el lote: el bus sigue siendo tolerante.',
      code: `private static Map<String, Object> toJson(TagRead r) {
  var m = new LinkedHashMap<String, Object>();
  m.put("epc", r.epcHex());
  try {
    m.put("uri", Sgtin96.fromHex(r.epcHex()).tagUri());
  } catch (IllegalArgumentException _) {
    m.put("uri", null); // EPC propietario, no SGTIN-96
  }
  /* ... */
  return m;
}`,
    },
    {
      id: 'mqtt', title: '5 · Publicar en MQTT', file: 'bridge/MqttGateway.java',
      text: 'El gateway es un cliente MQTT 5 más: registra LWT retained, se suscribe con noLocal y publica el lote en {root}/{reader}/reads con QoS 0, contentType JSON y userProperties.',
      code: `@Override
public void onReads(List<TagRead> reads) {
  var msg = new LinkedHashMap<String, Object>();
  msg.put("readerId", readerId);
  msg.put("timestamp", Instant.now().toString());
  msg.put("count", reads.size());
  msg.put("reads", reads.stream().map(MqttGateway::toJson).toList());
  publish(base + "/reads", write(msg), 0, false);
}`,
    },
    {
      id: 'panel', title: '6 · Panel y aprendizaje', file: 'static/app.js · learning/LearningController.java',
      text: 'El navegador recibe los lotes por WebSocket, los pinta en la tabla y permite inspeccionar un EPC llamando a la API Java. El panel no tiene API de negocio: lee y escribe en MQTT como cualquier cliente.',
      code: `@GetMapping("/epc/{hex}")
public EpcLearningService.EpcExplanation epc(@PathVariable String hex) {
  return epc.explain(hex);
}
// En app.js: el mismo contrato MQTT que usaría mosquitto_sub`,
    },
  ];

  function renderStage(stage) {
    const box = document.getElementById('javaStage');
    if (!box) {
      return;
    }
    box.replaceChildren();
    const title = mk('h3', null, stage.title);
    const file = mk('div', 'file-ref', stage.file);
    const text = mk('p', null, stage.text);
    const pre = mk('pre');
    const code = mk('code', null, stage.code);
    pre.append(code);
    box.append(title, file, text, pre);
  }

  function initJava() {
    const bar = document.getElementById('javaPipeline');
    if (!bar) {
      return;
    }
    const buttons = STAGES.map((stage, index) => {
      const button = mk('button', null, stage.title);
      button.type = 'button';
      button.setAttribute('role', 'tab');
      button.setAttribute('aria-selected', String(index === 0));
      button.addEventListener('click', () => {
        buttons.forEach((other) => other.setAttribute('aria-selected', 'false'));
        button.setAttribute('aria-selected', 'true');
        renderStage(stage);
      });
      bar.append(button);
      return button;
    });
    renderStage(STAGES[0]);
  }

  window.JavaLab = { stages: STAGES.map((s) => s.id) };
  if (typeof document !== 'undefined') {
    initJava();
  }
})();
