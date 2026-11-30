package tw.dfder.ccts.controller;

import tw.dfder.ccts.entity.CCTSStatusCode;
import tw.dfder.ccts.entity.cctsresultmodel.CCTSResult;
import tw.dfder.ccts.entity.cctsresultmodel.CCTSResultRecord;
import tw.dfder.ccts.entity.cctsresultmodel.CCTSTest;
import tw.dfder.ccts.entity.cctsresultmodel.CCTSTestStage;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

public record VerificationResponse(String id, String runId, Map<String, String> serviceVersions,
                                   boolean passed, List<DocumentError> documentErrors,
                                   List<Scenario> scenarios) {
    static VerificationResponse from(CCTSTest result) {
        var errors = result.getDocumentErrors().stream()
                .map(error -> new DocumentError(error.getDocument_file_name(),
                        error.getStatusCode(), error.getError()))
                .toList();
        return new VerificationResponse(result.getId(), result.getRunId(), new TreeMap<>(result.getVersions()),
                result.isCctsTestResult(), errors, result.getResults().stream().map(Scenario::from).toList());
    }

    public record DocumentError(String file, CCTSStatusCode code, String detail) {}

    public record DeliveryError(String targetState, String provider, String consumer, String testCaseId,
                                CCTSStatusCode code) {
        private static List<DeliveryError> from(List<CCTSResultRecord> records) {
            return records.stream().filter(record -> record.getResultCode() != CCTSStatusCode.ALLGREEN)
                    .map(record -> {
                        var delivery = record.getDelivery();
                        return new DeliveryError(delivery.getStateName(), delivery.getProvider(),
                                delivery.getConsumer(), delivery.getTestCaseId(), record.getResultCode());
                    })
                    .toList();
        }
    }

    public record Scenario(String title, boolean passed, Map<CCTSTestStage, Boolean> stages,
                           List<CCTSStatusCode> documentCodes, List<CCTSStatusCode> pathModelCodes,
                           Map<String, CCTSStatusCode> pathResults,
                           Map<String, CCTSStatusCode> contractResults,
                           List<DeliveryError> eventErrors, List<DeliveryError> contractErrors) {
        private static Scenario from(CCTSResult result) {
            Map<CCTSTestStage, Boolean> stages = new EnumMap<>(CCTSTestStage.class);
            result.getTestProgress().forEach(stage -> stages.put(stage.getTestStages(), stage.isTestResult()));
            return new Scenario(result.getDocument().getTitle(), result.isTestResult(), stages,
                    List.copyOf(result.getDocumentStageVerificationErrors()),
                    List.copyOf(result.getPathConstructionAndVerificationErrors()),
                    new TreeMap<>(result.getPathVerificationResults()),
                    new TreeMap<>(result.getContractVerificationResults()),
                    DeliveryError.from(result.getResultBetweenDeliveryAndEventLogs()),
                    DeliveryError.from(result.getResultBetweenDeliveryAndContract()));
        }
    }
}
