"""Publish synthetic Pact and RabbitMQ evidence and verify CCTS verdicts."""

import base64
import json
import os
import time
from urllib.error import HTTPError
from urllib.parse import urlsplit
from urllib.request import Request, urlopen


CCTS = os.environ["CCTS_URL"]
PACT = os.environ["PACT_BROKER_URL"]
RABBIT = os.environ["RABBITMQ_URL"]
VERSION = "1.0.0"
VERSIONS = {"order": VERSION, "payment": VERSION}
FIRST = ("order", "payment", "request-payment")
SECOND = ("payment", "order", "confirm-payment")


def request(method, url, body=None, credentials=None, expected_status=None,
            accept="application/hal+json, application/json"):
    headers = {"Accept": accept}
    data = None
    if body is not None:
        data = json.dumps(body).encode()
        headers["Content-Type"] = "application/json"
    if credentials:
        token = base64.b64encode(":".join(credentials).encode()).decode()
        headers["Authorization"] = "Basic " + token
    try:
        with urlopen(Request(url, data, headers, method=method), timeout=10) as response:
            if expected_status is not None:
                assert response.status == expected_status, (method, url, response.status)
            content = response.read()
            if content and "json" in response.headers.get("Content-Type", ""):
                return json.loads(content)
            return content
    except HTTPError as error:
        if error.code == expected_status:
            return error.read()
        raise AssertionError(f"{method} {url} returned {error.code}: {error.read()!r}") from error


def credentials(prefix):
    user = os.environ.get(prefix + "_USERNAME")
    return (user, os.environ[prefix + "_PASSWORD"]) if user else None


def publish_pact(delivery, consumer_version=VERSION):
    provider, consumer, description = delivery
    pact = {
        "consumer": {"name": consumer},
        "provider": {"name": provider},
        "messages": [
            {"description": description, "contents": {"type": description}, "providerStates": []}
        ],
        "metadata": {"pactSpecification": {"version": "3.0.0"}},
    }
    auth = credentials("PACT_BROKER")
    location = f"{PACT}/pacts/provider/{provider}/consumer/{consumer}/version/{consumer_version}"
    request("PUT", location, pact, auth)
    published = request("GET", location, credentials=auth)
    link = urlsplit(published["_links"]["pb:publish-verification-results"]["href"])
    endpoint = PACT + link.path + ("?" + link.query if link.query else "")
    request("POST", endpoint, {"success": True, "providerApplicationVersion": VERSION}, auth)


def publish_event(run_id, timestamp, delivery):
    provider, consumer, test_id = delivery
    payload = {
        "properties": {
            "headers": {
                "CCTSTimestamp": str(timestamp),
                "provider": provider,
                "consumer": consumer,
                "testCaseId": test_id,
                "runId": run_id,
            },
        },
        "routing_key": "checkout." + test_id,
        "payload": "{}",
        "payload_encoding": "string",
    }
    endpoint = RABBIT + "/api/exchanges/%2F/EXCHANGE_CCTS_ORCHESTRATOR/publish"
    result = request("POST", endpoint, payload, credentials("RABBITMQ"))
    assert result["routed"], result


def wait_for_evidence(run_id, count):
    deadline = time.monotonic() + 30
    while time.monotonic() < deadline:
        if request("GET", CCTS + "/api/v1/evidence?runId=" + run_id)["count"] == count:
            return
        time.sleep(0.25)
    raise AssertionError(f"Timed out waiting for {count} persisted events for {run_id}")


def verify(run_id, passed, failed_stage=None, versions=VERSIONS):
    result = request(
        "POST", CCTS + "/api/v1/verifications", {"runId": run_id, "serviceVersions": versions}
    )
    assert result["id"] and result["runId"] == run_id, result
    assert result["serviceVersions"] == versions and result["passed"] is passed, result
    assert result["documentErrors"] == [], result
    scenario, = result["scenarios"]
    assert scenario["passed"] is passed, result
    if failed_stage:
        assert scenario["stages"][failed_stage] is False, result
        if failed_stage == "CONTRACT_TEST_STAGE":
            assert scenario["stages"]["CONTRACT_RETRIEVAL_STAGE"] is True, result
        if failed_stage == "EVENTLOG_STAGE":
            missing, = scenario["eventErrors"]
            expected_missing = SECOND if run_id == "split-first" else FIRST
            assert (missing["provider"], missing["consumer"], missing["testCaseId"]) == expected_missing, result
    else:
        assert all(scenario["stages"].values()), result
    label = run_id if not failed_stage else f"{run_id} ({failed_stage})"
    print(f"{label}: {'PASS' if passed else 'FAIL as expected'}", flush=True)


def main():
    request("POST", CCTS + "/cleanDB", expected_status=404)
    request("POST", CCTS + "/api/v1/verifications", {"runId": "invalid id"}, expected_status=400)
    request(
        "POST", CCTS + "/api/v1/verifications",
        {"runId": "incomplete", "serviceVersions": {"order": VERSION}}, expected_status=400,
    )
    for delivery in (FIRST, SECOND):
        publish_pact(delivery)

    origin = 1_700_000_000_000
    for run_id, events, passed, failed_stage in (
        ("ordered", ((0, FIRST), (1, SECOND)), True, None),
        ("reversed", ((0, SECOND), (1, FIRST)), False, "PATH_VERIFY_STAGE"),
        ("tied", ((0, FIRST), (0, SECOND)), False, "PATH_VERIFY_STAGE"),
        ("split-first", ((0, FIRST),), False, "EVENTLOG_STAGE"),
        ("split-second", ((1, SECOND),), False, "EVENTLOG_STAGE"),
    ):
        for offset, delivery in events:
            publish_event(run_id, origin + offset, delivery)
        wait_for_evidence(run_id, len(events))
        verify(run_id, passed, failed_stage)

    publish_pact(FIRST, consumer_version="2.0.0")
    verify("ordered", False, "CONTRACT_TEST_STAGE", {"order": VERSION, "payment": "2.0.0"})
    legacy_report = request("POST", CCTS + "/conductCCTSTest", accept="text/plain")
    assert legacy_report.startswith(b"# CCTS TEST REPORT")
    assert b"+ Test result: Failed." in legacy_report


if __name__ == "__main__":
    main()
