package tw.dfder.ccts.services;

import org.springframework.stereotype.Component;
import tw.dfder.ccts.entity.CCTSStatusCode;
import tw.dfder.ccts.entity.cctsresultmodel.CCTSResult;
import tw.dfder.ccts.entity.cctsresultmodel.CCTSTest;
import tw.dfder.ccts.repository.CCTSTestRepository;
import tw.dfder.ccts.services.reportexporter.CCTSVerifyLevelForm;
import tw.dfder.ccts.services.reportexporter.PreDocumentLevelForm;

import java.util.List;
import java.util.Map;
import java.util.TreeSet;

@Component
public class SystemStarter {
    private final CCTSVerifier cctsVerifier;
    private final DBCleaner cleaner;
    private final DocumentVerifier documentVerifier;
    private final CCTSTestRepository testRepository;

    public SystemStarter(CCTSVerifier cctsVerifier, DBCleaner cleaner,
                         DocumentVerifier documentVerifier, CCTSTestRepository testRepository) {
        this.cctsVerifier = cctsVerifier;
        this.cleaner = cleaner;
        this.documentVerifier = documentVerifier;
        this.testRepository = testRepository;
    }

    public String startCCTSTest() {
        CCTSTest test = verify(null, Map.of());
        if (test.isDuplicatedTitle() || !test.getDocumentErrors().isEmpty()) {
            return new PreDocumentLevelForm().exportReport(test);
        }
        return new CCTSVerifyLevelForm().exportReport(test);
    }

    public synchronized CCTSTest verify(String runId, Map<String, String> versions) {
        CCTSTest test = new CCTSTest();
        test.setRunId(runId);
        test.setVersions(versions);
        if (documentVerifier.prepareDocumentVerify(test) == CCTSStatusCode.ALLGREEN) {
            documentVerifier.verifyDirector(test);
            List<CCTSResult> validScenarios = test.getResults().stream()
                    .filter(result -> result.getTestProgress().get(0).isTestResult()
                            && result.getTestProgress().get(1).isTestResult())
                    .toList();
            if (runId != null) {
                var missing = new TreeSet<String>();
                validScenarios.forEach(result ->
                        missing.addAll(CCTSDocumentParser.findAllParticipants(result.getDocument())));
                missing.removeAll(versions.keySet());
                if (!missing.isEmpty()) {
                    throw new MissingVersionsException("Missing serviceVersions for " + String.join(", ", missing));
                }
            }
            for (CCTSResult result : validScenarios) {
                cctsVerifier.verifyCCTSDelivery(result, runId, versions);
            }
            test.checkOut();
        }
        return testRepository.save(test);
    }

    public synchronized void clearEvidence() {
        cleaner.cleanEventLogDB();
        cleaner.cleanCCTSDocumentDB();
    }

    public static final class MissingVersionsException extends RuntimeException {
        public MissingVersionsException(String message) {
            super(message);
        }
    }
}
