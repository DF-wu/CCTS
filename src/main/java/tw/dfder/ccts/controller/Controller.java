package tw.dfder.ccts.controller;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tw.dfder.ccts.entity.EventLog;
import tw.dfder.ccts.entity.cctsresultmodel.CCTSTest;
import tw.dfder.ccts.repository.EventLogRepository;
import tw.dfder.ccts.services.SystemStarter;

import java.util.Map;

@RestController
public class Controller {
    private final SystemStarter starter;
    private final EventLogRepository events;
    private final boolean resetEnabled;

    public Controller(SystemStarter starter, EventLogRepository events,
                      @Value("${ccts.reset-enabled:false}") boolean resetEnabled) {
        this.starter = starter;
        this.events = events;
        this.resetEnabled = resetEnabled;
    }

    @PostMapping(value = "/conductCCTSTest", produces = "text/plain")
    public String startCCTSVerification() {
        return starter.startCCTSTest();
    }

    @PostMapping("/api/v1/verifications")
    public VerificationResponse verify(@RequestBody VerificationRequest request) {
        validateRunId(request.runId());
        Map<String, String> versions = request.serviceVersions();
        if (versions == null || versions.isEmpty() || versions.size() > 500
                || versions.entrySet().stream().anyMatch(entry ->
                !isSelectionValue(entry.getKey()) || !isSelectionValue(entry.getValue()))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "serviceVersions must map participant names to explicit nonblank versions");
        }
        try {
            CCTSTest result = starter.verify(request.runId(), Map.copyOf(versions));
            return VerificationResponse.from(result);
        } catch (SystemStarter.MissingVersionsException error) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, error.getMessage());
        }
    }

    @GetMapping("/api/v1/evidence")
    public EvidenceCount evidence(@RequestParam("runId") String runId) {
        validateRunId(runId);
        return new EvidenceCount(runId, events.countByRunId(runId));
    }

    @PostMapping("/cleanDB")
    @ResponseStatus(HttpStatus.OK)
    public void cleanAllDB() {
        if (!resetEnabled) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        starter.clearEvidence();
    }

    private static void validateRunId(String runId) {
        if (!EventLog.isValidRunId(runId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "runId must match [A-Za-z0-9][A-Za-z0-9._-]{0,127}");
        }
    }

    private static boolean isSelectionValue(String value) {
        return value != null && !value.isBlank() && value.length() <= 255 && value.indexOf(0) < 0;
    }

    public record VerificationRequest(String runId, Map<String, String> serviceVersions) {}

    public record EvidenceCount(String runId, long count) {}
}
