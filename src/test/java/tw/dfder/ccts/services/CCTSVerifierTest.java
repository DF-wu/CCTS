package tw.dfder.ccts.services;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tw.dfder.ccts.entity.CCTSStatusCode;
import tw.dfder.ccts.entity.Contract;
import tw.dfder.ccts.entity.EventLog;
import tw.dfder.ccts.entity.cctsdocumentmodel.CCTSDocument;
import tw.dfder.ccts.entity.cctsdocumentmodel.NextState;
import tw.dfder.ccts.entity.cctsdocumentmodel.SimpleState;
import tw.dfder.ccts.entity.cctsresultmodel.CCTSResult;
import tw.dfder.ccts.entity.cctsresultmodel.CCTSResultRecord;
import tw.dfder.ccts.entity.cctsresultmodel.CCTSTest;
import tw.dfder.ccts.entity.cctsresultmodel.CCTSTestStage;
import tw.dfder.ccts.repository.EventLogRepository;
import tw.dfder.ccts.services.pact_broker.PactBrokerBusyBox;
import tw.dfder.ccts.services.pact_broker.PactBrokerBusyBox.PactEvidence;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CCTSVerifierTest {
    private static final String RUN = "candidate-1";
    private final EventLogRepository events = mock(EventLogRepository.class);
    private final PactBrokerBusyBox broker = mock(PactBrokerBusyBox.class);
    private final CCTSVerifier verifier = new CCTSVerifier(events, broker);

    @BeforeEach
    void selectPacts() {
        when(broker.getEvidence("gateway", "payment", Map.of())).thenReturn(pact("request"));
        when(broker.getEvidence("payment", "gateway", Map.of())).thenReturn(pact("response"));
    }

    @Test
    void acceptsTheEpochAndMatchesEventsByTimeRatherThanInsertionOrder() {
        when(events.streamByRunId(RUN)).thenReturn(Stream.of(
                event(1, "response", "payment", "gateway"),
                event(0, "request", "gateway", "payment")));

        CCTSResult result = verifier.verifyCCTSDelivery(resultFor(model()), RUN);

        assertThat(result.getPathVerificationResults()).hasSize(1).containsValue(CCTSStatusCode.ALLGREEN);
        assertThat(result.isTestResult()).isTrue();
        assertThat(result.isStagePassed(CCTSTestStage.PATH_VERIFY_STAGE)).isTrue();
    }

    @Test
    void distinguishesAnAbsentEventFromAnIncorrectTestCaseIdOnTheSameRoute() {
        when(events.streamByRunId(null)).thenReturn(Stream.of(event(1, "wrong", "gateway", "payment")));

        CCTSResult result = verifier.verifyCCTSDelivery(resultFor(model()));

        assertThat(result.getResultBetweenDeliveryAndEventLogs()).extracting(CCTSResultRecord::getResultCode)
                .containsExactly(CCTSStatusCode.ERROR_NO_MATCH_TESTCASEID_IN_EVENTLOGS,
                        CCTSStatusCode.ERROR_NO_EVENT_FOUND);
        assertThat(result.isTestResult()).isFalse();
    }

    @Test
    void neverCompletesTheSelectedRunUsingLegacyEvidence() {
        when(events.streamByRunId(RUN)).thenReturn(Stream.of(event(1, "request", "gateway", "payment")));
        when(events.streamByRunId(null)).thenReturn(Stream.of(event(2, "response", "payment", "gateway")));

        CCTSResult scoped = verifier.verifyCCTSDelivery(resultFor(model()), RUN);
        CCTSResult legacy = verifier.verifyCCTSDelivery(resultFor(model()));

        assertThat(scoped.isTestResult()).isFalse();
        assertThat(legacy.isTestResult()).isFalse();
    }

    @Test
    void tiedTimestampsCannotProveASequence() {
        when(events.streamByRunId(RUN)).thenReturn(Stream.of(
                event(2, "request", "gateway", "payment"),
                event(2, "response", "payment", "gateway")));

        CCTSResult result = verifier.verifyCCTSDelivery(resultFor(model()), RUN);

        assertThat(result.isStagePassed(CCTSTestStage.EVENTLOG_STAGE)).isTrue();
        assertThat(result.isStagePassed(CCTSTestStage.PATH_VERIFY_STAGE)).isFalse();
        assertThat(result.getPathVerificationResults())
                .containsValue(CCTSStatusCode.NOT_AT_LEAST_A_VALID_EVENTLOG_COMPOSITION_PATH_FOUND);
    }

    @Test
    void repeatedTransitionRequiresAnotherEventAtALaterTime() {
        CCTSDocument document = model();
        document.findSimpleState("charging").setNextState(delivery("retry", "payment", "gateway", "response"));
        document.getStates().add(state("retry", delivery("end", "gateway", "payment", "request")));
        when(events.streamByRunId(RUN)).thenReturn(Stream.of(
                event(1, "request", "gateway", "payment"),
                event(2, "response", "payment", "gateway"),
                event(1, "request", "gateway", "payment")));

        CCTSResult failed = verifier.verifyCCTSDelivery(resultFor(document), RUN);
        assertThat(failed.isTestResult()).isFalse();

        when(events.streamByRunId(RUN)).thenReturn(Stream.of(
                event(1, "request", "gateway", "payment"),
                event(2, "response", "payment", "gateway"),
                event(3, "request", "gateway", "payment")));
        CCTSResult passed = verifier.verifyCCTSDelivery(resultFor(document), RUN);
        assertThat(passed.isTestResult()).isTrue();
    }

    @Test
    void requiresEvidenceForEveryModeledPathIncludingOptionsToTheSameState() {
        CCTSDocument document = model();
        SimpleState charging = document.findSimpleState("charging");
        charging.setNextState(null);
        charging.setOptions(new ArrayList<>(List.of(
                delivery("end", "payment", "gateway", "response"),
                delivery("end", "payment", "gateway", "declined"))));
        Contract contract = pact("response").contract();
        contract.getTestCaseIds().add("declined");
        when(broker.getEvidence("payment", "gateway", Map.of())).thenReturn(new PactEvidence(contract, true));
        when(events.streamByRunId(RUN)).thenReturn(Stream.of(
                event(1, "request", "gateway", "payment"),
                event(2, "response", "payment", "gateway")));

        CCTSResult failed = verifier.verifyCCTSDelivery(resultFor(document), RUN);
        assertThat(failed.getPathVerificationResults().values()).containsExactly(
                CCTSStatusCode.ALLGREEN, CCTSStatusCode.NOT_AT_LEAST_A_VALID_EVENTLOG_COMPOSITION_PATH_FOUND);
        assertThat(failed.isTestResult()).isFalse();

        when(events.streamByRunId(RUN)).thenReturn(Stream.of(
                event(1, "request", "gateway", "payment"),
                event(2, "response", "payment", "gateway"),
                event(3, "declined", "payment", "gateway")));
        CCTSResult passed = verifier.verifyCCTSDelivery(resultFor(document), RUN);
        assertThat(passed.isTestResult()).isTrue();
    }

    @Test
    void requiresCurrentPactEvidenceEvenWithACompleteEventPath() {
        when(events.streamByRunId(RUN)).thenReturn(Stream.of(
                event(1, "request", "gateway", "payment"), event(2, "response", "payment", "gateway")));
        Map<String, String> versions = Map.of("gateway", "gateway-version", "payment", "payment-version");
        when(broker.getEvidence("gateway", "payment", versions))
                .thenReturn(new PactEvidence(pact("request").contract(), false));
        when(broker.getEvidence("payment", "gateway", versions)).thenReturn(pact("response"));

        CCTSResult result = verifier.verifyCCTSDelivery(resultFor(model()), RUN, versions);

        assertThat(result.isStagePassed(CCTSTestStage.PATH_VERIFY_STAGE)).isTrue();
        assertThat(result.isStagePassed(CCTSTestStage.CONTRACT_RETRIEVAL_STAGE)).isTrue();
        assertThat(result.isStagePassed(CCTSTestStage.CONTRACT_TEST_STAGE)).isFalse();
        assertThat(result.isTestResult()).isFalse();
        verify(broker).getEvidence("gateway", "payment", versions);
        verify(broker).getEvidence("payment", "gateway", versions);
    }

    @Test
    void verificationWithoutAnyDocumentCannotPass() {
        assertThat(new CCTSTest().checkOut()).isFalse();
    }

    private static CCTSResult resultFor(CCTSDocument document) {
        CCTSResult result = new CCTSResult(document);
        result.getTestProgress().get(0).setTestResult(true);
        result.getTestProgress().get(1).setTestResult(true);
        return result;
    }

    private static PactEvidence pact(String interaction) {
        Contract contract = new Contract();
        contract.setTestCaseIds(new ArrayList<>(List.of(interaction)));
        return new PactEvidence(contract, true);
    }

    private static EventLog event(long timestamp, String interaction, String provider, String consumer) {
        return new EventLog(timestamp, provider, consumer, interaction, null);
    }

    private static CCTSDocument model() {
        SimpleState start = state("start", delivery("charging", "gateway", "payment", "request"));
        SimpleState charging = state("charging", delivery("end", "payment", "gateway", "response"));
        SimpleState end = state("end", null);
        end.setEnd(true);
        CCTSDocument document = new CCTSDocument();
        document.setTitle("Charge an invoice");
        document.setStartAt("start");
        document.setStates(new ArrayList<>(List.of(start, charging, end)));
        return document;
    }

    private static SimpleState state(String name, NextState delivery) {
        SimpleState state = new SimpleState();
        state.setStateName(name);
        state.setNextState(delivery);
        return state;
    }

    private static NextState delivery(String destination, String provider, String consumer, String interaction) {
        NextState delivery = new NextState();
        delivery.setStateName(destination);
        delivery.setProvider(provider);
        delivery.setConsumer(consumer);
        delivery.setTestCaseId(interaction);
        return delivery;
    }
}
