# poncio-rfid-mqtt-lab

[![Java 27](https://img.shields.io/badge/Java-27-orange)](https://openjdk.org/projects/jdk/27/)
[![CI](https://github.com/JuanPabloJimenezEsclusa/poncio-rfid-mqtt-lab/actions/workflows/ci.yml/badge.svg?branch=develop)](https://github.com/JuanPabloJimenezEsclusa/poncio-rfid-mqtt-lab/actions/workflows/ci.yml)
[![Pages](https://img.shields.io/badge/Docs-GitHub%20Pages-blue.svg)](https://juanpablojimenezesclusa.github.io/poncio-rfid-mqtt-lab/)
[![License: GPL-3.0-only](https://img.shields.io/badge/license-GPL--3.0--only-blue)](LICENSE)

Laboratorio docente de **RFID** y **MQTT** con **Java** como lenguaje vinculante. Incluye:

- lectores RFID **emulados** que hablan LLRP 1.0.1 de verdad por TCP;
- un **bridge Java/Spring Boot** que traduce lecturas LLRP a MQTT 5;
- un **panel web** que es un cliente MQTT más por WebSocket;
- una **academia interactiva** estática para entender EPC, LLRP y MQTT sin instalar nada;
- un stack opcional de **observabilidad** (Telegraf → TimescaleDB → Grafana);
- despliegue gratuito listo para **GitHub Pages** (academia) y **Render** (demo completa).

No es un producto: es un banco de pruebas y una herramienta de aula. Todo lo que se ve se puede
provocar desde fuera, sin hardware. Un lector físico se puede mezclar con los emulados cambiando
configuración.

## Empieza por aquí

| Quiero… | Ve a… |
|---|---|
| **Entender RFID y MQTT paso a paso** | [Academia interactiva](https://juanpablojimenezesclusa.github.io/poncio-rfid-mqtt-lab/) o `http://localhost:8080/academy/` en local |
| **Ver el laboratorio funcionando en 2 minutos** | [Ejecutar en local](#11-ejecutar-en-local) |
| **Publicar una demo gratis** | [Despliegue gratuito](#14-despliegue-gratuito-github-pages--render) |
| **Leer el contrato técnico** | [Arquitectura](#3-arquitectura), [bus MQTT](#7-el-bus-mqtt-contrato) y [LLRP](#9-el-lado-rfid-llrp) |
| **Usarlo en clase o taller** | [Ruta didáctica de 45 minutos](#15-ruta-didáctica-de-45-minutos) y [guía docente](docs/TEACHER_GUIDE.md) |

## Índice

1. [Mapa de módulos](#1-mapa-de-módulos)
2. [Tecnologías](#2-tecnologías)
3. [Arquitectura](#3-arquitectura)
4. [Flujo de una lectura](#4-flujo-de-una-lectura)
5. [Secuencia: arrancar inventario desde MQTT](#5-secuencia-arrancar-inventario-desde-mqtt)
6. [Secuencia: arranque y caída (LWT)](#6-secuencia-arranque-y-caída-lwt)
7. [El bus MQTT (contrato)](#7-el-bus-mqtt-contrato)
8. [Escenarios reproducibles](#8-escenarios-reproducibles)
9. [El lado RFID: LLRP](#9-el-lado-rfid-llrp)
10. [Aprender con Java: API educativa y panel](#10-aprender-con-java-api-educativa-y-panel)
11. [Ejecutar en local](#11-ejecutar-en-local)
12. [Configuración](#12-configuración)
13. [Perfiles de Docker](#13-perfiles-de-docker)
14. [Despliegue gratuito (GitHub Pages + Render)](#14-despliegue-gratuito-github-pages--render)
15. [Ruta didáctica de 45 minutos](#15-ruta-didáctica-de-45-minutos)
16. [Pruebas](#16-pruebas)
17. [Límites conocidos](#17-límites-conocidos)
18. [Glosario](#18-glosario)

## 1. Mapa de módulos

| Paquete / carpeta | Qué hace | Piezas |
|---|---|---|
| `reader` | Lector emulado: servidor TCP LLRP + campo RF simulado, potencia, filtro | `VirtualLlrpReader`, `Scenario`, `VirtualTag` |
| `llrp` | Códec LLRP 1.0.1 escrito a mano y los mensajes que usamos | `Llrp`, `LlrpMessages`, `TagRead` |
| `bridge` | Cliente LLRP (habla con el lector) + gateway MQTT 5 | `LlrpClient`, `MqttGateway` |
| `epc` | EPC SGTIN-96 ↔ hex ↔ URI GS1 | `Sgtin96` |
| `education` | API didáctica que desglosa EPC y tramas LLRP para el panel y la academia | `EducationController`, `EpcEducationService`, `LlrpEducationService` |
| raíz | Arranque por lector y defaults de UI/despliegue | `LabRuntime`, `LabProperties`, `LabConfiguration`, `LabInfoController` |
| `resources/static` | Panel web: HTML + CSS + `app.js` + `mqtt.min.js` vendorizado | `index.html`, `app.css`, `app.js` |
| `resources/static/academy` | Academia interactiva sin build: EPC, LLRP, MQTT, Java y retos | `index.html`, `academy.css`, `*.js` |
| `scripts` | Sincronización de versiones y comprobación de la academia | `sync-readme-versions.sh`, `check-academy.mjs` |
| `deploy` | Configuración de infraestructura local: Mosquitto (y TLS), observabilidad y Grafana | `mosquitto/`, `observability/`, `grafana/` |

La app **no tiene API de lectura**: el panel habla MQTT directamente por WebSocket. Solo usa HTTP
para `/api/lab/config` (defaults del despliegue) y `/api/education/*` (explicaciones didácticas).

## 2. Tecnologías

| Tecnología | Versión | Para qué |
|---|---|---|
| Java | 27.x | hilos virtuales: una conexión, un hilo |
| Spring Boot | 4.2.x | arranque, configuración, servir el panel y la academia |
| HiveMQ MQTT client | 1.4.x | MQTT 5 en el bridge |
| mqtt.js | 5.17.x | MQTT 5 en el navegador (vendorizado, sin build) |
| Jackson | 3.1.x (`tools.jackson`) | JSON |
| LLRP 1.0.1 | a mano | protocolo lector↔host (no hay librería Java mantenida) |
| Mosquitto | 2 | broker local |
| Testcontainers | 2.0.x | broker real en los tests |
| JUnit 5 + AssertJ + Awaitility | Spring Boot test | pruebas unitarias, de integración y esperas sin `Thread.sleep` |
| Checkstyle + JaCoCo | 14.x / 0.8.x | estilo y cobertura (>90 % local) |
| Telegraf + TimescaleDB + Grafana | 1.x / 2.x / 13.x | histórico y dashboards |
| Docker Compose | v2 | red propia, límites y perfiles |

## 3. Arquitectura

```mermaid
graph LR
  subgraph host["Tu máquina o contenedor"]
    subgraph app["Aplicación Spring Boot :8080"]
      VR1["VirtualLlrpReader<br/>LLRP :5084"]
      VR2["VirtualLlrpReader<br/>LLRP :5085"]
      LC1["LlrpClient"] --- VR1
      LC2["LlrpClient"] --- VR2
      GW1["MqttGateway<br/>reader-01"]
      GW2["MqttGateway<br/>reader-02"]
      LC1 --> GW1
      LC2 --> GW2
      EDU["EducationController<br/>/api/education · /api/lab/config"]
    end
    PANEL["Panel :8080<br/>cliente MQTT + academia<br/>/academy/"]
  end

  PANEL -->|"MQTT 5 sobre WebSocket :9001"| BRK[("Mosquitto 2")]
  PANEL -.->|"HTTP: inspector EPC/LLRP"| EDU
  GW1 -->|"MQTT 5 / TCP :1883"| BRK
  GW2 --> BRK
  BRK -->|"rfid/+/reads, status"| TELEGRAF["Telegraf"]
  TELEGRAF --> TSDB[("TimescaleDB")]
  TSDB --> GRAFANA["Grafana :3000"]
```

Cuatro cosas que el dibujo deja claras:

1. **Dos protocolos.** LLRP es petición/respuesta sobre TCP con el lector; MQTT es
   publicación/suscripción sobre el broker. El bridge traduce.
2. **El lector es servidor.** Como un lector físico, escucha en 5084 y espera al host.
3. **El panel es un cliente más.** Se suscribe y publica como `mosquitto_sub`, con las mismas
   reglas de QoS, retained y sesión.
4. **N lectores, un bus.** Cada lector publica bajo `rfid/<id>/`, y añadir uno es una entrada más
   en `application.yml`. La academia y la API didáctica son capas opcionales que no interfieren con el bus.

## 4. Flujo de una lectura

```mermaid
flowchart LR
  F["Campo RF simulado<br/>N EPC (SGTIN-96)"] -->|"cada 500 ms<br/>según potencia y filtro"| R["VirtualLlrpReader<br/>RO_ACCESS_REPORT"]
  R -->|"LLRP / TCP"| C["LlrpClient.parseRoAccessReport"]
  C --> G["MqttGateway.onReads"]
  G -->|"EPC → hex + URI"| J["JSON del lote"]
  J -->|"PUBLISH QoS 0"| B[("Mosquitto<br/>rfid/reader-01/reads")]
  B --> P["panel: tabla y métricas"]
  B --> G2["Telegraf → TimescaleDB → Grafana"]
```

Una lista por ciclo, no una lectura por mensaje: así se ve la diferencia entre "eventos" y "lotes".

```json
{
  "readerId": "reader-01",
  "timestamp": "2026-11-30T21:19:10.182857Z",
  "count": 10,
  "reads": [
    {
      "epc": "303600B2000A41800000000F",
      "uri": "urn:epc:tag:sgtin-96:1.8400000.010502.15",
      "antenna": 4,
      "rssi": -74,
      "seenCount": 3,
      "firstSeenMicros": 1796073550182000
    }
  ]
}
```

| Campo | Origen | Nota |
|---|---|---|
| `epc` | TV `EPC-96` del informe | 96 bits en hex mayúscula |
| `uri` | `Sgtin96.fromHex(...).tagUri()` | `null` si el EPC no es SGTIN-96 |
| `antenna` | TV `AntennaID` | 1..N; la potencia se configura por antena |
| `rssi` | TV `PeakRSSI` | empeora al bajar la potencia |
| `seenCount` | TV `TagSeenCount` | veces visto en la ronda |
| `firstSeenMicros` | TV `FirstSeenTimestampUTC` | microsegundos desde epoch |

## 5. Secuencia: arrancar inventario desde MQTT

```mermaid
sequenceDiagram
  autonumber
  participant P as Panel (o mosquitto_pub)
  participant B as Mosquitto
  participant G as MqttGateway
  participant C as LlrpClient
  participant R as VirtualLlrpReader

  P->>B: PUBLISH rfid/reader-01/cmd {"action":"start"} con responseTopic
  B-->>G: mensaje (suscripción rfid/#, noLocal)
  G->>C: startInventory()
  C->>R: START_ROSPEC(1)
  R-->>C: START_ROSPEC_RESPONSE (M_Success)
  C-->>G: onState("INVENTORY_RUNNING")
  G->>B: PUBLISH status (QoS 1, retained)
  G->>B: PUBLISH al responseTopic con la misma correlationData
  loop cada 500 ms mientras la ROSpec esté ACTIVE
    R->>C: RO_ACCESS_REPORT
    C->>G: onReads(...)
    G->>B: PUBLISH rfid/reader-01/reads (QoS 0)
  end
```

- El comando se procesa en un hilo virtual, nunca en el hilo del cliente: un `publish` QoS 1 dentro
  del callback puede bloquearse.
- El bridge espera la respuesta del lector (3 s) y falla el comando si no contesta.
- `status` es **retained**: quien se suscriba tarde ve el último estado al instante.

## 6. Secuencia: arranque y caída (LWT)

```mermaid
sequenceDiagram
  autonumber
  participant G as MqttGateway
  participant B as Mosquitto
  participant C as LlrpClient
  participant R as VirtualLlrpReader

  par MQTT
    G->>B: CONNECT (LWT = status OFFLINE retained, sesión 300 s)
    B-->>G: CONNACK
    G->>B: SUBSCRIBE rfid/# (noLocal: no se oye a sí mismo)
    G->>B: PUBLISH status + field + config (retained)
  and LLRP
    C->>R: TCP connect :5084
    R-->>C: READER_EVENT_NOTIFICATION (Success)
    C->>R: DELETE_ROSPEC(0), ADD_ROSPEC(1), ENABLE_ROSPEC(1)
    C-->>G: onState("CONNECTED")
  end
```

```mermaid
stateDiagram-v2
  [*] --> DISCONNECTED: arranque
  DISCONNECTED --> CONNECTED: ROSpec habilitada
  CONNECTED --> INVENTORY_RUNNING: START_ROSPEC
  INVENTORY_RUNNING --> INVENTORY_STOPPED: STOP_ROSPEC
  INVENTORY_STOPPED --> INVENTORY_RUNNING: START_ROSPEC
  CONNECTED --> DISCONNECTED: LLRP perdido
  INVENTORY_RUNNING --> DISCONNECTED: LLRP perdido
  INVENTORY_RUNNING --> OFFLINE: LWT del broker (proceso muerto)
  CONNECTED --> OFFLINE: LWT del broker (proceso muerto)
  OFFLINE --> [*]
```

`OFFLINE` solo lo publica el **broker**: es el *last will*. Si matas el proceso con `kill -9`, el
broker publica `OFFLINE` retenido en tu nombre. Así se distingue "está parado" de "ha desaparecido".

## 7. El bus MQTT (contrato)

Con `lab.mqtt.topic-root=rfid` y un lector `reader-01`:

| Topic | Dirección | QoS | Retained | Payload |
|---|---|---|---|---|
| `rfid/reader-01/reads` | out | 0 | no | lote de lecturas (§4) |
| `rfid/reader-01/status` | out | 1 | **sí** | `{"readerId","state","detail","timestamp"}`; LWT `OFFLINE` |
| `rfid/reader-01/field` | out | 1 | **sí** | `{"tagsInField","timestamp"}`; se publica en cada cambio |
| `rfid/reader-01/config` | out | 1 | **sí** | `{"antennas":[{"id","powerDbm"}],"filter","readTid","readUser"}` |
| `rfid/reader-01/cmd` | in | 1 | no | `{"action":"start"\|"stop"\|"enable"\|"disable"}` (+ `responseTopic`/`correlationData` MQTT 5) |
| `rfid/reader-01/cmd/reply` | out | 1 | no | `{"requestId","ok","detail"}`, solo si no hay `responseTopic` |
| `rfid/reader-01/sim` | in | 1 | no | `addTags`/`removeTags`/`clear`/`script`/`power`/`filter` |

- **Todo lo publicado** lleva `contentType: application/json`, `payloadFormatIndicator: UTF-8` y
  `userProperties: readerId=<id>, schema=2`. Esas propiedades son la mitad de la lección de MQTT 5.
- **`reads` es QoS 0 a propósito:** si el consumidor no sigue el ritmo, se pierden lotes y se ve.
- **Sesión persistente:** el bridge se conecta con `cleanStart=false` y 300 s de expiración, así un
  comando QoS 1 publicado mientras está caído se ejecuta al volver.
- **`noLocal`:** el bridge no recibe sus propios `reads`/`status` de vuelta.
- **Client ID estable:** `bridge-<root>-<reader>`; incluir la raíz evita choques entre demos que
  compartan un broker público y mantiene la sesión persistente en el mismo despliegue.

```bash
# escuchar todo
docker compose exec mosquitto mosquitto_sub -t 'rfid/#' -v

# arrancar inventario, pararlo y practicar el resto de transiciones de la ROSpec
docker compose exec mosquitto mosquitto_pub -q 1 -t rfid/reader-01/cmd \
  -m '{"action":"start"}'
docker compose exec mosquitto mosquitto_pub -q 1 -t rfid/reader-01/cmd \
  -m '{"action":"stop"}'
docker compose exec mosquitto mosquitto_pub -q 1 -t rfid/reader-01/cmd \
  -m '{"action":"disable"}'   # INACTIVE -> DISABLED
docker compose exec mosquitto mosquitto_pub -q 1 -t rfid/reader-01/cmd \
  -m '{"action":"enable"}'    # DISABLED -> INACTIVE

# meter 10 tags, bajar potencia, filtrar por prefijo
docker compose exec mosquitto mosquitto_pub -q 1 -t rfid/reader-01/sim -m '{"action":"addTags","count":10}'
docker compose exec mosquitto mosquitto_pub -q 1 -t rfid/reader-01/sim -m '{"action":"power","antenna":0,"dbm":6}'
docker compose exec mosquitto mosquitto_pub -q 1 -t rfid/reader-01/sim -m '{"action":"filter","epcPrefix":"3036"}'

# ver el estado retenido (llega al instante)
docker compose exec mosquitto mosquitto_sub -t rfid/reader-01/status -C 1 -v
```

## 8. Escenarios reproducibles

Un escenario es semilla + línea temporal. La misma semilla produce la misma secuencia de informes:
dos ejecuciones se pueden comparar línea a línea.

```yaml
lab:
  scenarios:
    dock-entry:
      seed: 42
      timeline:
        - atMs: 2000
          addCount: 5
        - atMs: 6000
          add: ["sgtin:1.8400000.008595.12"]
        - atMs: 12000
          remove: ["sgtin:1.8400000.008595.12"]
```

- `atMs` se convierte a **tick** (`ceil(atMs / reportPeriodMs)`), así que un JVM lento no cambia el
  resultado.
- Referencias de tag: `sgtin:filter.prefix.item.serial`, `epc:HEX` o hex directo.
- Cargar desde MQTT: `sim {"action":"script","name":"dock-entry"}`.
- Un lector con `scenario: <nombre>` lo carga al arrancar.
- `seed` ausente equivale a semilla fija `0`; `tags`/`timeline` nulos equivalen a listas vacías.

## 9. El lado RFID: LLRP

### 9.1 Formato de mensaje

| Bytes | Contenido |
|---|---|
| 2 | 3 bits reservados, 3 bits versión (=1), 10 bits tipo |
| 4 | longitud total, cabecera incluida |
| 4 | message ID |
| n | cuerpo: parámetros TLV / TV |

TLV = tipo (10 bits) + longitud (16 bits) + valor. TV = 1 byte de cabecera + valor fijo. La longitud
se valida (10 B..1 MB) para que un socket que escupe basura no reserve memoria sin control.

### 9.2 ROSpec, su esquema y su ciclo de vida

Una **ROSpec** (`ROSpec`, TLV 177) es la receta que el host instala en el lector con `ADD_ROSPEC`:

```
ROSpec (177)
├── ROSpecID (u32) · Priority (u8) · CurrentState (u8)
├── ROBoundarySpec (178)
│   ├── ROSpecStartTrigger (179): 0 = Null (manda el host)
│   └── ROSpecStopTrigger  (182): 0 = Null (manda el host)
├── AISpec (183): AntennaCount + AntennaIDs (0 = todas)
│   ├── AISpecStopTrigger (184): 0 = Null
│   └── InventoryParameterSpec (186): ProtocolID 1 = EPCglobal C1G2
└── ROReportSpec (237): ROReportTrigger 1 + N
    └── TagReportContentSelector (238): máscara 0x9680
```

Los bits del selector `0x9680` activan `ROSpecID`, `AntennaID`, `PeakRSSI`, `FirstSeenTimestampUTC` y
`TagSeenCount`; el EPC-96 viaja siempre en `TagReportData`. El lector emulado valida la estructura del
TLV al recibir `ADD_ROSPEC` y responde `M_FieldError` con un motivo si falta un hijo obligatorio o la
longitud no cuadra, sin tumbar la sesión.

El ciclo de vida tiene **cuatro transiciones legales**, definidas en `RoSpecStateMachine` y compartidas
entre el lector emulado, la API didáctica y la academia:

| Comando | Tipo | Desde | Hasta | Uso |
|---|---:|---|---|---|
| `ENABLE_ROSPEC` | 24 | `DISABLED` | `INACTIVE` | tras `ADD_ROSPEC` o `DISABLE_ROSPEC` |
| `START_ROSPEC` | 22 | `INACTIVE` | `ACTIVE` | empieza a emitir `RO_ACCESS_REPORT` |
| `STOP_ROSPEC` | 23 | `ACTIVE` | `INACTIVE` | deja de informar sin borrar la ROSpec |
| `DISABLE_ROSPEC` | 25 | `INACTIVE` | `DISABLED` | vuelve al estado inicial (no admite `START`) |

Cualquier otra combinación devuelve `LLRPStatus` 101 (`M_FieldError`), por ejemplo
`Illegal START_ROSPEC on ROSpec 1 in state DISABLED`. El panel expone `enable` y `disable` por MQTT
además de `start`/`stop` para practicar las cuatro transiciones.

### 9.3 Mensajes implementados

| Tipo | Nombre | Dirección |
|---|---|---|
| 20–25 / 30–35 | `ADD`/`DELETE`/`START`/`STOP`/`ENABLE`/`DISABLE_ROSPEC` y respuestas | host → lector |
| 61 | `RO_ACCESS_REPORT` | lector → host |
| 62 / 72 | `KEEPALIVE` / `KEEPALIVE_ACK` (5 s) | ambos |
| 63 | `READER_EVENT_NOTIFICATION` | lector → host |
| 14 / 4 | `CLOSE_CONNECTION` / `_RESPONSE` | host → lector |
| 100 | `ERROR_MESSAGE` | ambos |

### 9.4 Qué es un EPC SGTIN-96

```
 0        8    11   14                    58                    96
 ├────────┼────┼────┼─────────────────────┼─────────────────────┤
 │ header │fil.│part│ prefijo + referencia│       serial        │
 │  0x30  │ 3b │ 3b │       44 bits       │       38 bits       │
 └────────┴────┴────┴─────────────────────┴─────────────────────┘
```

`3074257BF7194E4000001A85` → `urn:epc:tag:sgtin-96:3.0614141.812345.6789` (ejemplo del estándar).
El *partition* reparte los 44 bits entre prefijo de empresa y referencia de artículo:

| Partition | Dígitos del prefijo | Bits prefijo | Bits referencia |
|---:|---:|---:|---:|
| 0 | 12 | 40 | 4 |
| 1 | 11 | 37 | 7 |
| 2 | 10 | 34 | 10 |
| 3 | 9 | 30 | 14 |
| 4 | 8 | 27 | 17 |
| 5 | 7 | 24 | 20 |
| 6 | 6 | 20 | 24 |

### 9.5 Potencia y Select

- **Potencia por antena** (5..33 dBm, por defecto 27): decide probabilidad de detección y RSSI. A
  6 dBm se ven menos tags y peor. `sim {"action":"power","antenna":0,"dbm":6}`.
- **Filtro Select** (`epcPrefix`): el lector ignora los EPC que no empiezan por el prefijo.
  `sim {"action":"filter","epcPrefix":"3036"}`.
- **Crudo vs configurado:** en un lector real, potencia y filtro viajan en `SET_READER_CONFIG`
  (`AntennaConfiguration`) y en la ROSpec (`C1G2Filter`). Aquí se configuran por MQTT porque el
  subconjunto LLRP del laboratorio no los codifica todavía; ver [límites](#17-límites-conocidos).

## 10. Aprender con Java: API educativa y panel

### 10.1 Academia interactiva (estática)

Vive en `src/main/resources/static/academy/` y no necesita build ni servidor:

- **Inicio:** recorrido visual de una lectura y mapa de lecciones.
- **EPC y SGTIN-96:** desglose de bits con el ejemplo GS1, constructor por partición y mapa mental.
- **LLRP en el cable:** visor de tramas reales byte a byte, árbol TLV/TV y constructor de `START_ROSPEC`.
- **ROSpec paso a paso:** simulador de las cuatro transiciones legales, árbol de esquema TLV, constructor de
  `ADD_ROSPEC` exacto y tabla con los bytes hexadecimales de toda la secuencia de uso. Si la app Java está
  sirviendo la página, sincroniza el plan con `/api/education/llrp/rospec` y muestra el badge
  `Java API ✓ 7 frames coinciden`; sin backend (GitHub Pages) usa la réplica estática validada en CI.
- **MQTT en acción:** simulador de broker con wildcards, QoS, retained, `noLocal`, LWT y petición/respuesta.
- **Java como puente:** recorrido por las clases reales con fragmentos de código y enlaces al repositorio.
- **Retos:** test de 13 preguntas con explicación y enlaces de repaso, más retos de laboratorio.

En local se sirve en `http://localhost:8080/academy/`. En GitHub Pages se publica como raíz del sitio.
Los algoritmos JavaScript están contrastados por `scripts/check-academy.mjs` contra los mismos vectores
que los tests Java (`Sgtin96Test`, `LlrpWireFormatTest` y `EducationControllerTest`), incluidos el
`ADD_ROSPEC` de referencia y las transiciones de la ROSpec.

### 10.2 Inspector del panel

El panel incluye una **ruta guiada** de 7 pasos con progreso en `localStorage` (conectar, campo RF,
inventario, lecturas, EPC, potencia/filtro, inspeccionar bus). Al pulsar una fila de lecturas se abre el
**inspector SGTIN-96**, que llama al backend Java y muestra:

- mapa de bits por campo (`Header`, `Filter`, `Partition`, `Company prefix`, `Item reference`, `Serial`);
- valores en decimal, binario y URI GS1;
- explicación de cada segmento y mensaje claro si el EPC no es SGTIN-96.

Al pulsar un mensaje del bus se muestran sus propiedades MQTT 5 (`responseTopic`, `correlationData`,
`userProperties`, `messageExpiryInterval`…) con una explicación pedagógica en castellano y botón para copiar.

### 10.3 Endpoints Java de educación

| Endpoint | Ejemplo | Respuesta |
|---|---|---|
| `GET /api/education/epc/{hex}` | `/api/education/epc/3074257BF7194E4000001A85` | Desglose de bits, campos y URI GS1 |
| `GET /api/education/llrp/{hex}` | `/api/education/llrp/04160000000E0000002A00000001` | Cabecera, árbol TLV/TV, avisos de longitud/versión |
| `GET /api/education/llrp/schema` | `/api/education/llrp/schema` | Header, catálogo de mensajes, árbol de parámetros de ROSpec, TV del informe y máquina de estados |
| `GET /api/education/llrp/rospec?roSpecId=1` | `/api/education/llrp/rospec?roSpecId=7` | Plan de 7 frames hex de `DELETE/ADD/ENABLE/START/STOP/DISABLE/DELETE` con estado esperado |
| `GET /api/lab/config` | `/api/lab/config` | `topicRoot`, `wsUrl`, `academyUrl`, `repositoryUrl` para el despliegue actual |

Ambos endpoints de educación devuelven `400` con `{"error": "..."}` ante hex inválido.

## 11. Ejecutar en local

Requisitos: JDK 27, Maven 3.10+ y Docker (para Mosquitto y para los tests de contrato).

```bash
docker compose up -d                 # Mosquitto: 1883 (TCP) y 9001 (WebSocket)
mvn spring-boot:run
open http://localhost:8080           # panel
open http://localhost:8080/academy/ # academia interactiva
```

| Puerto | Qué |
|---|---|
| 8080 | panel y academia (estáticos) + API educativa |
| 5084, 5085 | LLRP de los lectores emulados |
| 1883 | MQTT (TCP) |
| 9001 | MQTT sobre WebSocket (lo usa el panel) |
| 3000 | Grafana (perfil `observability`) |
| 8883 / 9443 | MQTT/TLS y WSS (perfil `secure`) |

El panel abre `ws://<host>:9001` por defecto; la URL, el usuario y la contraseña son editables.
También acepta `?ws=...&root=...` y, si hay backend, lee `/api/lab/config`.

## 12. Configuración

```yaml
server:
  port: ${PORT:8080}            # Render/Railway/Fly inyectan PORT

lab:
  mqtt:
    url: ${LAB_MQTT_URL:tcp://localhost:1883}
    topic-root: ${LAB_MQTT_TOPIC_ROOT:rfid}
    # username / password / ca-cert: solo con el perfil seguro
  ui:
    ws-url: ${LAB_UI_WS_URL:}   # vacío = derivar de la página
    academy-url: ${LAB_UI_ACADEMY_URL:/academy/index.html}
    repository-url: ${LAB_UI_REPOSITORY_URL:...}
  readers:                      # un trío (lector + cliente + gateway) por entrada
    - id: reader-01
      host: localhost           # a quién se conecta el cliente LLRP
      port: 5084
      virtual: true             # false = no arrancar el emulador, solo conectar
      antennas: 4
      report-period-ms: 500
      initial-tags: 20
      scenario: dock-entry  # opcional, sustituye a initial-tags
  scenarios:                    # ver §8
```

- Un lector deshabilitado (`enabled: false`) se ignora al arrancar.
- **Lector físico** junto a los emulados: una entrada con `virtual: false` y `host: <IP>`, `port: 5084`.
  El cliente hace `DELETE_ROSPEC(0)` al conectar, que borra **todas** las ROSpec del lector: nunca
  contra producción.
- El puerto ocupado al arrancar un lector virtual produce un error explícito con el id y el puerto.

## 13. Perfiles de Docker

Las configuraciones de Mosquitto, Grafana y observabilidad están en `deploy/`; los compose y el
Dockerfile siguen en la raíz.

| Perfil | Comando | Qué levanta |
|---|---|---|
| (por defecto) | `docker compose up -d` | Mosquitto en red `rfid-lab` |
| `container` | `docker compose --profile container up -d` | además la app en Docker |
| `secure` | `docker compose -f docker-compose.yml -f docker-compose.secure.yml up -d` | TLS 8883, WSS 9443, usuarios y ACL |
| `observability` | `docker compose --profile observability up -d` | Telegraf, TimescaleDB y Grafana |

- Red propia `rfid-lab`: los contenedores se ven por nombre de servicio.
- Límites por servicio (`deploy.resources.limits`): mosquitto 0.5 CPU/128 MB, app 2/1 GB, telegraf
  0.5/256 MB, timescaledb 1/512 MB, grafana 1/1 GB. Logs acotados a 10 MB × 3.
  **Grafana necesita el giga**: con 512 MB el contenedor muere por OOM a mitad de carga y los paneles
  quedan vacíos sin ningún error visible.
- Solo se publica lo que usa un humano: PostgreSQL **no** expone puerto.

### Perfil seguro

```bash
bash deploy/mosquitto/secure/gen-certs.sh   # CA, cert de servidor y contraseñas
docker compose -f docker-compose.yml -f docker-compose.secure.yml up -d
```

Usuarios: `bridge` (escribe lecturas/estado, lee comandos), `panel` (lee todo, escribe comandos),
`observer` (solo lee). El 9001 sigue en claro a propósito, para comparar con el 9443.

Para conectar la app a ese broker: `lab.mqtt.url=ssl://localhost:8883`,
`username=bridge`, `password=bridge-secret`, `ca-cert=deploy/mosquitto/certs/ca.crt`.

### Observabilidad

Grafana (http://localhost:3000, anónimo con rol Viewer; admin/`lab`) con el dashboard **RFID Lab**
provisionado como código: lecturas/s por lector, tags únicos, RSSI medio por tag y estado por lector.
Telegraf lee `rfid/+/reads` y `rfid/+/status` y escribe en TimescaleDB usando el **timestamp del
payload**, no el de llegada.

## 14. Despliegue gratuito (GitHub Pages + Render)

Hay dos demos complementarias, ambas con planes gratuitos:

### 14.1 Academia en GitHub Pages (sin servidor)

El workflow `.github/workflows/pages.yml` publica `src/main/resources/static/academy/` en Pages
cuando se hace push a `develop`:

1. En GitHub: **Settings → Pages → Build and deployment → Source: GitHub Actions**.
2. Push a `develop` (o ejecuta el workflow **Pages** a mano).
3. La academia queda en `https://juanpablojimenezesclusa.github.io/poncio-rfid-mqtt-lab/`.

Funciona sin backend: los simuladores de EPC, LLRP y MQTT son estáticos y se validan en CI con
`node scripts/check-academy.mjs`. La academia muestra siempre las dos opciones del panel: **Local**
solo se activa si `http://localhost:8080/` responde; si no, queda deshabilitada y **Render** sigue
disponible como alternativa.

### 14.2 Demo completa en Render (Docker + broker público)

El repositorio incluye `render.yaml` (plan free, runtime Docker, health check en `/`). El contenedor
sirve el panel y la academia y se conecta a un broker **público de EMQX**:

- app → broker: `LAB_MQTT_URL=tcp://broker.emqx.io:1883`
- navegador → broker: `LAB_UI_WS_URL=wss://broker.emqx.io:8084/mqtt`
- raíz de topics: `LAB_MQTT_TOPIC_ROOT` (cámbiala por una única tuya si compartes la demo)

Pasos:

1. Sube el repo a GitHub y entra en [Render](https://render.com) → **New → Blueprint**.
2. Selecciona el repositorio; Render lee `render.yaml` y crea el servicio web gratuito.
3. En Render, copia la URL de **Settings → Deploy Hook** y guárdala en GitHub como secreto
   `RENDER_DEPLOY_HOOK_URL` (**Settings → Secrets and variables → Actions**). El workflow
   `.github/workflows/deploy.yml` la usa tras un CI correcto en `develop`; `render.yaml` tiene
   `autoDeployTrigger: "off"` para no desplegar dos veces. La URL del hook es un secreto: si se
   filtra, regenérala en Render.
4. Cuando termine el deploy, abre la URL `https://<servicio>.onrender.com/`; el panel ya apunta al
   broker WSS público y la academia está en `/academy/index.html`.
5. Si Render te pide puerto, no configures nada: la app usa `${PORT:8080}` automáticamente.

Advertencias:

- Un broker público es **solo para demostración**: cualquiera puede leer o publicar en sus topics.
  Usa una raíz única (`LAB_MQTT_TOPIC_ROOT`) y no envíes datos reales.
- El plan free de Render duerme el servicio tras inactividad; al despertar, el bridge se reconecta y
  republica `status`, `field` y `config` retenidos.

## 15. Ruta didáctica de 45 minutos

| Minutos | Actividad | Dónde |
|---|---|---|
| 0–5 | Idea general: EPC → lector → LLRP → broker → panel | Academia → Inicio |
| 5–12 | Desglosar el EPC GS1 y construir uno con particiones | Academia → EPC |
| 12–20 | Abrir `START_ROSPEC` y `RO_ACCESS_REPORT` byte a byte | Academia → LLRP |
| 20–28 | Recorrer el ciclo de vida de la ROSpec, su esquema y construir `ADD_ROSPEC` | Academia → ROSpec |
| 28–36 | Simular QoS, retained, LWT y wildcards | Academia → MQTT |
| 36–42 | Recorrer el mapa Java y enlazar cada concepto con su clase | Academia → Java |
| 42–45 | Resolver preguntas y retos de laboratorio | Academia → Retos |

La [guía docente](docs/TEACHER_GUIDE.md) incluye objetivos, preguntas de discusión, ejercicios y rúbrica.

## 16. Pruebas

```bash
mvn test                            # 51 tests; MqttContractTest se omite sin Docker
node scripts/check-academy.mjs     # verifica la academia estática y sus enlaces
mvn verify                          # tests + Checkstyle + informe JaCoCo
```

| Test | Qué demuestra |
|---|---|
| `Sgtin96Test` (4) | ejemplo GS1, los 7 particiones, URI, entrada inválida |
| `LlrpWireFormatTest` (10) | bytes congelados de la spec, `Message`, errores de lectura, status, EPCData, eventos y validación del árbol `ADD_ROSPEC` |
| `ScenarioDeterminismTest` (3) | misma semilla ⇒ misma secuencia; línea temporal; escenario vacío |
| `ReaderControlsTest` (6) | potencia ⇒ menos tags y peor RSSI; Select filtra; memoria; campo y configuración |
| `RoSpecStateMachineTest` (2) | las 12 combinaciones estado × comando (incluida `DISABLE_ROSPEC`) sobre socket real; `ADD_ROSPEC` malformada, delete/unsupported/close |
| `RoSpecStateMachineTableTest` (2) | tabla pura de `RoSpecStateMachine`: transiciones legales, comandos por estado y rechazo de ilegales |
| `LlrpEndToEndTest` (1) | sesión LLRP real por TCP: ROSpec, lecturas, parada |
| `MqttContractTest` (6) | Mosquitto real (Testcontainers): status retained con user properties, request/response, `sim`, reads, configuración y ciclo `disable`/`enable`/`start` fallido sobre la ROSpec |
| `MqttGatewayTest` (2) | gateway desconectado, serialización, auth/TLS y error de CA |
| `LabRuntimeTest` (5) | defaults de propiedades, lector deshabilitado, puerto ocupado, arranque/cierre y bean |
| `LabInfoControllerTest` (2) | configuración de UI local y overrides de nube |
| `LabPropertiesBindingTest` (2) | binding de propiedades de nube, readers y escenarios como en YAML |
| `ApplicationSmokeTest` (1) | contexto Spring real sirviendo panel, academia y API educativa |
| `EducationControllerTest` (5) | API EPC/LLRP, árboles TLV/TV, avisos y errores 400, esquema LLRP y plan de 7 frames de ROSpec |

Cobertura local: **>90 %** (líneas + ramas), con umbral holgado sobre el 70 % de SonarCloud.
Checkstyle revisa fuentes y tests; sus avisos no rompen el build. El hook `.githooks/pre-commit`
sincroniza las versiones del README con `pom.xml`; actívalo con `git config core.hooksPath .githooks`.

## 17. Límites conocidos

- LLRP 1.0.1 **parcial**: no hay `SET_READER_CONFIG`/`GET_READER_CONFIG`/`GET_READER_CAPABILITIES`
  ni `AccessSpec` en el cable. Potencia y filtro se configuran por MQTT (`sim`) y la memoria de tag
  (TID/USER) no viaja en el informe, porque el subconjunto no tiene parámetro para llevarla.
- Un cliente LLRP y una ROSpec por lector. El lector borra sus ROSpec al desconectar.
- MQTT sin TLS ni auth en el perfil por defecto: `allow_anonymous true`, para `localhost`.
- El panel no valida el JSON antes de publicarlo: es un laboratorio.
- Escribir en un topic del bus desde el panel es libre: no hay ACL salvo en el perfil `secure`.
- La demo gratuita de Render usa un broker público compartido; no es un entorno de producción.

## 18. Glosario

| Término | Qué es |
|---|---|
| **EPC** | los 96 bits que identifican un artículo concreto |
| **SGTIN-96** | esquema GS1 que empaqueta GTIN + serial en 96 bits |
| **LLRP** | protocolo binario lector↔host: el host pide, el lector informa |
| **ROSpec** | receta de una sesión de inventario |
| **AISpec** | dentro de la ROSpec: qué hace el lector en cada antena |
| **TLV / TV** | parámetro con tipo+longitud+valor / tipo+valor fijo |
| **Select** | filtro: el lector ignora los tags que no cumplen |
| **RSSI** | potencia de señal recibida; aquí −90..−30 dBm |
| **QoS** | 0 "a lo que salga", 1 "al menos una vez", 2 "exactamente una" |
| **retained** | el broker guarda el último mensaje del topic y lo entrega al suscribirse |
| **LWT** | *last will*: lo que el broker publica si el cliente desaparece sin avisar |
| **noLocal** | el suscriptor no recibe sus propios mensajes (MQTT 5) |
| **correlationData** | bytes para casar una petición con su respuesta (MQTT 5) |
| **responseTopic** | topic donde el receptor debe responder (MQTT 5) |
