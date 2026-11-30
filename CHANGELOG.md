# Changelog

## Unreleased

- Build and test CCTS in Docker on Java 17 and Spring Boot 4.2, with a pinned Compose stack and a real-broker checkout example.
- Add a JSON verification API with run-scoped evidence and explicit Pact application versions.
- Verify Pact Broker evidence directly over HTTP and record RabbitMQ events before acknowledging delivery.
- Reject malformed graphs and empty or ambiguous path evidence. Keep the legacy Markdown endpoint and make the cleanup endpoint opt-in.
- Add contributor, operator, reproduction, research, and citation documentation.
