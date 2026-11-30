# Document extraction experiment

This experiment evaluates a running document workflow. An n8n webhook receives an HTML fixture. One workflow publishes an extraction request to RabbitMQ. A second workflow consumes it, extracts text through Apache Tika, and publishes the result to RabbitMQ. CCTS evaluates the two observed deliveries and the compatibility evidence published by Pact. [Intake workflow](../examples/document-pipeline/workflows/intake.json) · [Extraction workflow](../examples/document-pipeline/workflows/extractor.json)

## Run it

From the repository root, run the script with Docker and the Compose plugin available.

```sh
sh scripts/document-pipeline.sh document-pipeline.json
```

If you omit the filename, the script prints the JSON report to standard output. It writes progress and the verdict of each case to standard error. The first run downloads the container images and build dependencies. The Compose project uses n8n 2.47.7 and Apache Tika 4.2.0 images pinned by digest. It installs the pinned Pact Python dependencies in the experiment image and imports the n8n workflows at startup. The script selects temporary loopback host ports for published services and uses the Compose network for n8n and Tika. On exit, it removes the project containers, volumes, and locally built images. [Launcher](../scripts/document-pipeline.sh) · [Compose configuration](../examples/document-pipeline/compose.yml) · [Python dependencies](../examples/document-pipeline/requirements.txt)

GitHub Actions runs the same experiment. Open the **CI** workflow run and download the `document-pipeline` artifact to inspect the report from that run. [CI workflow](../.github/workflows/ci.yml)

## How the experiment collects evidence

1. The runner posts a fixed HTML sample and a `runId` to the n8n intake webhook. The intake uses the RabbitMQ node to publish `document.parse.requested` and returns HTTP `202`.
2. The extractor uses the RabbitMQ Trigger node to consume the request from the application queue. It sends the HTML to Tika at `/tika/text` and uses the RabbitMQ node to publish `document.parse.completed` with the trimmed text. [n8n RabbitMQ Trigger](https://docs.n8n.io/integrations/builtin/trigger-nodes/n8n-nodes-base.rabbitmqtrigger/) · [Tika Server 4.2](https://tika.apache.org/docs/4.2.x/using-tika/server/index.html)
3. The observation queue captures copies of the native publications. The runner checks the routing keys, correlation IDs and exact payloads, waits for CCTS to persist the expected observations, then requests the report against the two-transition model. The result client is a modeled Pact consumer represented by the experiment runner. [Runner](../examples/document-pipeline/run.py) · [Model](../examples/document-pipeline/models/extraction.yaml)
4. The runner uses Pact Python to create V3 asynchronous message contracts from separately specified consumer expectations and verify them against the captured bodies of the first positive run. The verifier publishes its results with explicit app versions. The runner confirms the matching Pact Broker matrix records and supplies those versions to CCTS. [Pact verification code](../examples/document-pipeline/contracts.py)

## Read the results

The report includes `inputSha256` for the model, workflows and other experiment inputs. Each item in `cases` contains the case label, the observed routing keys, headers and bodies, and the CCTS response. The positive cases use the same version selection, derived from those input digests. [Response fields](api.md#http-calls)

| Case | Expected evidence and verdict | Thesis correspondence |
| --- | --- | --- |
| `observed-1`, `observed-2`, `observed-3` | Each request produces the requested and completed events, with the expected extracted text and all six CCTS stages passing. | §4-3-7, a case that passes all checks |
| `unrouted` | The runner removes the application queue binding and leaves the observation and CCTS bindings in place. The intake event arrives, the completion is absent, and `EVENTLOG_STAGE` fails. | §4-3-5, missing or incorrectly produced event records |
| `contract-mismatch` | Pact rejects a consumer expectation that changes the required text and publishes the failed verification. CCTS evaluates the same `observed-1` events under the alternate version selection. `PATH_VERIFY_STAGE` passes and `CONTRACT_TEST_STAGE` fails. | §4-3-4, incomplete or unsuccessful service contract verification |

The evidence flow follows the method in thesis §3-2. These cases exercise the same types of assertions on the document pipeline. The original evaluation used PDVPS. [Thesis record](https://hdl.handle.net/11296/2qgj97) · [Historical artifact](reproduction.md#original-pdvps-case-study)

## Scope of the results

The three positive requests repeat the same small HTML fixture on one container stack. The Pact verifier receives captured bodies from the first positive request. Subsequent positive requests each check their own bodies and event sequences and reuse the verified pair versions. CCTS checks the supplied event metadata and Broker evidence. The runner checks the extracted text and Pact checks the message bodies.

The two publishers take timestamps from the same n8n instance. The experiment measures observed delivery order under that configuration. Claims about independent clocks, concurrent workloads, other document formats, parser accuracy across a corpus, and throughput require separate workloads and measurements.
