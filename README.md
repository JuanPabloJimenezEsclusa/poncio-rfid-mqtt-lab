# poncio-rfid-mqtt-lab

Laboratorio de **RFID** y **MQTT**: lectores RFID **emulados** que hablan
LLRP de verdad por TCP, un **bridge** que traduce sus lecturas a MQTT, un **panel web** que es un
cliente MQTT más, y un stack opcional de **observabilidad** (Telegraf → TimescaleDB → Grafana).

No es un producto: es un banco de pruebas. Todo lo que aquí se ve se puede provocar desde fuera, sin
hardware. Un lector físico se puede mezclar con los emulados cambiando configuración.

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
10. [Ejecutar](#10-ejecutar)
11. [Configuración](#11-configuración)
12. [Perfiles de Docker](#12-perfiles-de-docker)
13. [Pruebas](#13-pruebas)
14. [Límites conocidos](#14-límites-conocidos)
15. [Glosario](#15-glosario)

## 1. Mapa de módulos

| Paquete | Qué hace | Piezas |
|---|---|---|
| `reader` | Lector emulado: servidor TCP LLRP + campo RF simulado, potencia, filtro | `VirtualLlrpReader`, `Scenario`, `VirtualTag` |
| `llrp` | Códec LLRP 1.0.1 escrito a mano y los mensajes que usamos | `Llrp`, `LlrpMessages`, `TagRead` |
| `bridge` | Cliente LLRP (habla con el lector) + gateway MQTT 5 | `LlrpClient`, `MqttGateway` |
| `epc` | EPC SGTIN-96 ↔ hex ↔ URI GS1 | `Sgtin96` |
| `LabRuntime` | Crea un trío (lector + cliente + gateway) por cada entrada de `lab.readers` | `LabRuntime` |
| `resources/static` | Panel web: HTML + CSS + `app.js` + `mqtt.min.js` vendorizado | `index.html`, `app.css`, `app.js` |

La app **no tiene API de lectura**: el panel habla MQTT directamente por WebSocket.

## 2. Tecnologías

| Tecnología | Versión | Para qué |
|---|---|---|
| Java | 25 (LTS) | hilos virtuales: una conexión, un hilo |
| Spring Boot | 4.2.0 | arranque, configuración, servir el panel |
| HiveMQ MQTT client | 1.4.2 | MQTT 5 en el bridge |
| mqtt.js | 5.17.0 | MQTT 5 en el navegador (vendorizado, sin build) |
| Jackson | 3.1.8 (`tools.jackson`) | JSON |
| LLRP 1.0.1 | a mano | protocolo lector↔host (no hay librería Java mantenida) |
| Mosquitto | 2 | broker |
| Testcontainers | 2.0.5 | broker real en los tests |
| Telegraf + TimescaleDB + Grafana | 1.40 / 2.31 / 13.2 | histórico y dashboards |
| Docker Compose | v2 | red propia, límites y perfiles |

## 3. Arquitectura

```mermaid
graph LR
  subgraph host["Tu máquina"]
    subgraph app["Aplicación Spring Boot :8080"]
      VR1["VirtualLlrpReader<br/>LLRP :5084"]
      VR2["VirtualLlrpReader<br/>LLRP :5085"]
      LC1["LlrpClient"] --- VR1
      LC2["LlrpClient"] --- VR2
      GW1["MqttGateway<br/>reader-01"]
      GW2["MqttGateway<br/>reader-02"]
      LC1 --> GW1
      LC2 --> GW2
    end
    PANEL["Panel :8080<br/>es un cliente MQTT"]
  end

  PANEL -->|"MQTT 5 sobre WebSocket :9001"| BRK[("Mosquitto 2")]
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
   en `application.yml`.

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
| `rfid/reader-01/cmd` | in | 1 | no | `{"action":"start"\|"stop"}` (+ `responseTopic`/`correlationData` MQTT 5) |
| `rfid/reader-01/cmd/reply` | out | 1 | no | `{"requestId","ok","detail"}`, solo si no hay `responseTopic` |
| `rfid/reader-01/sim` | in | 1 | no | `addTags`/`removeTags`/`clear`/`script`/`power`/`filter` |

- **Todo lo publicado** lleva `contentType: application/json`, `payloadFormatIndicator: UTF-8` y
  `userProperties: readerId=<id>, schema=2`. Esas propiedades son la mitad de la lección de MQTT 5.
- **`reads` es QoS 0 a propósito:** si el consumidor no sigue el ritmo, se pierden lotes y se ve.
- **Sesión persistente:** el bridge se conecta con `cleanStart=false` y 300 s de expiración, así un
  comando QoS 1 publicado mientras está caído se ejecuta al volver.
- **`noLocal`:** el bridge no recibe sus propios `reads`/`status` de vuelta.

```bash
# escuchar todo
docker compose exec mosquitto mosquitto_sub -t 'rfid/#' -v

# arrancar inventario
docker compose exec mosquitto mosquitto_pub -q 1 -t rfid/reader-01/cmd \
  -m '{"action":"start"}'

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
    entrada-muelle:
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
- Cargar desde MQTT: `sim {"action":"script","name":"entrada-muelle"}`.
- Un lector con `scenario: <nombre>` lo carga al arrancar.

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

### 9.2 Mensajes implementados

| Tipo | Nombre | Dirección |
|---|---|---|
| 20–24 / 30–34 | `ADD`/`DELETE`/`START`/`STOP`/`ENABLE_ROSPEC` y respuestas | host → lector |
| 61 | `RO_ACCESS_REPORT` | lector → host |
| 62 / 72 | `KEEPALIVE` / `KEEPALIVE_ACK` (5 s) | ambos |
| 63 | `READER_EVENT_NOTIFICATION` | lector → host |
| 14 / 4 | `CLOSE_CONNECTION` / `_RESPONSE` | host → lector |
| 100 | `ERROR_MESSAGE` | ambos |

### 9.3 Qué es un EPC SGTIN-96

```
 0        8    11   14                    58                    96
 ├────────┼────┼────┼─────────────────────┼─────────────────────┤
 │ header │fil.│part│ prefijo + referencia│       serial        │
 │  0x30  │ 3b │ 3b │       44 bits       │       38 bits       │
 └────────┴────┴────┴─────────────────────┴─────────────────────┘
```

`3074257BF7194E4000001A85` → `urn:epc:tag:sgtin-96:3.0614141.812345.6789` (ejemplo del estándar).
El *partition* reparte los 44 bits entre prefijo de empresa y referencia de artículo.

### 9.4 Potencia y Select

- **Potencia por antena** (5..33 dBm, por defecto 27): decide probabilidad de detección y RSSI. A
  6 dBm se ven menos tags y peor. `sim {"action":"power","antenna":0,"dbm":6}`.
- **Filtro Select** (`epcPrefix`): el lector ignora los EPC que no empiezan por el prefijo.
  `sim {"action":"filter","epcPrefix":"3036"}`.
- **Crudo vs configurado:** en un lector real, potencia y filtro viajan en `SET_READER_CONFIG`
  (`AntennaConfiguration`) y en la ROSpec (`C1G2Filter`). Aquí se configuran por MQTT porque el
  subconjunto LLRP del laboratorio no los codifica todavía; ver [límites](#14-límites-conocidos).

## 10. Ejecutar

```bash
docker compose up -d                 # Mosquitto: 1883 (TCP) y 9001 (WebSocket)
mvn spring-boot:run
open http://localhost:8080
```

| Puerto | Qué |
|---|---|
| 8080 | panel (estático) |
| 5084, 5085 | LLRP de los lectores emulados |
| 1883 | MQTT (TCP) |
| 9001 | MQTT sobre WebSocket (lo usa el panel) |
| 3000 | Grafana (perfil `observability`) |
| 8883 / 9443 | MQTT/TLS y WSS (perfil `secure`) |

El panel abre `ws://<host>:9001` por defecto; la URL, el usuario y la contraseña son editables.

## 11. Configuración

```yaml
lab:
  mqtt:
    url: tcp://localhost:1883
    topic-root: rfid
    # username / password / ca-cert: solo con el perfil seguro
  readers:                 # un trío (lector + cliente + gateway) por entrada
    - id: reader-01
      host: localhost      # a quién se conecta el cliente LLRP
      port: 5084
      virtual: true        # false = no arrancar el emulador, solo conectar
      antennas: 4
      report-period-ms: 500
      initial-tags: 20
      scenario: entrada-muelle   # opcional, sustituye a initial-tags
  scenarios:               # ver §8
```

**Lector físico** junto a los emulados: una entrada con `virtual: false` y `host: <IP>`, `port: 5084`.
El cliente hace `DELETE_ROSPEC(0)` al conectar, que borra **todas** las ROSpec del lector: nunca
contra producción.

## 12. Perfiles de Docker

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
bash mosquitto/secure/gen-certs.sh          # CA, cert de servidor y contraseñas
docker compose -f docker-compose.yml -f docker-compose.secure.yml up -d
```

Usuarios: `bridge` (escribe lecturas/estado, lee comandos), `panel` (lee todo, escribe comandos),
`observer` (solo lee). El 9001 sigue en claro a propósito, para comparar con el 9443.

Para conectar la app a ese broker: `lab.mqtt.url=ssl://localhost:8883`,
`username=bridge`, `password=bridge-secret`, `ca-cert=mosquitto/certs/ca.crt`.

### Observabilidad

Grafana (http://localhost:3000, anónimo con rol Viewer; admin/`lab`) con el dashboard **RFID Lab**
provisionado como código: lecturas/s por lector, tags únicos, RSSI medio por tag y estado por lector.
Telegraf lee `rfid/+/reads` y `rfid/+/status` y escribe en TimescaleDB usando el **timestamp del
payload**, no el de llegada.

## 13. Pruebas

```bash
mvn test     # 18 tests
```

| Test | Qué demuestra |
|---|---|
| `Sgtin96Test` (3) | el ejemplo GS1, los 7 *partitions*, entrada inválida |
| `LlrpWireFormatTest` (4) | bytes congelados de la spec: cabecera, informe, árbol de ADD_ROSPEC, ida y vuelta |
| `ScenarioDeterminismTest` (2) | misma semilla ⇒ misma secuencia; la línea temporal cambia el campo |
| `ReaderControlsTest` (4) | potencia ⇒ menos tags y peor RSSI; Select filtra; config refleja los mandos |
| `RoSpecStateMachineTest` (1) | las 9 combinaciones (estado × comando) de la máquina de estados LLRP sobre un socket real |
| `LlrpEndToEndTest` (1) | sesión LLRP real por TCP: ROSpec, lecturas, parada |
| `MqttContractTest` (3) | Mosquitto real (Testcontainers, se omite sin Docker): status retained con user properties, request/response con `responseTopic`+`correlationData`, `sim` mueve el campo |

## 14. Límites conocidos

- LLRP 1.0.1 **parcial**: no hay `SET_READER_CONFIG`/`GET_READER_CONFIG`/`GET_READER_CAPABILITIES`
  ni `AccessSpec` en el cable. Potencia y filtro se configuran por MQTT (`sim`) y la memoria de tag
  (TID/USER) no viaja en el informe, porque el subconjunto no tiene parámetro para llevarla.
- Un cliente LLRP y una ROSpec por lector. El lector borra sus ROSpec al desconectar.
- MQTT sin TLS ni auth en el perfil por defecto: `allow_anonymous true`, para `localhost`.
- El panel no valida el JSON antes de publicarlo: es un laboratorio.
- Escribir en un topic del bus desde el panel es libre: no hay ACL salvo en el perfil `secure`.

## 15. Glosario

| Término | Qué es |
|---|---|
| **EPC** | los 96 bits que identifican un artículo concreto |
| **SGTIN-96** | esquema GS1 que empaqueta GTIN + serial en 96 bits |
| **LLRP** | protocolo binario lector↔host: el host pide, el lector informa |
| **ROSpec** | receta de una sesión de inventario |
| **AISpec** | dentro de la ROSpec: qué hace el lector en cada antena |
| **Select** | filtro: el lector ignora los tags que no cumplen |
| **RSSI** | potencia de señal recibida; aquí −90..−30 dBm |
| **QoS** | 0 "a lo que salga", 1 "al menos una vez", 2 "exactamente una" |
| **retained** | el broker guarda el último mensaje del topic y lo entrega al suscribirse |
| **LWT** | *last will*: lo que el broker publica si el cliente desaparece sin avisar |
| **noLocal** | el suscriptor no recibe sus propios mensajes (MQTT 5) |
| **correlationData** | bytes para casar una petición con su respuesta (MQTT 5) |
