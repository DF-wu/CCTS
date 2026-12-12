# Operations

## Run a local, persistent stack

Install Docker Engine or Docker Desktop with the Compose v2 plugin. The included stack builds CCTS inside Docker. The first build also downloads the dependency images and Maven dependencies.

```sh
docker compose up --build --wait
docker compose ps
curl --fail-with-body http://127.0.0.1:58080/actuator/health
```

Compose publishes CCTS on port `58080`, RabbitMQ AMQP on `10109`, RabbitMQ management on `10110`, and Pact Broker on `10141`. All published ports bind to loopback. MongoDB and PostgreSQL stay on the Compose network. The default model directory is `examples/checkout`. Use the [smoke script](reproduction.md) to populate fixtures in a disposable copy of this stack.

Use `docker compose down` to stop the stack and keep its named volumes. `docker compose down --volumes` removes the stack and its persisted MongoDB, RabbitMQ, and Pact Broker data. Apply the same Compose project name used to start the stack if you supplied a custom name.

Run `docker build --target build --progress=plain .` to build and run the Maven verification suite in the builder image. Inside a Linux development container with JDK 17, run `./mvnw -B -ntp verify` to run the same suite. The wrapper pins Maven 3.9.16. The smoke script also tests the running service with its dependencies. Docker retains downloaded images and build cache for later builds.

## Configuration

| Setting | Used by | Purpose |
| --- | --- | --- |
| `CCTS_MODELS_DIR` | Compose | Host directory mounted read-only at `/models`. Defaults to `./examples/checkout`. |
| `CCTS_HTTP_PORT` | Compose | Loopback host port for the CCTS API. |
| `RABBITMQ_PORT`, `RABBITMQ_MANAGEMENT_PORT`, `PACT_BROKER_PORT` | Compose | Loopback host ports for the two RabbitMQ listeners and Pact Broker. |
| `CCTS_DOCUMENTS` | CCTS | Resource pattern used to load model files. The container profile uses `file:/models/*.yaml`. |
| `CCTS_PACT_BROKER` | CCTS | Pact Broker origin, such as `http://pact-broker:9292` inside Compose. |
| `CCTS_PACT_BROKER_USERNAME`, `CCTS_PACT_BROKER_PASSWORD` | CCTS | Optional Pact Broker Basic auth credentials. |
| `CCTS_RESET_ENABLED` | CCTS | Enables legacy destructive reset. Defaults to `false`. |
| `CCTS_MONGO_IMAGE` | Compose | MongoDB image when using volumes provisioned for a different supported release. Fresh example stacks use pinned MongoDB 7.0.48. |
| `CCTS_BIND_ADDRESS` | CCTS | Listener address for the default profile, which binds to loopback. The container profile listens on the container network. |
| `SPRING_MONGODB_URI` | CCTS | Spring Boot connection URI for MongoDB, including the application database. |
| `SPRING_RABBITMQ_HOST`, `SPRING_RABBITMQ_PORT`, `SPRING_RABBITMQ_USERNAME`, `SPRING_RABBITMQ_PASSWORD`, `SPRING_RABBITMQ_VIRTUAL_HOST` | CCTS | Spring Boot AMQP connection parameters. |

Inspect [docker-compose.yml](../docker-compose.yml) for the interpolation variables passed to each service. To load a different set of models in a local Compose checkout, run `CCTS_MODELS_DIR=/absolute/path/to/models docker compose up --build --wait`. Keep the selected directory stable while requests are running. Files match the configured pattern, including its file extension.

For local publishers, Compose provides a RabbitMQ user `ccts` with password `ccts-local-rabbit` and a Pact Broker writer `ccts` with password `ccts-local-pact`. Override them using `RABBITMQ_USERNAME` and `RABBITMQ_PASSWORD`, or `PACT_BROKER_USERNAME` and `PACT_BROKER_PASSWORD`. CCTS uses the separate Pact Broker read-only identity configured through `PACT_BROKER_READER_USERNAME` and `PACT_BROKER_READER_PASSWORD`. Manage credential rotation in the underlying database or broker for existing data volumes.

The example stack uses MongoDB 7.0 because MongoDB 8.0 builds can refuse to start on Linux kernels used by hosted CI runners. If your existing volume was initialized under MongoDB 8, set `CCTS_MONGO_IMAGE` to the image that matches that volume and use a compatible host kernel. [MongoDB platform support notes](https://www.mongodb.com/docs/manual/administration/production-notes/#platform-support-notes)

## Shared environments

Compose is the reference environment for a local experiment. For a shared integration or CI service, put CCTS behind an authenticated TLS proxy, authorize callers who can submit evaluations or inspect evidence counts, and give out publishing credentials only to the participating CI jobs or test services. Use a dedicated RabbitMQ virtual host and separate scoped identities for evidence writers, CCTS, and administrators. Restrict Pact publishing to CI identities and give CCTS read access. Supply production credentials through the platform's secret store and use encrypted connections to each dependency.

The verifier trusts the published event headers and records in Pact Broker. Anyone able to publish matching headers or alter the recorded verification outcomes can affect the verdict. Run with synthetic or approved test data. The evidence queue receives messages on every routing key at its exchange. Provision retention, monitor broker depth and database growth, and scope that exchange to the test workload.

The service performs evaluations synchronously. Run it behind access controls and bounded request concurrency. Keep one CCTS deployment scoped to a set of models and a trusted test environment. Qualify storage requirements, load, timeout behavior and recovery on the target environment before relying on it as a required gate.

## Persistence and recovery

- MongoDB persists captured metadata in `EventLogs` and evaluations in `CCTSTest`, including the scenarios and verdict. On startup, CCTS creates the `ccts_event_run_id` index in the configured database for scoped verification and evidence counts. The HTTP API returns new evaluation results at creation time. Save JSON results for long-term inspection alongside the model, workload, and app versions.
- CCTS acknowledges valid evidence after MongoDB persists it. It rejects malformed headers without requeue and requests redelivery after a persistence failure. A redelivery can add another observation. Check the evidence count after the workload finishes.
- Each evaluation [streams](https://docs.spring.io/spring-data/mongodb/reference/repositories/query-methods-details.html#repositories.query-streaming) the run once and keeps distinct timestamps for modeled interactions in memory. A large number of matching observations still costs heap. Use fresh, finite batches and a retention policy, especially for unscoped legacy events.
- Finish publishing events and Pact results before submitting the request. A shared event index and one lookup per directed pair do not make a [point-in-time read](https://www.mongodb.com/docs/manual/core/read-isolation-consistency-recency/) across MongoDB and Pact Broker. Keep inputs stable until the response arrives. Retry a failed Broker lookup with a new evaluation.
- Pact Broker stores contracts and provider verification history in PostgreSQL. Save both databases for a coherent backup and record the corresponding model revision and dependency versions. Test restore into an isolated environment.

## Diagnose a run

| Symptom | Check |
| --- | --- |
| Compose reports an unhealthy service | Run `docker compose ps` and `docker compose logs --tail=100 ccts mongo rabbitmq pact-broker postgres`. Check the service that first failed to become healthy and verify credentials and available disk space. |
| Host port already allocated | Set a different value for the corresponding loopback port before starting Compose. For example, use `CCTS_HTTP_PORT=58081 docker compose up --build --wait` and send API requests to `http://127.0.0.1:58081`. |
| No events appear for the run ID | Check virtual host, exchange, route, exact header names and case, and the CCTS consumer status for `EventLog`. Match the run ID in the evidence request to the one in the published headers. |
| Events appear but a path fails | Inspect exact participant names and interaction IDs, confirm every branch has evidence, and check timestamps for reversal or equality. |
| Pact matches but the contract stage fails | Check the Pact provider and consumer names, the exact requested versions, and the provider job that published verification for the selected pact. Verify the CCTS broker URL resolves from the CCTS container. |
| No model or an old model appears | Inspect the configured directory mount and the matching `.yaml` files. The app resolves matching paths at startup. Restart after adding or removing files and recreate after changing the mount. |

## Upgrade from thesis-era deployments

Back up the old databases before migration. Start this version with fresh, distinctly named test volumes while you check the new environment. Replace the historical public service URLs and static lab credentials with local or managed dependencies under your control. Build with Compose and place input files in the mounted model directory. The `/conductCCTSTest` endpoint remains available for the Markdown workflow. New clients should use the run-scoped JSON API with explicit Pact versions. Build a replay from the recorded evidence and a known broker snapshot before carrying old results into a new evaluation.

See [Reproduction](reproduction.md) for the preserved 2022 materials and [API](api.md) for the updated evaluation flow.
