"""Measure a live n8n and Tika pipeline using native RabbitMQ messages."""

import hashlib
import json
import os
from pathlib import Path
import sys
import time

from contracts import ContractMismatch, verify_and_publish
from smoke import CCTS, RABBIT, credentials, request, wait_for_evidence


EXCHANGE = "EXCHANGE_CCTS_ORCHESTRATOR"
REQUESTED = "document.parse.requested"
COMPLETED = "document.parse.completed"
APPLICATION_QUEUE = "ccts-document-requests"
OBSERVER_QUEUE = "ccts-document-observer"
N8N = "http://n8n:5678/webhook/ccts-document"
API = RABBIT + "/api"
BINDING_PATH = f"/bindings/%2F/e/{EXCHANGE}/q/"
REQUEST_BODY = "<html><body><p>CCTS document extraction sample 42.</p></body></html>"
EXPECTED_TEXT = "CCTS document extraction sample 42."


def rabbit(method, path, body=None):
    return request(method, API + path, body, credentials("RABBITMQ"))


def bind_application_queue():
    rabbit("POST", BINDING_PATH + APPLICATION_QUEUE, {"routing_key": REQUESTED, "arguments": {}})


def setup():
    for name in (APPLICATION_QUEUE, OBSERVER_QUEUE):
        rabbit("PUT", f"/queues/%2F/{name}", {"durable": True, "auto_delete": False, "arguments": {}})
    bind_application_queue()
    rabbit("POST", BINDING_PATH + OBSERVER_QUEUE,
           {"routing_key": "document.parse.*", "arguments": {}})


def take_messages():
    return rabbit("POST", f"/queues/%2F/{OBSERVER_QUEUE}/get",
                  {"count": 10, "ackmode": "ack_requeue_false", "encoding": "auto"})


def collect(run_id, expected):
    messages = {}
    deadline = time.monotonic() + 30
    while set(messages) != expected and time.monotonic() < deadline:
        for raw in take_messages():
            key = raw["routing_key"]
            headers = raw["properties"]["headers"]
            payload = json.loads(raw["payload"])
            assert key in expected and key not in messages, raw
            assert headers["runId"] == payload["runId"] == run_id, raw
            assert headers["testCaseId"] == key, raw
            messages[key] = {
                "routingKey": key,
                "headers": headers,
                "body": payload,
            }
        if set(messages) != expected:
            time.sleep(0.2)
    assert set(messages) == expected, (run_id, messages)
    wait_for_evidence(run_id, len(expected))
    return messages


def intake(run_id):
    return request("POST", N8N, {"runId": run_id, "html": REQUEST_BODY}, expected_status=202)


def evaluate(run_id, versions, failing_stage=None):
    response = request("POST", CCTS + "/api/v1/verifications",
                       {"runId": run_id, "serviceVersions": versions})
    assert response["id"] and response["runId"] == run_id, response
    assert response["serviceVersions"] == versions and response["documentErrors"] == [], response
    scenario, = response["scenarios"]
    expected_pass = failing_stage is None
    assert response["passed"] is expected_pass and scenario["passed"] is expected_pass, response
    if failing_stage:
        assert scenario["stages"][failing_stage] is False, response
        assert scenario["stages"]["CONTRACT_RETRIEVAL_STAGE"], response
        if failing_stage == "EVENTLOG_STAGE":
            assert any(error["testCaseId"] == COMPLETED for error in scenario["eventErrors"]), response
        if failing_stage == "CONTRACT_TEST_STAGE":
            assert scenario["stages"]["PATH_VERIFY_STAGE"], response
    else:
        assert len(scenario["stages"]) == 6 and all(scenario["stages"].values()), response
    return response


def native_observation(run_id):
    intake(run_id)
    messages = collect(run_id, {REQUESTED, COMPLETED})
    assert messages[REQUESTED]["body"] == {"runId": run_id, "html": REQUEST_BODY}, messages
    assert messages[COMPLETED]["body"] == {"runId": run_id, "text": EXPECTED_TEXT}, messages
    return messages


def record(label, messages, report):
    print(f"{label}: {'PASS' if report['passed'] else 'FAIL as expected'}", file=sys.stderr, flush=True)
    return {"case": label, "events": list(messages.values()), "report": report}


def version_digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def run(report_output):
    here = Path(__file__).parent
    inputs = [
        here / name
        for name in ("Dockerfile", "compose.yml", "contracts.py", "requirements.txt", "run.py")
    ]
    inputs += sorted(here.glob("models/*.yaml"))
    inputs += sorted(here.glob("workflows/*"))
    input_digests = {
        str(path.relative_to(here)): version_digest(path)
        for path in inputs if path.is_file()
    }
    experiment_version = hashlib.sha256(json.dumps(input_digests, sort_keys=True).encode()).hexdigest()
    versions = {service: experiment_version for service in ("document-intake", "document-extractor", "result-client")}
    results = []

    # A consumer-authored expectation is independent of the messages observed at runtime.
    run_id = "observed-1"
    expected_request = {"runId": run_id, "html": REQUEST_BODY}
    expected_result = {"runId": run_id, "text": EXPECTED_TEXT}
    first = native_observation(run_id)
    observed_request = first[REQUESTED]["body"]
    observed_result = first[COMPLETED]["body"]
    verify_and_publish(expected_request, expected_result, observed_request, observed_result, versions)
    results.append(record(run_id, first, evaluate(run_id, versions)))

    for run_id in ("observed-2", "observed-3"):
        observed = native_observation(run_id)
        results.append(record(run_id, observed, evaluate(run_id, versions)))

    # Disconnect the application route. The observer and CCTS bindings remain intact.
    rabbit("DELETE", BINDING_PATH + APPLICATION_QUEUE + "/" + REQUESTED)
    try:
        assert not rabbit("GET", BINDING_PATH + APPLICATION_QUEUE)
        run_id = "unrouted"
        intake(run_id)
        observed = collect(run_id, {REQUESTED})
        assert not take_messages(), "Unexpected message on the unrouted pipeline"
        assert request("GET", CCTS + "/api/v1/evidence?runId=" + run_id)["count"] == 1
        results.append(record(run_id, observed, evaluate(run_id, versions, "EVENTLOG_STAGE")))
    finally:
        bind_application_queue()

    # Keep the real messages and change only the consumer contract and version selection.
    negative_versions = {**versions, "document-extractor": experiment_version + "-mismatch",
                         "result-client": experiment_version + "-mismatch"}
    incompatible_result = {**expected_result, "text": "Text required by an incompatible consumer."}
    try:
        verify_and_publish(expected_request, incompatible_result, observed_request, observed_result,
                           negative_versions)
    except ContractMismatch:
        results.append(record("contract-mismatch", first,
                              evaluate("observed-1", negative_versions, "CONTRACT_TEST_STAGE")))
    else:
        raise AssertionError("The Pact verifier accepted an incompatible result")

    print(json.dumps({
        "experiment": "n8n and Apache Tika document extraction",
        "inputSha256": input_digests,
        "cases": results,
    }, indent=2), file=report_output)


if __name__ == "__main__":
    action, = sys.argv[1:]
    if action == "setup":
        setup()
    elif action == "evaluate":
        # Pact's native verifier writes diagnostics directly to stdout.
        with os.fdopen(os.dup(sys.stdout.fileno()), "w", encoding="utf-8") as report_output:
            os.dup2(sys.stderr.fileno(), sys.stdout.fileno())
            run(report_output)
    else:
        sys.exit("Expected setup or evaluate")
