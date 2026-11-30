"""Verify independently specified Pact messages against captured RabbitMQ bodies."""

import base64
import json
import os
from pathlib import Path
from tempfile import TemporaryDirectory
from urllib.parse import quote, urlencode
from urllib.request import Request, urlopen

from pact import Pact, Verifier


class ContractMismatch(AssertionError):
    """Pact found a payload mismatch and the exact failed result was published."""


def verify_and_publish(expected_request, expected_result, observed_request, observed_result, versions):
    broker = os.environ["PACT_BROKER_URL"].rstrip("/")
    username = os.environ["PACT_BROKER_USERNAME"]
    password = os.environ["PACT_BROKER_PASSWORD"]
    auth = base64.b64encode(f"{username}:{password}".encode()).decode()
    headers = {"Authorization": f"Basic {auth}"}
    requests = (
        ("document-intake", "document-extractor", "document.parse.requested",
         expected_request, observed_request),
        ("document-extractor", "result-client", "document.parse.completed",
         expected_result, observed_result),
    )
    for provider, consumer, description, expected, observed in requests:
        provider_version, consumer_version = versions[provider], versions[consumer]
        pact_url = f"{broker}/pacts/provider/{provider}/consumer/{consumer}/version/{quote(consumer_version, safe='')}"
        pact = Pact(consumer, provider).with_specification("V3")
        pact.upon_receiving(description, "Async").with_body(json.dumps(expected), "application/json")
        with TemporaryDirectory() as directory:
            pact.write_file(directory)
            payload = Path(directory, f"{consumer}-{provider}.json").read_bytes()
        put = Request(
            pact_url, data=payload, headers=headers | {"Content-Type": "application/json"}, method="PUT",
        )
        with urlopen(put, timeout=10) as response:
            response.read()

        verifier = (
            Verifier(provider)
            .message_handler({description: {
                "contents": json.dumps(observed).encode(),
                "content_type": "application/json",
            }})
            .add_source(pact_url, username=username, password=password)
            .set_publish_options(provider_version)
            .set_error_on_empty_pact()
            .set_coloured_output(enabled=False)
        )
        try:
            verifier.verify()
        except RuntimeError as error:
            if _has_body_mismatch(verifier.results) and _published_result(
                broker, headers, provider, consumer, provider_version, consumer_version
            ) is False:
                raise ContractMismatch(f"{provider} output for {description} differs from the Pact") from error
            raise
        if _published_result(broker, headers, provider, consumer, provider_version, consumer_version) is not True:
            raise RuntimeError(f"Pact Broker has no successful verification for {provider} -> {consumer}")


def _has_body_mismatch(results):
    return any(
        mismatch.get("type") == "BodyMismatch"
        for error in results.get("errors", ())
        for mismatch in error.get("mismatch", {}).get("mismatches", ())
    )


def _published_result(broker, headers, provider, consumer, provider_version, consumer_version):
    selectors = [
        ("latestby", "cvpv"),
        ("q[][pacticipant]", consumer),
        ("q[][version]", consumer_version),
        ("q[][pacticipant]", provider),
        ("q[][version]", provider_version),
    ]
    request = Request(
        f"{broker}/matrix?{urlencode(selectors)}",
        headers=headers | {"Accept": "application/hal+json"},
    )
    with urlopen(request, timeout=10) as response:
        matrix = json.load(response)["matrix"]

    matching = [
        (row.get("verificationResult") or {}).get("success")
        for row in matrix
        if not row.get("ignored", False)
        and (row["provider"]["name"], row["provider"]["version"]["number"]) == (provider, provider_version)
        and (row["consumer"]["name"], row["consumer"]["version"]["number"]) == (consumer, consumer_version)
    ]
    if len(matching) == 1:
        return matching[0]
    return None
