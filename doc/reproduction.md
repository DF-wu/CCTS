# Reproduce CCTS experiments

## Run the document extraction experiment

```sh
sh scripts/document-pipeline.sh document-pipeline.json
```

The runner drives a live n8n and Apache Tika workflow and collects the messages published through RabbitMQ. It publishes Pact verification outcomes to the broker and checks CCTS reports for three successful executions, a missing delivery and an incompatible version pair. The JSON output includes the observed events and CCTS verdicts. GitHub Actions uploads the same report as the `document-pipeline` artifact. [Document extraction experiment](document-pipeline.md)

## Run the checkout example

From the repository root, with Docker and its Compose plugin running:

```sh
sh scripts/smoke.sh
```

The script creates a disposable Compose project. It builds CCTS and starts RabbitMQ, MongoDB, Pact Broker, and PostgreSQL, then publishes synthetic Pact and event evidence and calls the run-scoped HTTP API. It checks each expected verdict and removes the test stack and volumes on exit. The first run needs network access to download images and Maven dependencies.

The model contains two steps. `order` sends `request-payment` to `payment`, then `payment` sends `confirm-payment` to `order`. The script uses separate evidence batch IDs to compare the cases below.

| Evidence or change | Expected verdict | What the comparison checks |
| --- | --- | --- |
| Both events, increasing timestamps, verified version pair | Pass | The same evaluation accepts static, Pact, and event evidence. |
| Both events in reversed timestamp order | Fail | Event presence alone does not satisfy the model. |
| Both events with the same timestamp | Fail | Equal timestamps cannot establish a strict sequence. |
| One event in each of two evidence batches | Fail | Verification cannot combine records from separate run IDs. |
| Valid event sequence with a provider version lacking Pact evidence | Fail | Verification requires compatible versions as well as the event sequence. |

The demo records synthetic provider outcomes for its fixtures. A real service should publish Pact verification outcomes from its provider CI job. The script also checks invalid requests and confirms that legacy reset returns `404` under the default configuration. [Fixture and assertions](../scripts/smoke.py)

### Inspect a returned report

Run the fixtures once in a fresh, explicitly named project. This stores the evidence so you can request or compare additional reports. If a published port is already in use, override that port as described in [Operations](operations.md#configuration) and update the API URL in the example.

```sh
docker compose -p ccts-inspect up --build --wait
docker compose -p ccts-inspect --profile smoke run --rm --no-deps smoke
curl --fail-with-body -X POST http://127.0.0.1:58080/api/v1/verifications \
  -H 'Content-Type: application/json' \
  -d '{"runId":"ordered","serviceVersions":{"order":"1.0.0","payment":"1.0.0"}}' \
  -o checkout-report.json
```

Expect `"passed":true` and all scenario stages to pass. Replacing `ordered` with `reversed` or `tied` should return `"passed":false` and a failing `PATH_VERIFY_STAGE`. Keep the report for comparison. Remove this project's data after inspection with `docker compose -p ccts-inspect down --volumes`. See [API](api.md) for the response fields and [Operations](operations.md) for lifecycle and configuration.

## Record a run for independent review

Keep the CCTS Git commit, container image digests, Compose and architecture versions, model files, Pact participants and exact app versions, provider outcomes, run IDs, event metadata and timestamps, and returned JSON verdicts together. Capture the workload and how timestamp order was established. Use a fresh database and broker for each independent repetition, or use fresh run IDs and separate versions in an isolated test deployment. Check the response diagnostics as well as the final Boolean.

Suggested controls for an extended experiment include replaying the same fixture on the same commit, adding unrelated events to the batch, and testing a graph with two branches. For each condition, describe the model, the evidence you supplied, the expected diagnostic, and the observed result. Repeating the checkout example establishes behavior on a small controlled scenario. Evaluating adoption, generality, clock behavior, or throughput requires data from the target workloads.

## Original PDVPS case study

The 2022 master's thesis, *Study on Contract Testing and End-to-End Testing for Event-driven Microservice Systems*, describes an evaluation on PDVPS. Its catalog records document and reference errors, missing contract tests and provider verification, missing event records and invalid event compositions, and a passing case. The catalog lists an electronic thesis and requires sign-in for download. The thesis and its companion APSEC paper have separate bibliographic records. [National Central Library thesis](https://hdl.handle.net/11296/2qgj97) · [APSEC paper](https://doi.org/10.1109/APSEC57359.2022.00064)

### Public source snapshots

The commit references below pin the upstream artifacts available for inspection. They establish what was published in source control. The exact deployed binaries, original Pact Broker state, and mapping from individual archived events to experiment runs are additional evidence needed for a matching historical rerun.

| Artifact | Public snapshot | Material |
| --- | --- | --- |
| CCTS at defense date | [`ed2dd1d`](https://github.com/DF-wu/CCTS/tree/ed2dd1d68160f2129443fa286394be4f7ad0f22f) | July 1, 2022 CCTS source and PDVPS models |
| CCTS MongoDB export | [`54220e2`](https://github.com/DF-wu/CCTS/tree/54220e2436601a59f3171b9f5556bdae85899aeb/database_dump) | Preserved event records and historical reports |
| CCTS models before modernization | [`4859479`](https://github.com/DF-wu/CCTS/tree/48594797deb377af1ee8fc57139708fc28368c12/src/main/resources) | PDVPS scenarios, including the inactive YAML test cases |
| Orchestrator | [`87f43d5`](https://github.com/DF-wu/CCTS_poc_orchestrator/tree/87f43d5317aa57033a0585131d65d0c0694fd40a) | Application and the three outgoing-message pair contracts |
| Payment | [`e0a2f6b`](https://github.com/DF-wu/CCTS_poc_payment/tree/e0a2f6baac639e4be94486fda84c319d2d2ffef2) | Application and payment response contract |
| Points | [`76a4176`](https://github.com/DF-wu/CCTS_poc_points/tree/76a4176bf80dc41815a6e0135c05425a54b780de) | Application and points response contract |
| Logging | [`84a0d37`](https://github.com/DF-wu/CCTS_poc_logging/tree/84a0d374d2cf5343f08d7f60d064dcbb27a27cd0) | Application and logging response contract |

`database_dump/EventLogs.json` contains 18 records for 13 distinct interaction identifiers. These records predate the run ID field. `CCTSTest.json` contains 207 report objects with mixed outcomes and five objects without an overall verdict field. The archived `CCTSResult.json` is empty. The exported report objects represent the historical tool's outputs, with their original document versions and diagnostics.

### Historical replay

1. Choose a historical model and outcome to examine. Read the original YAML and the archived report together. Compare the modeled defect and diagnostic before associating a fixture with a thesis subsection. In the final thesis, Table 5 labels T-02 as a cyclic-reference case. The archived Git fixture labeled T-02 describes disconnected services. The T-07 model includes a double space in the target `Payment  processed`. Record any corrections in a separate copy of the original fixture. [Thesis record](https://hdl.handle.net/11296/2qgj97) · [Archived T-02 YAML](https://github.com/DF-wu/CCTS/blob/48594797deb377af1ee8fc57139708fc28368c12/src/main/resources/inactiveDocument/PDVPS_saga_fail_CCTS-T-02.yaml)
2. Start a private broker and isolated CCTS stack. Historical PoC scripts and profiles reference external endpoints. Configure all dependencies locally before running a historical process. The old event export can be inspected as JSON without contacting any dependency.
3. For a static comparison, copy one historical YAML model to the mounted document directory and send an evaluation request. Inspect document and graph diagnostics. Dynamic phases need the additional evidence described below.
4. For a dynamic replay, publish the PoC contracts and rerun the corresponding provider verification jobs against explicit app versions, or restore a matching archived broker snapshot if you obtain one. Record which source revisions and results you used. The Pact file supplies the assertions. The published provider result supplies compatibility evidence.
5. If you can establish which archived events belong to the same workload, route copies into the isolated exchange with a documented run ID. Map `timeStamp` to `CCTSTimestamp`, `providerName` to `provider`, and `consumerName` to `consumer`, retaining `testCaseId`. Without provenance for run assignment, treat the result as a replay of the exported evidence batch.
6. Compare diagnostics to the archived reports and explain differences in parser behavior, path rules, and version selection. For a fresh rerun of the PDVPS study, the pinned orchestrator sends the initial payment request through `POST /start` with string fields `isValid` and `price`. Record the workload inputs, broker verification evidence, source revisions, and emitted events at collection time. [Orchestrator source](https://github.com/DF-wu/CCTS_poc_orchestrator/blob/87f43d5317aa57033a0585131d65d0c0694fd40a/src/main/java/tw/dfder/ccts_poc_orchestrator/controller/Orchestrator.java#L32)
