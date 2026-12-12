# Changelog

## Unreleased

- Use one event stream and one Pact lookup per directed pair across all models in a report. Reuse validated paths in the verifier and Markdown report.
- Require a matching Pact verification resource path before accepting a contract hash. Reject YAML scalar aliases as well as collection aliases; use explicit values in existing models.
- Build and test CCTS in Docker on Java 17 and Spring Boot 4.2, with a pinned Compose stack and a real-broker checkout example.
- Add a JSON verification API with run-scoped evidence and explicit Pact application versions.
- Verify Pact Broker evidence directly over HTTP and record RabbitMQ events before acknowledging delivery.
- Reject malformed graphs and empty or ambiguous path evidence. Keep the legacy Markdown endpoint and make the cleanup endpoint opt-in.
- Add contributor, operator, reproduction, research, and citation documentation.
- Add an n8n and Apache Tika experiment that captures native RabbitMQ messages and publishes real Pact provider verification outcomes. CI archives the raw evidence and CCTS verdicts.
- Use MongoDB 7.0.48 for disposable examples on modern Linux hosts. Set `CCTS_MONGO_IMAGE` explicitly when using a volume originally provisioned on MongoDB 8.
