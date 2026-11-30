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
import tw.dfder.ccts.services.pact_broker.PactBrokerBusyBox;
import tw.dfder.ccts.services.pact_broker.PactBrokerBusyBox.PactEvidence;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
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

        Map<ServicePair, Map<String, NavigableSet<Long>>> events = indexEvents(eventLogRepository.findByRunId(runId));
        Map<ServicePair, PactEvidence> pacts = new LinkedHashMap<>();
        for (NextState delivery : CCTSDocumentParser.findDeliveryList(document)) {
            ServicePair pair = ServicePair.of(delivery);
            PactEvidence evidence = pacts.computeIfAbsent(pair,
                    key -> broker.getEvidence(key.provider(), key.consumer(), versions));

            Map<String, NavigableSet<Long>> route = events.get(pair);
            CCTSStatusCode eventStatus;
            if (route == null) {
                eventStatus = CCTSStatusCode.ERROR_NO_EVENT_FOUND;
            } else if (!route.containsKey(delivery.getTestCaseId())) {
                eventStatus = CCTSStatusCode.ERROR_NO_MATCH_TESTCASEID_IN_EVENTLOGS;
            } else {
                eventStatus = ALLGREEN;
            }
            result.getResultBetweenDeliveryAndEventLogs().add(
                    new CCTSResultRecord(document.getTitle(), delivery, eventStatus));

            result.getResultBetweenDeliveryAndContract().add(
                    new CCTSResultRecord(document.getTitle(), delivery, verifyInteraction(delivery, evidence.contract())));
        }

        int pairNumber = 1;
        for (Map.Entry<ServicePair, PactEvidence> entry : pacts.entrySet()) {
            ServicePair pair = entry.getKey();
            String label = pairNumber++ + ": " + pair.provider() + " → " + pair.consumer();
            result.getContractVerificationResults().put(label,
                    entry.getValue().verified() ? ALLGREEN : CCTSStatusCode.CONTREACT_TEST_RESULT_NOT_PASS);
        }

        int pathNumber = 1;
        for (ArrayList<NextState> path : paths) {
            String label = pathNumber++ + ": " + CCTSDocumentParser.path2StringName(path);
            result.getPathVerificationResults().put(label, verifyObservedOrder(path, events));
        }
        result.checkOut();
        return result;
    }

    private static Map<ServicePair, Map<String, NavigableSet<Long>>> indexEvents(List<EventLog> logs) {
        Map<ServicePair, Map<String, NavigableSet<Long>>> events = new HashMap<>();
        for (EventLog log : logs) {
            if (log.getTimeStamp() < 0 || log.getProviderName() == null
                    || log.getConsumerName() == null || log.getTestCaseId() == null) {
                continue;
            }
            ServicePair pair = new ServicePair(log.getProviderName(), log.getConsumerName());
            events.computeIfAbsent(pair, ignored -> new HashMap<>())
                    .computeIfAbsent(log.getTestCaseId(), ignored -> new TreeSet<>())
                    .add(log.getTimeStamp());
        }
        return events;
    }

    private static CCTSStatusCode verifyObservedOrder(
            List<NextState> path, Map<ServicePair, Map<String, NavigableSet<Long>>> events) {
        // Taking the earliest eligible event leaves the most evidence for later transitions.
        long previous = -1;
        for (NextState delivery : path) {
            NavigableSet<Long> times = events.getOrDefault(ServicePair.of(delivery), Map.of())
                    .get(delivery.getTestCaseId());
            Long nextTimestamp = times == null ? null : times.higher(previous);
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
