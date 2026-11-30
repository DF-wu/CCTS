#!/bin/sh
set -eu

# Import an encrypted n8n credential from the disposable broker's runtime configuration.
credential_file=$(mktemp)
trap 'rm -f "$credential_file"' EXIT
node - "$credential_file" <<'NODE'
const fs = require('node:fs');
const credential = {
  id: 'cctsDocumentRabbit',
  name: 'CCTS experiment RabbitMQ',
  type: 'rabbitmq',
  data: {
    hostname: 'rabbitmq',
    port: 5672,
    username: process.env.RABBITMQ_USERNAME,
    password: process.env.RABBITMQ_PASSWORD,
    vhost: '/',
    ssl: false
  }
};
fs.writeFileSync(process.argv[2], JSON.stringify([credential]));
NODE

n8n import:credentials --input="$credential_file"
rm -f "$credential_file"
n8n import:workflow --input=/experiment/intake.json
n8n import:workflow --input=/experiment/extractor.json
n8n publish:workflow --id=cctsDocumentIntake
n8n publish:workflow --id=cctsDocumentExtractor
exec n8n start
