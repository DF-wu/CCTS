package tw.dfder.ccts.services;

import org.springframework.stereotype.Service;
import tw.dfder.ccts.entity.CCTSStatusCode;
import tw.dfder.ccts.entity.cctsdocumentmodel.CCTSDocument;
import tw.dfder.ccts.entity.cctsdocumentmodel.NextState;
import tw.dfder.ccts.entity.cctsdocumentmodel.SimpleState;
import tw.dfder.ccts.entity.cctsresultmodel.CCTSResult;
import tw.dfder.ccts.entity.cctsresultmodel.CCTSTest;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static tw.dfder.ccts.entity.CCTSStatusCode.ALLGREEN;
import static tw.dfder.ccts.entity.CCTSStatusCode.CCTSDOCUMENT_REQUIRED_PROPERTIES_NULL_ERROR;

@Service
public class DocumentVerifier {
    private static final int MAX_ESTIMATED_REPORT_BYTES = 8 * 1024 * 1024;
    private final CCTSDocumentParser documentParser;

    public DocumentVerifier(CCTSDocumentParser documentParser) {
        this.documentParser = documentParser;
    }

    public CCTSStatusCode prepareDocumentVerify(CCTSTest test) {
        return documentParser.parseDocuments(test);
    }

    record ValidatedScenario(CCTSResult result, List<ArrayList<NextState>> paths) {}

    public CCTSTest verifyDirector(CCTSTest test) {
        validateScenarios(test);
        return test;
    }

    List<ValidatedScenario> validateScenarios(CCTSTest test) {
        List<ValidatedScenario> validated = new ArrayList<>();
        long remainingReportBytes = MAX_ESTIMATED_REPORT_BYTES;
        for (CCTSResult result : test.getResults()) {
            CCTSDocument document = result.getDocument();
            CCTSStatusCode documentCode = verifyDocument(document);
            if (documentCode != ALLGREEN) {
                result.addDocumentVerificationStageError(documentCode);
                continue;
            }
            result.getTestProgress().get(0).setTestResult(true);

            ArrayList<ArrayList<NextState>> paths = new ArrayList<>();
            CCTSStatusCode pathCode = verifyPaths(document, paths);
            if (pathCode != ALLGREEN) {
                result.addPathConstructionAndVerificationError(pathCode);
                continue;
            }

            long reportSize = estimateReportSize(document, paths);
            if (reportSize > remainingReportBytes) {
                result.addPathConstructionAndVerificationError(CCTSStatusCode.REPORT_SIZE_LIMIT_EXCEEDED);
                continue;
            }
            remainingReportBytes -= reportSize;
            result.getTestProgress().get(1).setTestResult(true);
            validated.add(new ValidatedScenario(result, paths));
        }
        return validated;
    }

    private CCTSStatusCode verifyDocument(CCTSDocument document) {
        if (!hasText(document.getTitle()) || !hasText(document.getCCTSVersion()) || !hasText(document.getStartAt())
                || document.getStates() == null || document.getStates().isEmpty()) {
            return CCTSDOCUMENT_REQUIRED_PROPERTIES_NULL_ERROR;
        }

        Set<String> names = new HashSet<>();
        for (SimpleState state : document.getStates()) {
            if (state == null || !hasText(state.getStateName()) || !validOutgoingShape(state)) {
                return CCTSDOCUMENT_REQUIRED_PROPERTIES_NULL_ERROR;
            }
            if (!names.add(state.getStateName())) {
                return CCTSStatusCode.DOCUMENT_DUPLICATED_STATE_NAME_ERROR;
            }
        }
        if (!names.contains(document.getStartAt())) {
            return CCTSStatusCode.CCTSDOCUMENT_STATE_NAME_NOT_FOUND;
        }

        for (NextState delivery : CCTSDocumentParser.findDeliveryList(document)) {
            if (delivery == null || !hasText(delivery.getStateName()) || !hasText(delivery.getProvider())
                    || !hasText(delivery.getConsumer()) || !hasText(delivery.getTestCaseId())) {
                return CCTSDOCUMENT_REQUIRED_PROPERTIES_NULL_ERROR;
            }
            if (!names.contains(delivery.getStateName())) {
                return CCTSStatusCode.CCTSDOCUMENT_STATE_NAME_NOT_FOUND;
            }
        }
        return ALLGREEN;
    }

    private static boolean validOutgoingShape(SimpleState state) {
        if (state.isEnd()) {
            return state.getNextState() == null && state.getOptions() == null;
        }
        if (state.getNextState() != null) {
            return state.getOptions() == null;
        }
        return state.getOptions() != null && !state.getOptions().isEmpty();
    }

    private CCTSStatusCode verifyPaths(CCTSDocument document, ArrayList<ArrayList<NextState>> paths) {
        if (CCTSDocumentParser.findDeliveryList(document).size() > CCTSDocumentParser.MAX_DELIVERIES) {
            return CCTSStatusCode.GRAPH_COMPLEXITY_LIMIT_EXCEEDED;
        }
        CCTSStatusCode code = CCTSDocumentParser.pathFinder(document, document.findSimpleState(document.getStartAt()),
                new ArrayList<>(), paths);
        if (code != ALLGREEN) {
            return code;
        }

        for (ArrayList<NextState> path : paths) {
            for (int index = 1; index < path.size(); index++) {
                if (!path.get(index - 1).getConsumer().equals(path.get(index).getProvider())) {
                    return CCTSStatusCode.PATH_NOT_CONNECTED;
                }
            }
        }
        return ALLGREEN;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank() && value.indexOf(0) < 0;
    }

    private static long estimateReportSize(CCTSDocument document, ArrayList<ArrayList<NextState>> paths) {
        // Reserve the other half of MongoDB's 16 MiB document limit for source models and encoding overhead.
        int titleBytes = utf8Bytes(document.getTitle());
        long total = 0;
        Map<NextState, Integer> labelBytes = new HashMap<>();
        for (NextState delivery : CCTSDocumentParser.findDeliveryList(document)) {
            int participantBytes = utf8Bytes(delivery.getProvider()) + utf8Bytes(delivery.getConsumer());
            int transitionBytes = utf8Bytes(delivery.getStateName()) + utf8Bytes(delivery.getTestCaseId())
                    + participantBytes;
            // Two evidence records, their copies in the summary lists, and the Pact result entry.
            total += 4L * (192 + titleBytes + transitionBytes) + 96 + participantBytes;
            labelBytes.put(delivery, utf8Bytes(CCTSDocumentParser.deliveryLabel(delivery)));
        }
        for (ArrayList<NextState> path : paths) {
            total += 96; // Path ordinal, result code and BSON field overhead.
            for (NextState delivery : path) {
                total += labelBytes.get(delivery) + 4; // Route separator.
            }
        }
        return total;
    }

    private static int utf8Bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8).length;
    }
}
