-- Observabilidad RFID: esquema TimescaleDB idempotente
-- Ejecutar al arrancar timescaledb (docker-entrypoint-initdb.d)

-- Extensión TimescaleDB
CREATE EXTENSION IF NOT EXISTS timescaledb;

-- Tabla de lecturas RFID
CREATE TABLE IF NOT EXISTS reads (
  ts          timestamptz NOT NULL,   -- timestamp del payload (ISO 8601)
  reader      text        NOT NULL,   -- readerId
  epc         text        NOT NULL,   -- EPC del tag
  uri         text,                   -- URI SGTIN-96 (null si el EPC no es SGTIN)
  antenna     int         NOT NULL,   -- antena
  rssi        int         NOT NULL,   -- RSSI en dBm
  seen_count  int         NOT NULL    -- veces visto en la ronda
);

-- Convertir en hypertable (particionada por tiempo)
SELECT create_hypertable('reads', 'ts', if_not_exists => TRUE);

-- Índice compuesto para consultas frecuentes: lector + tag + tiempo descendente
CREATE INDEX IF NOT EXISTS idx_reads_reader_epc_ts_desc
  ON reads (reader, epc, ts DESC);

-- Tabla de estado de lectores
CREATE TABLE IF NOT EXISTS status (
  ts      timestamptz NOT NULL,   -- timestamp del payload
  reader  text        NOT NULL,   -- readerId
  state   text        NOT NULL,   -- CONNECTED | INVENTORY_RUNNING | ...
  detail  text        NOT NULL    -- detalle libre
);

-- Hypertable para status (opcional, útil si hay mucho histórico)
SELECT create_hypertable('status', 'ts', if_not_exists => TRUE);

-- Índice para consultar último estado por lector
CREATE INDEX IF NOT EXISTS idx_status_reader_ts_desc
  ON status (reader, ts DESC);