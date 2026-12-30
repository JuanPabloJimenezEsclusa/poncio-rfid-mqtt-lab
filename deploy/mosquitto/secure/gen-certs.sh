#!/usr/bin/env bash
# Genera CA, cert de servidor (CN=localhost, SAN DNS:localhost,IP:127.0.0.1) y passwd para mosquitto seguro.
# Idempotente: se puede re-ejecutar; sobrescribe ficheros previos.
# Requiere: openssl (local), docker (para mosquitto_passwd).
set -euo pipefail

BASE_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
CERTS_DIR="${BASE_DIR}/../certs"
PASSWD_FILE="${BASE_DIR}/passwd"

mkdir -p "${CERTS_DIR}"

# 1) CA
if [[ ! -f "${CERTS_DIR}/ca.key" || ! -f "${CERTS_DIR}/ca.crt" ]]; then
  echo "[gen-certs] Generando CA..."
  openssl genrsa -out "${CERTS_DIR}/ca.key" 2048
  openssl req -x509 -new -nodes -key "${CERTS_DIR}/ca.key" -sha256 -days 3650 \
    -subj "/CN=rfid-mqtt-ca" -out "${CERTS_DIR}/ca.crt"
else
  echo "[gen-certs] CA ya existe, se omite."
fi

# 2) Server key + CSR con SAN
openssl genrsa -out "${CERTS_DIR}/server.key" 2048
cat > "${CERTS_DIR}/server.csr.cnf" <<'EOF'
[req]
default_bits = 2048
prompt = no
default_md = sha256
distinguished_name = dn
req_extensions = san
[dn]
CN = localhost
[san]
subjectAltName = @alt_names
[alt_names]
DNS.1 = localhost
IP.1 = 127.0.0.1
EOF
openssl req -new -key "${CERTS_DIR}/server.key" -out "${CERTS_DIR}/server.csr" -config "${CERTS_DIR}/server.csr.cnf"

# 3) Firmar cert de servidor con la CA (serial dentro de certs/, no en $HOME)
rm -f "${CERTS_DIR}/server.crt"
openssl x509 -req -in "${CERTS_DIR}/server.csr" -CA "${CERTS_DIR}/ca.crt" -CAkey "${CERTS_DIR}/ca.key" \
  -CAcreateserial -CAserial "${CERTS_DIR}/ca.srl" -out "${CERTS_DIR}/server.crt" -days 825 -sha256 \
  -extfile "${CERTS_DIR}/server.csr.cnf" -extensions san

# 4) passwd con mosquitto_passwd via docker (evita depender de mosquitto local)
echo "[gen-certs] Generando passwd con docker..."
docker run --rm -v "${BASE_DIR}:/w" eclipse-mosquitto:2 \
  mosquitto_passwd -b -c /w/passwd bridge bridge-secret
docker run --rm -v "${BASE_DIR}:/w" eclipse-mosquitto:2 \
  mosquitto_passwd -b /w/passwd panel panel-secret
docker run --rm -v "${BASE_DIR}:/w" eclipse-mosquitto:2 \
  mosquitto_passwd -b /w/passwd observer observer-secret

# 5) Permisos restrictivos
chmod 600 "${CERTS_DIR}/ca.key" "${CERTS_DIR}/server.key" "${CERTS_DIR}/server.crt" "${CERTS_DIR}/ca.crt" "${PASSWD_FILE}" 2>/dev/null || true

echo "---"
echo "Listo. Ficheros generados en:"
echo "  ${CERTS_DIR}/ca.crt, ca.key, server.crt, server.key"
echo "  ${PASSWD_FILE}"
echo ""
echo "Para levantar el perfil seguro:"
echo "  docker compose -f docker-compose.yml -f docker-compose.secure.yml up -d"
echo ""
echo "NOTA: Añade deploy/mosquitto/certs/ y deploy/mosquitto/secure/passwd a .gitignore (son secretos generados)."