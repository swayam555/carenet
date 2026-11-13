#!/bin/bash
# One PostgreSQL server, one database and one login per service: a service can only reach its own data.
set -euo pipefail
for svc in auth patients billing analytics notifications; do
  psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres <<SQL
CREATE ROLE ${svc}_svc LOGIN PASSWORD '${CARENET_DB_PASSWORD}';
CREATE DATABASE ${svc} OWNER ${svc}_svc;
REVOKE ALL ON DATABASE ${svc} FROM PUBLIC;
SQL
done
