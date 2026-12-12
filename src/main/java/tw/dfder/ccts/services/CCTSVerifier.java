package tw.dfder.ccts.services;

import org.springframework.stereotype.Service;
import tw.dfder.ccts.entity.CCTSStatusCode;
import tw.dfder.ccts.entity.Contract;
import tw.dfder.ccts.entity.EventLog;
import tw.dfder.ccts.entity.cctsdocumentmodel.CCTSDocument;
import tw.dfder.ccts.entity.cctsdocumentmodel.NextState;
import tw.dfder.ccts.entity.cctsresultmodel.CCTSResult;
import tw.dfder.ccts.entity.cctsresultmodel.CCTSResultRecord;
import tw.dfder.ccts.repository.EventLogRepository;
import tw.dfder.ccts.services.DocumentVerifier.ValidatedScenario;
import tw.dfder.ccts.services.pact_broker.PactBrokerBusyBox;
import tw.dfder.ccts.services.pact_broker.PactBrokerBusyBox.PactEvidence;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NavigableSet;
import java.util.TreeSet;

import static tw.dfder.ccts.entity.CCTSStatusCode.ALLGREEN;

@Service("CCTSVerifier")
public class CCTSVerifier {
    private final EventLogRepository eventLogRepository;
    private final PactBrokerBusyBox broker;

    public CCTSVerifier(EventLogRepository eventLogRepository, PactBrokerBusyBox broker) {
        this.eventLogRepository = eventLogRepository;
        this.broker = broker;
    }

    public CCTSResult verifyCCTSDelivery(CCTSResult result) {
        return verifyCCTSDelivery(result, null);
    }

    public CCTSResult verifyCCTSDelivery(CCTSResult result, String runId) {
        return verifyCCTSDelivery(result, runId, Map.of());
    }

    public CCTSResult verifyCCTSDelivery(CCTSResult result, String runId, Map<String, String> versions) {
        CCTSDocument document = result.getDocument();
        ArrayList<ArrayList<NextState>> paths = new ArrayList<>();
        CCTSStatusCode pathStatus = CCTSDocumentParser.pathFinder(
                document, document.findSimpleState(document.getStartAt()), new ArrayList<>(), paths);
        if (pathStatus != ALLGREEN || paths.isEmpty() || paths.stream().anyMatch(List::isEmpty)) {
            result.addPathConstructionAndVerificationError(
                    pathStatus == ALLGREEN ? CCTSStatusCode.NO_VALID_PATH_FOUND : pathStatus);
            result.checkOut();
            return result;
        }

        verifyScenarios(List.of(new ValidatedScenario(result, paths)), runId, versions);
        result.checkOut();
        return result;
    }

    void verifyScenarios(List<ValidatedScenario> scenarios, String runId, Map<String, String> versions) {
        if (scenarios.isEmpty()) {
            return;
        }

        // One evidence set per report, including failed Pact lookups. Never reuse it across requests.
        Map<ServicePair, RouteEvents> events = new HashMap<>();
        for (ValidatedScenario scenario : scenarios) {
            for (NextState delivery : CCTSDocumentParser.findDeliveryList(scenario.result().getDocument())) {
                events.computeIfAbsent(ServicePair.of(delivery), ignored -> new RouteEvents())
                        .times.computeIfAbsent(delivery.getTestCaseId(), ignored -> new TreeSet<>());
            }
        }
        try (var logs = eventLogRepository.streamByRunId(runId)) {
            logs.forEach(log -> indexEvent(events, log));
        }
        Map<ServicePair, PactEvidence> pacts = new HashMap<>();
        for (ValidatedScenario scenario : scenarios) {
            verifyScenario(scenario, events, pacts, versions);
        }
    }

    private void verifyScenario(ValidatedScenario scenario, Map<ServicePair, RouteEvents> events,
                                Map<ServicePair, PactEvidence> pacts, Map<String, String> versions) {
        CCTSResult result = scenario.result();
        CCTSDocument document = result.getDocument();
        var pairs = new LinkedHashSet<ServicePair>();
        for (NextState delivery : CCTSDocumentParser.findDeliveryList(document)) {
            ServicePair pair = ServicePair.of(delivery);
            pairs.add(pair);
            PactEvidence evidence = pacts.computeIfAbsent(pair,
                    key -> broker.getEvidence(key.provider(), key.consumer(), versions));
            CCTSStatusCode eventStatus = events.get(pair).status(delivery.getTestCaseId());
            result.getResultBetweenDeliveryAndEventLogs().add(
                    new CCTSResultRecord(document.getTitle(), delivery, eventStatus));

            result.getResultBetweenDeliveryAndContract().add(
                    new CCTSResultRecord(document.getTitle(), delivery, verifyInteraction(delivery, evidence.contract())));
        }

        int pairNumber = 1;
        for (ServicePair pair : pairs) {
            String label = pairNumber++ + ": " + pair.provider() + " → " + pair.consumer();
            result.getContractVerificationResults().put(label,
                    pacts.get(pair).verified() ? ALLGREEN : CCTSStatusCode.CONTREACT_TEST_RESULT_NOT_PASS);
        }

        int pathNumber = 1;
        for (ArrayList<NextState> path : scenario.paths()) {
            String label = pathNumber++ + ": " + CCTSDocumentParser.path2StringName(path);
            result.getPathVerificationResults().put(label, verifyObservedOrder(path, events));
        }
    }

    private static void indexEvent(Map<ServicePair, RouteEvents> events, EventLog log) {
        if (log.getTimeStamp() < 0 || log.getProviderName() == null
                || log.getConsumerName() == null || log.getTestCaseId() == null) {
            return;
        }
        RouteEvents route = events.get(new ServicePair(log.getProviderName(), log.getConsumerName()));
        if (route != null) {
            route.observed = true;
            NavigableSet<Long> times = route.times.get(log.getTestCaseId());
            if (times != null) {
                times.add(log.getTimeStamp());
            }
        }
    }

    private static final class RouteEvents {
        private final Map<String, NavigableSet<Long>> times = new HashMap<>();
        private boolean observed;

        CCTSStatusCode status(String interaction) {
            if (!observed) {
                return CCTSStatusCode.ERROR_NO_EVENT_FOUND;
            }
            return times.get(interaction).isEmpty() ? CCTSStatusCode.ERROR_NO_MATCH_TESTCASEID_IN_EVENTLOGS : ALLGREEN;
        }
    }

    private static CCTSStatusCode verifyObservedOrder(
            List<NextState> path, Map<ServicePair, RouteEvents> events) {
        // Taking the earliest eligible event leaves the most evidence for later transitions.
        long previous = -1;
        for (NextState delivery : path) {
            NavigableSet<Long> times = events.get(ServicePair.of(delivery)).times.get(delivery.getTestCaseId());
            Long nextTimestamp = times.higher(previous);
            if (nextTimestamp == null) {
                return CCTSStatusCode.NOT_AT_LEAST_A_VALID_EVENTLOG_COMPOSITION_PATH_FOUND;
            }
            previous = nextTimestamp;
        }
        return ALLGREEN;
    }

    private static CCTSStatusCode verifyInteraction(NextState delivery, Contract contract) {
        if (contract == null) {
            return CCTSStatusCode.CONTRACT_RETRIEVE_FAILED;
        }
        if (!contract.getTestCaseIds().contains(delivery.getTestCaseId())) {
            return CCTSStatusCode.DELIVERY_TESTCASEID_NOT_FOUND_IN_CONTRACT;
        }
        return ALLGREEN;
    }

    private record ServicePair(String provider, String consumer) {
        static ServicePair of(NextState delivery) {
            return new ServicePair(delivery.getProvider(), delivery.getConsumer());
        }
    }
}
