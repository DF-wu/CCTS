# Research background

Composite Contract Testing Service (CCTS) was developed at National Taiwan Ocean University to evaluate event-driven microservices. The research asks whether services satisfy consumer-driven message contracts and whether their observed message exchanges follow a specified business flow. Its method derives paths from a state model and checks them against event logs and contract verification results. [APSEC paper](https://doi.org/10.1109/APSEC57359.2022.00064)

## Publications

- Chu-Fei Wu (吳朱飛). *Study on Contract Testing and End-to-End Testing for Event-driven Microservice Systems* (事件驅動微服務系統之契約測試及端到端測試方法研究). Master's thesis, Department of Computer Science and Engineering, National Taiwan Ocean University, 2022. Supervised by Shang-Pin Ma (馬尚彬). Catalog ID `110NTOU5394018`. [National Central Library thesis record](https://hdl.handle.net/11296/2qgj97)
- Chu-Fei Wu, Shang-Pin Ma, An-Chi Shau, and Hang-Wei Yeh. *Testing for Event-Driven Microservices Based on Consumer-Driven Contracts and State Models.* 29th Asia-Pacific Software Engineering Conference (APSEC), 2022, pp. 467–471. DOI `10.1109/APSEC57359.2022.00064`. [Publisher record](https://doi.org/10.1109/APSEC57359.2022.00064)
- 吳朱飛、馬尚彬、邵安祺。〈事件驅動微服務系統之複合契約測試機制〉。2022 年台灣軟體工程研討會（TCSE），最佳中文論文。 [SOSELab publication list](https://ntou-soselab.github.io/SOSELab/publications.html)

## What CCTS checks

Section 3-2 of the thesis defines the static and dynamic checks. Section 3-2-1 specifies the AMQP metadata carrying provider, consumer, interaction ID, and a millisecond timestamp. Section 3-5-2-1 discusses distinguishing event records across test cases. The current API adds a separate `runId` for the execution batch while keeping `testCaseId` as the contract interaction identifier.

1. **Scenario structure.** The verifier reads a CCTS scenario document, checks the declared start state and transition targets, and enumerates the reachable paths to terminal states. It checks for unreachable states, cycles, and disconnected message handoffs. [Document verifier](../src/main/java/tw/dfder/ccts/services/DocumentVerifier.java)
2. **Message contracts.** The verifier checks whether the scenario's message transitions have Pact interactions and consults Pact Broker for provider verification. The v1 API requires explicit application versions to select verification evidence for each consumer and provider pair. Pact contract tests generate the verification evidence upstream of CCTS. [Pact verification matrix](https://docs.pact.io/pact_broker/can_i_deploy)
3. **Observed paths.** Every enumerated path requires a subsequence of recorded events. Each transition matches the exact provider, consumer, and `testCaseId`. Timestamps must increase strictly along the selected subsequence. Other events in the evidence set can be skipped. The v1 API selects the evidence batch by `runId`. [Event verifier](../src/main/java/tw/dfder/ccts/services/CCTSVerifier.java) · [API](api.md)

## Evidence and interpretation

Sections 3-2-5 through 3-2-7 of the [thesis](https://hdl.handle.net/11296/2qgj97) separate provider verification, event identity and path order. An interaction description in a contract cannot establish that the provider passed verification. A matching event cannot establish that its predecessors arrived in the expected order. Preserve the individual stage results when comparing experiments.

The current implementation constructs the paths once during model validation. For each path it selects the earliest matching timestamp strictly greater than the previous selection. This is sufficient for the **existence** question: replacing any step in a feasible sequence with an earlier eligible match leaves every later step eligible. It does not count executions or require a unique match. See the [verifier tests](../src/test/java/tw/dfder/ccts/services/CCTSVerifierTest.java) for retries, ties and branches.

For a claim about one business transaction, collect just that transaction under a fresh run ID and model its path. If request A and confirmation B belong to different transactions in one batch, their timestamps can still satisfy a batch-level path. Report multi-execution branch coverage as batch coverage, not transaction correlation.

## Case studies

The current experiment evaluates a real document extraction pipeline built with n8n, RabbitMQ, and Apache Tika. It measures completed extraction, a missing completion caused by removing the request binding, and a Pact payload mismatch with the observed path intact. The experiment produces fresh events and provider verification results from a clean stack. [Experiment design and reproduction](document-pipeline.md)

The 2022 thesis evaluates the Personal Data Valuation and Payment System (PDVPS). Chapter 4 and Table 5 document seven cases, including malformed scenario attributes, cyclic state references, missing contracts, incomplete contract verification, missing event records, event sequences incompatible with the model, and a passing run. The reproduction guide records the public artifacts for historical inspection. [Thesis record](https://hdl.handle.net/11296/2qgj97) · [APSEC abstract](https://ieeexplore.ieee.org/abstract/document/10043304) · [Historical artifacts](reproduction.md#original-pdvps-case-study)

For fast verifier regressions, `sh scripts/smoke.sh` submits controlled checkout evidence for ordered, reversed, equal-timestamp, and split-run records, plus an unverified version pair. [Quick start](../README.md) · [Checkout scenario](../examples/checkout/checkout.yaml)

## Interpreting a result

The reported result covers the paths in the submitted scenario and the evidence selected for that run. Use a distinct run ID for each evidence set and explicit application versions for Pact lookups. A branched scenario requires evidence for every modeled path, so covering all branches can require several executions of the system under test. [API](api.md) · [Operations](operations.md)

The event checker uses timestamps supplied in the event records. Equal timestamps cannot establish strict order, and clock skew across publishers can change the apparent sequence. RabbitMQ delivery order can also vary with multiple consumers or redelivery. Treat a path result as evidence of the required timestamp order in the supplied records. Business invariants and causal relationships require observations designed to establish them. [RabbitMQ ordering guarantees](https://www.rabbitmq.com/docs/queues#message-ordering) · [Lamport on causal order](https://www.microsoft.com/en-us/research/publication/time-clocks-ordering-events-distributed-system/)

When citing an experiment, record the CCTS commit or released version alongside the scenario, event evidence, application versions, and report. Cite the publication that describes the method and any archived software version used in the experiment. [FORCE11 software citation principles](https://force11.org/info/software-citation-principles-published-2016/) · [Related work](related-work.md)
