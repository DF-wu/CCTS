package tw.dfder.ccts.entity;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;

import java.util.regex.Pattern;

@Document(collection = "EventLogs")
public class EventLog {
    private static final Pattern RUN_ID_PATTERN = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,127}");

    @Indexed(name = "ccts_event_run_id")
    private String runId;
    @Id
    private String Id;


    // what CCTS test case this message belongs to.
    @Field
    private String CCTSProfileName;

    // when it parsed to this obj
    @Field
    private long timeStamp;

    @Field
    private String providerName;
    @Field
    private String consumerName;

    //    "description" in Pact spec
    @Field
    private String testCaseId;

    @Field
    private Integer timeSequenceLabel;




    public EventLog(long timeStamp, String providerName, String consumerName, String testCaseId, Integer timeSequenceLabel) {
        this.timeStamp = timeStamp;
        this.providerName = providerName;
        this.consumerName = consumerName;
        this.testCaseId = testCaseId;
        this.timeSequenceLabel = timeSequenceLabel;
    }


    public static boolean isValidRunId(String runId) {
        return runId != null && RUN_ID_PATTERN.matcher(runId).matches();
    }

    public String getRunId() {
        return runId;
    }

    public void setRunId(String runId) {
        this.runId = runId;
    }

    public String getCCTSProfileName() {
        return CCTSProfileName;
    }

    public void setCCTSProfileName(String CCTSProfileName) {
        this.CCTSProfileName = CCTSProfileName;
    }

    public long getTimeStamp() {
        return timeStamp;
    }

    public void setTimeStamp(long timeStamp) {
        this.timeStamp = timeStamp;
    }

    public String getProviderName() {
        return providerName;
    }

    public void setProviderName(String providerName) {
        this.providerName = providerName;
    }

    public String getConsumerName() {
        return consumerName;
    }

    public void setConsumerName(String consumerName) {
        this.consumerName = consumerName;
    }

    public String getTestCaseId() {
        return testCaseId;
    }

    public void setTestCaseId(String term) {
        this.testCaseId = term;
    }

    public Integer getTimeSequenceLabel() {
        return timeSequenceLabel;
    }

    public void setTimeSequenceLabel(Integer timeSequenceLabel) {
        this.timeSequenceLabel = timeSequenceLabel;
    }
}
