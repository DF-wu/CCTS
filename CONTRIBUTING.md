# Contributing to CCTS

For a model, adapter, or verifier change, describe the input, the expected verdict, and the observed verdict in your issue or pull request. Attach a small synthetic YAML model, the relevant Pact versions, and event headers when they help reproduce the behavior. Keep credentials and real transaction data out of public reports.

1. Fork the repository and create a branch from `master`.
2. Read the [API guide](doc/api.md) and [research notes](doc/research.md) before changing verification semantics.
3. Make the smallest change that addresses the behavior. Add a regression when the existing tests would otherwise miss it.
4. Run `docker build --target build .` to compile and run unit tests, then run `sh scripts/smoke.sh` to exercise the full stack in disposable containers.
5. Open a pull request with the expected behavior, verification commands, and any changes to the API, model format, or research interpretation.

Java code lives under `src/main/java/tw/dfder/ccts`. The scenario parser and graph checker are in `services`, the Pact adapter is under `services/pact_broker`, and RabbitMQ evidence ingestion is in `message`. The sample workload belongs in `examples`.

## Releasing

Run CI against the commit to be tagged. Update the changelog, Maven version, and citation metadata for a release. Publish the GitHub release with the tag, verified runtime versions and digests, and instructions to regenerate the example verdicts. When archiving a release for citation, record the version DOI in the citation file and link the exact source and results. [Reproduction guide](doc/reproduction.md)
