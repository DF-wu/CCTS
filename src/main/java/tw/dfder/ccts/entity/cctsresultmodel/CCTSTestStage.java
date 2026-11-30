package tw.dfder.ccts.entity.cctsresultmodel;

public enum CCTSTestStage {


    DOCUMENT_STAGE("CCTS Document Verification Stage", "A-2",
            "    + Check required fields, unique titles and state names, and declared transition targets.\n"),

    PATH_STAGE("Path Construction and Verification Stage", "B-2",
            "    + Check that deliveries are reachable and connected in acyclic paths to terminal states.\n"),

    CONTRACT_RETRIEVAL_STAGE("Contract Retrieval Stage", "B-3",
            "    + Find each delivery's testCaseId among the selected Pact message interactions.\n"),

    CONTRACT_TEST_STAGE("Pact Verification Stage", "B-5",
            "    + Require a successful Pact verification for each selected consumer and provider pair.\n"),

    EVENTLOG_STAGE("Event Log Verification Stage", "B-1",
            "    + Find evidence matching each delivery's provider, consumer and testCaseId.\n"),

    PATH_VERIFY_STAGE("Path Verification Stage", "B-6",
            "    + Find a strictly timestamp-ordered event sequence for every modeled path.\n");

    private final String stageName;
    private final String stageId;
    private final String instruction;

    CCTSTestStage(String stageName, String stageId, String instruction) {
        this.stageName = stageName;
        this.stageId = stageId;
        this.instruction = instruction;
    }


    public String getStageName() {
        return stageName;
    }

    public String getStageId() {
        return stageId;
    }

    public String getInstruction() {
        return instruction;
    }
}
