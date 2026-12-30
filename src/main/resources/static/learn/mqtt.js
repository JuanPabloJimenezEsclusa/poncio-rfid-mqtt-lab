'use strict';

// Mini broker MQTT 5 para la ruta interactiva: wildcards, QoS, retained, noLocal y LWT.
(function () {
  const { mk } = window.Learning;
  let retained = new Map();
  let subscriptions = [];
  let logLines = [];

  function topicMatches(filter, topic) {
    if (!filter || !topic) {
      return false;
    }
    const f = filter.split('/');
    const t = topic.split('/');
    if (t[0].startsWith('$') && (f[0] === '#' || f[0] === '+')) {
      return false;
    }
    for (let i = 0; i < f.length; i++) {
      if (f[i] === '#') {
        return i === f.length - 1;
      }
      if (i >= t.length) {
        return false;
      }
      if (f[i] !== '+' && f[i] !== t[i]) {
        return false;
      }
    }
    return f.length === t.length;
  }

  function timestamp() {
    return new Date().toLocaleTimeString('es-ES', { hour12: false });
  }

  function addLog(kind, text, cssClass) {
    logLines.unshift({ kind, text, css: cssClass || '' });
    if (logLines.length > 80) {
      logLines.pop();
    }
    renderLog();
  }

  function payloadPreview(payload) {
    const compact = String(payload).replace(/\s+/g, ' ');
    return compact.length > 150 ? `${compact.slice(0, 150)}…` : compact;
  }

  function qosNote(qos, publisherClient, subscriber) {
    const effective = Math.min(Number(qos), Number(subscriber.qos));
    const notes = [`entrega QoS ${effective}`];
    if (effective === 0) {
      notes.push('puede perderse si el consumidor no sigue el ritmo');
    } else if (effective === 1) {
      notes.push('PUBACK y posibles duplicados');
    } else {
      notes.push('intercambio PUBREC/PUBREL/PUBCOMP');
    }
    if (publisherClient === subscriber.client) {
      notes.push(subscriber.noLocal ? 'noLocal: no se entrega a sí mismo' : 'se oye a sí mismo');
    }
    return notes.join(' · ');
  }

  function deliver(topic, payload, qos, publisherClient, retain, props) {
    const targets = subscriptions.filter((sub) => topicMatches(sub.filter, topic));
    if (retain) {
      retained.set(topic, { payload, qos, publisher: publisherClient });
      addLog('retained', `El broker guarda ${topic} como mensaje retenido`, 'retained');
    }
    if (!targets.length) {
      addLog('broker', `Sin suscriptores para ${topic} (el mensaje se descarta)`, 'warn');
      return [];
    }
    const delivered = [];
    targets.forEach((sub) => {
      if (sub.noLocal && sub.client === publisherClient) {
        addLog('noLocal', `${sub.client} no recibe ${topic}: es el mismo cliente`, 'warn');
        return;
      }
      sub.delivered += 1;
      delivered.push(sub);
      const extra = props && props.responseTopic
        ? ` · responseTopic=${props.responseTopic}`
        : '';
      const corr = props && props.correlationData
        ? ` · correlationData=${props.correlationData}`
        : '';
      addLog('delivery', `${sub.client} ← ${topic} (${qosNote(qos, publisherClient, sub)}${extra}${corr})`);
    });
    return delivered;
  }

  function publish(raw) {
    const topic = (raw.topic || '').trim();
    const payload = raw.payload === undefined ? '' : String(raw.payload);
    const qos = Number(raw.qos !== undefined ? raw.qos : 1);
    const publisherClient = raw.publisher || 'Panel';
    const retain = !!raw.retain;
    if (!topic) {
      addLog('error', 'El topic no puede estar vacío', 'warn');
      return [];
    }
    addLog('publish', `${publisherClient} PUBLISH ${topic} · QoS ${qos}${retain ? ' · retained' : ''} · ${payloadPreview(payload)}`);
    const delivered = deliver(topic, payload, qos, publisherClient, retain, raw.props || {});
    renderSubscriptions();
    renderRetained();
    return delivered;
  }

  function subscribe({ client, filter, qos, noLocal }) {
    const subscriber = {
      client: (client || 'cliente').trim(),
      filter: (filter || '').trim(),
      qos: Number(qos !== undefined ? qos : 1),
      noLocal: !!noLocal,
      delivered: 0,
    };
    if (!subscriber.filter) {
      addLog('error', 'El filtro de suscripción no puede estar vacío', 'warn');
      return;
    }
    subscriptions.push(subscriber);
    addLog('subscribe', `${subscriber.client} SUBSCRIBE ${subscriber.filter} · QoS ${subscriber.qos}${subscriber.noLocal ? ' · noLocal' : ''}`);
    let ret = 0;
    retained.forEach((message, topic) => {
      if (topicMatches(subscriber.filter, topic)) {
        subscriber.delivered += 1;
        ret += 1;
        addLog('retained', `${subscriber.client} recibe retenido ${topic} → ${payloadPreview(message.payload)}`, 'retained');
      }
    });
    if (ret === 0) {
      addLog('broker', `No hay mensajes retenidos que casen con ${subscriber.filter}`);
    }
    renderSubscriptions();
    renderRetained();
  }

  function renderRetained() {
    const box = document.getElementById('mqttRetained');
    if (!box) {
      return;
    }
    box.replaceChildren();
    if (!retained.size) {
      box.append(mk('div', 'muted small', 'No hay mensajes retenidos todavía.'));
      return;
    }
    retained.forEach((message, topic) => {
      const item = mk('div', 'retained-item');
      item.append(mk('span', 'tag-pill', 'retained'), mk('code', null, topic));
      item.append(mk('div', 'payload', payloadPreview(message.payload)));
      box.append(item);
    });
  }

  function renderSubscriptions() {
    const box = document.getElementById('mqttSubs');
    if (!box) {
      return;
    }
    box.replaceChildren();
    if (!subscriptions.length) {
      box.append(mk('div', 'muted small', 'Sin suscripciones. Añade una arriba.'));
      return;
    }
    subscriptions.forEach((sub, index) => {
      const item = mk('div', 'sub-item');
      item.append(mk('b', null, sub.client), mk('code', null, sub.filter),
        mk('span', 'tag-pill', `QoS ${sub.qos}${sub.noLocal ? ' · noLocal' : ''}`),
        mk('span', 'muted small', `${sub.delivered} recibidos`));
      const remove = mk('button', 'btn btn-sm btn-quiet remove', '×');
      remove.type = 'button';
      remove.title = `Quitar suscripción de ${sub.client}`;
      remove.setAttribute('aria-label', `Quitar suscripción de ${sub.client} a ${sub.filter}`);
      remove.addEventListener('click', () => {
        subscriptions.splice(index, 1);
        addLog('subscribe', `${sub.client} UNSUBSCRIBE ${sub.filter}`);
        renderSubscriptions();
      });
      item.append(remove);
      box.append(item);
    });
  }

  function renderLog() {
    const box = document.getElementById('mqttLog');
    if (!box) {
      return;
    }
    box.replaceChildren();
    if (!logLines.length) {
      box.append(mk('div', 'log-empty', 'Publica o suscribe un cliente para ver la traza del broker.'));
      return;
    }
    logLines.forEach((line) => {
      const row = mk('div', `log-line ${line.css}`);
      const text = mk('span', 'text');
      text.textContent = line.text;
      row.append(mk('time', null, timestamp()), mk('span', 'kind', line.kind), text);
      box.append(row);
    });
  }

  function seedLab() {
    retained = new Map();
    subscriptions = [];
    logLines = [];
    renderSubscriptions();
    renderRetained();
    renderLog();
    subscribe({ client: 'Panel', filter: 'rfid/reader-01/#', qos: 1, noLocal: false });
    subscribe({ client: 'Telegraf', filter: 'rfid/+/reads', qos: 1, noLocal: false });
    subscribe({ client: 'Bridge', filter: 'rfid/reader-01/cmd', qos: 1, noLocal: true });
    publish({
      publisher: 'Bridge', topic: 'rfid/reader-01/status', qos: 1, retain: true,
      payload: '{"readerId":"reader-01","state":"CONNECTED","detail":"ready"}',
    });
    publish({
      publisher: 'Bridge', topic: 'rfid/reader-01/field', qos: 1, retain: true,
      payload: '{"tagsInField":20}',
    });
    publish({
      publisher: 'Bridge', topic: 'rfid/reader-01/config', qos: 1, retain: true,
      payload: '{"antennas":[{"id":1,"powerDbm":27}],"filter":"","readTid":false,"readUser":false}',
    });
    addLog('broker', 'Arranque cargado: 3 topics retenidos y 3 clientes suscritos');
  }

  function lwt() {
    publish({
      publisher: 'Bridge', topic: 'rfid/reader-01/status', qos: 1, retain: true,
      payload: `{"readerId":"reader-01","state":"OFFLINE","detail":"bridge lost","timestamp":"${new Date().toISOString()}"}`,
    });
    addLog('broker', 'LWT: el broker publicó el testamento de Bridge porque desapareció sin DISCONNECT', 'warn');
  }

  function resetSim() {
    retained = new Map();
    subscriptions = [];
    logLines = [];
    renderSubscriptions();
    renderRetained();
    renderLog();
    addLog('broker', 'Simulador reiniciado');
  }

  function initMqtt() {
    if (!document.getElementById('mqttPublish')) {
      return;
    }
    document.getElementById('mqttPublish').addEventListener('click', () => publish({
      topic: document.getElementById('mqttTopic').value,
      payload: document.getElementById('mqttPayload').value,
      qos: document.getElementById('mqttQos').value,
      retain: document.getElementById('mqttRetain').checked,
      publisher: document.getElementById('mqttPublisher').value,
      props: {
        responseTopic: document.getElementById('mqttResponse').value.trim() || undefined,
        correlationData: document.getElementById('mqttCorrelation').value.trim() || undefined,
      },
    }));
    document.getElementById('mqttSubscribe').addEventListener('click', () => subscribe({
      client: document.getElementById('subClient').value,
      filter: document.getElementById('subFilter').value,
      qos: document.getElementById('subQos').value,
      noLocal: document.getElementById('subNoLocal').checked,
    }));
    document.getElementById('mqttSeed').addEventListener('click', seedLab);
    document.getElementById('mqttLwt').addEventListener('click', lwt);
    document.getElementById('mqttReset').addEventListener('click', resetSim);
    document.getElementById('mqttClearLog').addEventListener('click', () => {
      logLines = [];
      renderLog();
    });
    seedLab();
  }

  window.MqttLab = { topicMatches };
  if (typeof document !== 'undefined') {
    initMqtt();
  }
})();
