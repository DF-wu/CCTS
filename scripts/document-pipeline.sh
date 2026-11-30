#!/bin/sh
set -eu
report=${1:-}
temporary_report=
if [ "$#" -gt 1 ]; then
    echo "Usage: sh scripts/document-pipeline.sh [report.json]" >&2
    exit 2
fi
if [ -n "$report" ]; then
    case "$report" in
        /*) ;;
        *) report="$PWD/$report" ;;
    esac
fi
cd "$(dirname "$0")/.."
project="ccts-document-$$"
compose() {
    docker compose -p "$project" -f docker-compose.yml -f examples/document-pipeline/compose.yml "$@"
}

export CCTS_HTTP_PORT=0 PACT_BROKER_PORT=0 RABBITMQ_PORT=0 RABBITMQ_MANAGEMENT_PORT=0
export CCTS_MODELS_DIR=./examples/document-pipeline/models
export CCTS_RESET_ENABLED=false

cleanup() {
    status=$?
    trap - EXIT HUP INT TERM
    if [ -n "$temporary_report" ]; then rm -f "$temporary_report"; fi
    if [ "$status" -ne 0 ]; then
        compose logs --no-color --tail=40 >&2 || true
    fi
    compose --profile document-pipeline down -v --remove-orphans --rmi local >&2 || {
        if [ "$status" -eq 0 ]; then status=1; fi
    }
    exit "$status"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' HUP TERM

compose --profile document-pipeline build document-experiment >&2
compose up --build --wait --wait-timeout 180 ccts tika >&2
compose --profile document-pipeline run --rm --no-deps -T document-experiment setup >&2
compose up --wait --wait-timeout 180 n8n >&2
if [ -n "$report" ]; then
    temporary_report=$(mktemp "$report.XXXXXX")
    compose --profile document-pipeline run --rm --no-deps -T document-experiment evaluate >"$temporary_report"
    mv "$temporary_report" "$report"
    temporary_report=
else
    compose --profile document-pipeline run --rm --no-deps -T document-experiment evaluate
fi
