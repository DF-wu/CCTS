# Model, evidence, and HTTP API

Run the [checkout example](reproduction.md) first. To connect your own system, mount a CCTS model, publish versioned message contracts and provider results to Pact Broker, then publish the observed event metadata to RabbitMQ. Request verification after the workload finishes and all expected events reach CCTS.

## Model

CCTS reads YAML from the configured document location. With Compose, put the models for one evaluation together in a directory and set `CCTS_MODELS_DIR` to its path. Include only the models you intend to evaluate. Use one YAML object per file. The example below matches the [checkout model](../examples/checkout/checkout.yaml).

```yaml
CCTSVersion: "0.12"
title: Checkout confirmation
startAt: Checkout opened
states:
  - stateName: Checkout opened
    nextState:
      stateName: Payment requested
      provider: order
      consumer: payment
      testCaseId: request-payment
  - stateName: Payment requested
    nextState:
      stateName: Checkout confirmed
      provider: payment
      consumer: order
      testCaseId: confirm-payment
  - stateName: Checkout confirmed
    end: true
```

- Required top-level keys are `CCTSVersion`, `title`, `startAt`, and `states`. Titles must be unique across the loaded files. `CCTSVersion` describes the model format and historically used the quoted string `"0.12"`.
- Each state has a unique `stateName`, optional `comment`, and an optional Boolean `end` that defaults to `false`. A nonterminal state has either one `nextState` or a nonempty `options` list of transitions. A terminal state has `end: true` and no outgoing transitions.
- Each transition has a target `stateName`, a `provider`, a `consumer`, and a `testCaseId` equal to the Pact interaction description. Names and IDs are case-sensitive and nonblank. The provider of a succeeding transition must match the consumer of the transition that precedes it.
- All states must be reachable from `startAt`. Targets must exist, cycles are invalid, and the graph must have at least one nonempty path to a terminal state.
- Each model is limited to 256 states, 2,048 transitions, 1,024 complete paths, and 262,144 YAML code points. Duplicate mapping keys, YAML aliases (scalar or collection), and custom YAML tags are rejected. Replace an alias such as `*service` with its literal value. Quote it as `'*service'` only if the name itself starts with an asterisk.
- Each evaluation accepts up to 16 model files and 1 MiB of combined UTF-8 YAML. The estimated report budget is 8 MiB across all models. Model names and transition identifiers cannot contain NUL characters.

## Pact evidence

For each directed pair, publish a Pact message contract from the consumer and run the provider verifier against that pact. Set the consumer version at publication and the provider version when publishing the verification result. The v1 API selects the versions you supply. The broker must contain both the exact interaction description and successful compatibility evidence for that version pair. Use the same participant spelling in the YAML, Pact files, and event headers. [Publishing pacts](https://docs.pact.io/pact_broker/publishing_and_retrieving_pacts) · [Provider verification results](https://docs.pact.io/pact_broker/advanced_topics/provider_verification_results)

The matrix result must identify a verification resource for that same provider and consumer. CCTS extracts the Pact content hash from the [Broker verification path](https://github.com/pact-foundation/pact_broker/blob/master/lib/pact_broker/api/pact_broker_urls.rb#L140-L177) and retrieves that content from the configured Broker. It does not follow the advertised host. A missing or malformed verification link cannot pass the contract test, even if the interaction exists in the consumer's published pact.

## RabbitMQ evidence

Publish the observed messages to the durable topic exchange `EXCHANGE_CCTS_ORCHESTRATOR` in the configured virtual host. CCTS declares the exchange and binds its `EventLog` queue with `#`. Participating services declare their own application queues and bindings. Attach these metadata headers to each observed message or to a copy routed into an isolated test broker.

| Header | Value |
| --- | --- |
| `CCTSTimestamp` | Nonnegative, producer-recorded Unix epoch milliseconds, as an AMQP integer or decimal string |
| `provider` | Exact model provider name |
| `consumer` | Exact model consumer name |
| `testCaseId` | Exact model transition interaction description |
| `runId` | Evidence batch ID for v1. Use 1–128 ASCII letters, digits, periods, underscores, or hyphens, starting with a letter or digit. IDs are case-sensitive. |
| `timeSequenceLabel` | Optional historical integer metadata. Path ordering uses `CCTSTimestamp`. |

Allocate a fresh `runId` for each evaluation batch and attach it only to observations for that batch. The same batch can include several executions when the evaluation needs coverage of alternate modeled paths. Each path needs an ordered subsequence of matching `provider`, `consumer`, and `testCaseId` records in that batch. Strictly increasing timestamps are required within the subsequence. Two records with equal timestamps cannot establish the order of two consecutive steps. Evidence between steps may be unrelated.

Producer timestamps express the order supplied by instrumentation. Use synchronized clocks or a test harness that assigns coherent timestamps. The verifier does not observe consumer execution or validate payloads from the event headers. Pact verification supplies separate message contract evidence.

## Multiple models in one request

CCTS reads the selected run once and looks up each directed service pair once per evaluation. Models that share a pair use the same Pact result, including a failed lookup. Each scenario still reports only its own pairs, interactions and paths. A later request reads fresh evidence, even for the same `runId`.

For example, suppose two models require `request` and `retry` respectively on the same order-to-payment route. Both events are present but the verified Pact lists only `request`. The second model fails the interaction check and the overall verdict is false. CCTS cannot combine two different Pact revisions for that pair to pass the evaluation. [Executable example](../src/test/java/tw/dfder/ccts/services/SystemStarterTest.java)

## HTTP calls

The default Compose URL is `http://127.0.0.1:58080`. Set `CCTS_URL` in the examples below if your environment uses another address. For an interactive run with the checkout fixture, seed a fresh persistent Compose stack as described in [Reproduction](reproduction.md#inspect-a-returned-report).

```sh
CCTS_URL=http://127.0.0.1:58080
curl --fail-with-body "$CCTS_URL/actuator/health"
curl --fail-with-body "$CCTS_URL/api/v1/evidence?runId=ordered"
```

The evidence endpoint returns an object such as `{"runId":"ordered","count":2}`. Wait until the expected observations have arrived before evaluating. The count includes every persisted record with that ID. Confirm the workload completed and published the expected observations before treating the count as a completion signal.

```sh
curl --fail-with-body -X POST "$CCTS_URL/api/v1/verifications" \
  -H 'Content-Type: application/json' \
  -d '{"runId":"ordered","serviceVersions":{"order":"1.0.0","payment":"1.0.0"}}'
```

Supply a version for every evaluated Pact participant. The version map accepts up to 500 entries, with nonblank participant and version strings of up to 255 characters each. A completed evaluation returns HTTP `200` for a passing or failing verdict. CI callers should check `passed` in the response body. A malformed request, invalid run ID, or missing service version for a valid model returns HTTP `400`.

| Response field | Meaning |
| --- | --- |
| `id` | Persisted evaluation identifier |
| `runId` | Evidence batch selected by the request |
| `serviceVersions` | Participant versions supplied for the evaluation |
| `passed` | Overall verdict across all loaded models |
| `documentErrors` | Preparation failures such as a document that did not parse, with `file`, `code`, and `detail` |
| `scenarios` | Per-model results with `title`, `passed`, Boolean `stages`, `documentCodes`, `pathModelCodes`, `pathResults`, `contractResults`, `eventErrors`, and `contractErrors` |

The arrays `eventErrors` and `contractErrors` identify individual transitions whose event evidence or Pact interaction check failed. Each entry has `targetState`, `provider`, `consumer`, `testCaseId`, and `code`. `pathResults` contains ordering outcomes and `contractResults` contains compatibility outcomes by service pair. A false stage flag can indicate a failure or a skipped stage. Save the returned JSON alongside your CI artifacts. Calling the endpoint again creates a new evaluation against the configured models and evidence available at the time.

## Legacy calls

| Request | Behavior |
| --- | --- |
| `POST /conductCCTSTest` | Runs an unscoped evaluation and returns the thesis-era Markdown report. Only events without a run ID contribute. Pact selection uses the legacy default. |
| `POST /cleanDB` | Deletes event logs and the historical document collection when `CCTS_RESET_ENABLED=true`. Returns `404` by default. Enable only for disposable databases. |

Completed evaluations, including prepared-document failures, are persisted. Invalid API requests return before an evaluation is stored. The mutation endpoints belong on a trusted network. See [Operations](operations.md) for deployment and retention.
