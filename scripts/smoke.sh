#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
project="ccts-smoke-$$"

export CCTS_HTTP_PORT=0 PACT_BROKER_PORT=0 RABBITMQ_PORT=0 RABBITMQ_MANAGEMENT_PORT=0
export CCTS_MODELS_DIR=./examples/checkout
export CCTS_RESET_ENABLED=false

cleanup() {
    status=$?
    trap - EXIT HUP INT TERM
    if [ "$status" -ne 0 ]; then
        docker compose -p "$project" logs --no-color --tail=100 >&2 || true
    fi
    docker compose -p "$project" down -v --remove-orphans --rmi local || {
        if [ "$status" -eq 0 ]; then status=1; fi
    }
    exit "$status"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' HUP TERM

docker compose -p "$project" up --build --wait --wait-timeout 180
docker compose -p "$project" --profile smoke run --rm --no-deps smoke
