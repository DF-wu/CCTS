package tw.dfder.ccts.services;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import tw.dfder.ccts.configuration.ServiceConfigure;
import tw.dfder.ccts.entity.Contract;
import tw.dfder.ccts.entity.EventLog;
import tw.dfder.ccts.entity.cctsresultmodel.CCTSResult;
import tw.dfder.ccts.entity.cctsresultmodel.CCTSTest;
import tw.dfder.ccts.entity.cctsresultmodel.CCTSTestStage;
import tw.dfder.ccts.repository.CCTSTestRepository;
import tw.dfder.ccts.repository.EventLogRepository;
import tw.dfder.ccts.services.pact_broker.PactBrokerBusyBox;
import tw.dfder.ccts.services.pact_broker.PactBrokerBusyBox.PactEvidence;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.returnsFirstArg;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SystemStarterTest {
    private static final Map<String, String> VERSIONS = Map.of("order", "1", "payment", "2");
    private final ServiceConfigure config = new ServiceConfigure();
    private final EventLogRepository events = mock(EventLogRepository.class);
    private final PactBrokerBusyBox broker = mock(PactBrokerBusyBox.class);
    private final CCTSTestRepository reports = mock(CCTSTestRepository.class);
    private final SystemStarter starter = new SystemStarter(new CCTSVerifier(events, broker), mock(DBCleaner.class),
            new DocumentVerifier(new CCTSDocumentParser(config)), reports);

    @BeforeEach
    void setUp() {
        config.cctsFiles = new Resource[]{model("A", "request", true), model("B", "request", false)};
        when(reports.save(any(CCTSTest.class))).thenAnswer(returnsFirstArg());
    }

    @Test
    void sharesEvidenceAcrossScenariosButRefreshesItOnTheNextEvaluation() {
        EventLog request = new EventLog(1, "order", "payment", "request", null);
        EventLog reply = new EventLog(2, "payment", "order", "reply", null);
        when(events.streamByRunId("run")).thenReturn(Stream.of(reply)).thenReturn(Stream.of(request, reply));
        when(broker.getEvidence("order", "payment", VERSIONS))
                .thenReturn(new PactEvidence(null, false)).thenReturn(verified("request"));
        when(broker.getEvidence("payment", "order", VERSIONS)).thenReturn(verified("reply"));

        CCTSTest first = starter.verify("run", VERSIONS);

        assertThat(first.getResults()).hasSize(2).allSatisfy(result -> {
            assertThat(result.isStagePassed(CCTSTestStage.EVENTLOG_STAGE)).isFalse();
            assertThat(result.isStagePassed(CCTSTestStage.CONTRACT_TEST_STAGE)).isFalse();
        });
        assertThat(first.getResults().get(0).getContractVerificationResults()).hasSize(2);
        assertThat(first.getResults().get(1).getContractVerificationResults()).containsOnlyKeys("1: order → payment");
        verify(events).streamByRunId("run");
        verify(broker).getEvidence("order", "payment", VERSIONS);

        assertThat(starter.verify("run", VERSIONS).isCctsTestResult()).isTrue();
        verify(events, times(2)).streamByRunId("run");
        verify(broker, times(2)).getEvidence("order", "payment", VERSIONS);
        verify(broker, times(2)).getEvidence("payment", "order", VERSIONS);
    }

    @Test
    void cannotCombineTwoDifferentContractsForTheSameVersionPair() {
        config.cctsFiles = new Resource[]{model("A", "request", false), model("B", "retry", false)};
        when(events.streamByRunId("run")).thenReturn(Stream.of(
                new EventLog(1, "order", "payment", "request", null),
                new EventLog(2, "order", "payment", "retry", null)));
        when(broker.getEvidence("order", "payment", VERSIONS))
                .thenReturn(verified("request")).thenReturn(verified("retry"));

        CCTSTest report = starter.verify("run", VERSIONS);

        assertThat(report.isCctsTestResult()).isFalse();
        assertThat(report.getResults()).extracting(CCTSResult::isTestResult).containsExactly(true, false);
        assertThat(report.getResults().get(1).isStagePassed(CCTSTestStage.CONTRACT_RETRIEVAL_STAGE)).isFalse();
    }

    @Test
    void closesTheStreamAndNeverVerifiesAPartialRead() {
        Runnable close = mock(Runnable.class);
        Stream<EventLog> incomplete = Stream.concat(
                Stream.of(new EventLog(1, "order", "payment", "request", null)),
                Stream.generate(() -> { throw new IllegalStateException("cursor failed"); }));
        when(events.streamByRunId("run")).thenReturn(incomplete.onClose(close));

        assertThatThrownBy(() -> starter.verify("run", VERSIONS))
                .isInstanceOf(IllegalStateException.class).hasMessage("cursor failed");
        verify(close).run();
        verifyNoInteractions(broker, reports);
    }

    @Test
    void validatesAllModelsAndVersionsBeforeFetchingEvidence() {
        assertThatThrownBy(() -> starter.verify("run", Map.of("order", "1")))
                .isInstanceOf(SystemStarter.MissingVersionsException.class);
        verifyNoInteractions(events, broker, reports);

        config.cctsFiles = new Resource[]{new ByteArrayResource("title: incomplete".getBytes(StandardCharsets.UTF_8))};
        assertThat(starter.verify("run", VERSIONS).isCctsTestResult()).isFalse();
        verifyNoInteractions(events, broker);
    }

    private static PactEvidence verified(String description) {
        Contract pact = new Contract();
        pact.setTestCaseIds(new ArrayList<>(List.of(description)));
        return new PactEvidence(pact, true);
    }

    private static Resource model(String title, String interaction, boolean includeReply) {
        String yaml = """
                CCTSVersion: "0.12"
                title: %s
                startAt: start
                states:
                  - stateName: start
                    nextState: {stateName: requested, provider: order, consumer: payment, testCaseId: %s}
                  - stateName: requested
                """.formatted(title, interaction);
        if (includeReply) {
            yaml += """
                        nextState: {stateName: confirmed, provider: payment, consumer: order, testCaseId: reply}
                      - stateName: confirmed
                    """;
        }
        return new ByteArrayResource((yaml + "    end: true\n").getBytes(StandardCharsets.UTF_8), title);
    }
}
