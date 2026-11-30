package tw.dfder.ccts.entity.cctsresultmodel;


import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import tw.dfder.ccts.entity.cctsdocumentmodel.CCTSDocument;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

@Document(collection = "CCTSTest")
public class CCTSTest {
    @Id
    private String id;
    private String runId;
    private Map<String, String> versions = new LinkedHashMap<>();
    private boolean cctsTestResult = false;
    private ArrayList<CCTSResult> results;

    private ArrayList<CCTSDocumentError> documentErrors;

    private boolean isDuplicatedTitle = false;

    public CCTSTest() {
        results = new ArrayList<>();
        documentErrors = new ArrayList<>();
    }

    public void addDocuments(ArrayList<CCTSDocument> documents) {
        for ( CCTSDocument document : documents ) {
            this.results.add(new CCTSResult(document));
        }
    }

    public void addDocumentError(CCTSDocumentError documentError) {
        documentErrors.add(documentError);
    }
    public boolean checkOut() {
        boolean allPassed = !isDuplicatedTitle && documentErrors.isEmpty() && !results.isEmpty();
        for (CCTSResult result : results) {
            allPassed = result.checkOut() && allPassed;
        }
        cctsTestResult = allPassed;
        return cctsTestResult;
    }

    public String getId() {
        return id;
    }

    public String getRunId() {
        return runId;
    }

    public void setRunId(String runId) {
        this.runId = runId;
    }

    public Map<String, String> getVersions() {
        return versions;
    }

    public void setVersions(Map<String, String> versions) {
        this.versions = new LinkedHashMap<>(versions);
    }

    public ArrayList<CCTSResult> getResults() {
        return results;
    }

    public void setResults(ArrayList<CCTSResult> results) {
        this.results = results;
    }

    public boolean isCctsTestResult() {
        return cctsTestResult;
    }

    public ArrayList<CCTSDocumentError> getDocumentErrors() {
        return documentErrors;
    }

    public void setDocumentErrors(ArrayList<CCTSDocumentError> documentErrors) {
        this.documentErrors = documentErrors;
    }

    public boolean isDuplicatedTitle() {
        return isDuplicatedTitle;
    }

    public void setDuplicatedTitle(boolean duplicatedTitle) {
        isDuplicatedTitle = duplicatedTitle;
    }
}
