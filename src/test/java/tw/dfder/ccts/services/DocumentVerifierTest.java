package tw.dfder.ccts.services;

import org.junit.jupiter.api.Test;
import tw.dfder.ccts.configuration.ServiceConfigure;
import tw.dfder.ccts.entity.CCTSStatusCode;
import tw.dfder.ccts.entity.cctsdocumentmodel.CCTSDocument;
import tw.dfder.ccts.entity.cctsdocumentmodel.NextState;
import tw.dfder.ccts.entity.cctsdocumentmodel.SimpleState;
import tw.dfder.ccts.entity.cctsresultmodel.CCTSResult;
import tw.dfder.ccts.entity.cctsresultmodel.CCTSTest;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DocumentVerifierTest {
    private final DocumentVerifier verifier = new DocumentVerifier(new CCTSDocumentParser(new ServiceConfigure()));

    @Test
    void approvesASingleConnectedPath() {
        CCTSResult result = verify(model(
                "start",
                state("start", edge("review", "submit", "customer", "approver")),
                state("review", edge("end", "approve", "approver", "customer")),
                terminal("end")
        ));

        assertThat(result.getTestProgress().get(0).isTestResult()).isTrue();
        assertThat(result.getTestProgress().get(1).isTestResult()).isTrue();
    }

    @Test
    void seesBothPathsWhenBranchesReconverge() {
        CCTSDocument document = model(
                "start",
                state("start", edge("approved", "approve", "customer", "approver"),
                        edge("canceled", "cancel", "customer", "approver")),
                state("approved", edge("end", "settle", "approver", "customer")),
                state("canceled", edge("end", "revert", "approver", "customer")),
                terminal("end")
        );
        ArrayList<ArrayList<NextState>> paths = new ArrayList<>();

        assertThat(CCTSDocumentParser.pathFinder(
                document, document.findSimpleState("start"), new ArrayList<>(), paths))
                .isEqualTo(CCTSStatusCode.ALLGREEN);
        assertThat(paths).hasSize(2);
        assertThat(paths.get(0)).extracting(NextState::getTestCaseId).containsExactly("approve", "settle");
        assertThat(paths.get(1)).extracting(NextState::getTestCaseId).containsExactly("cancel", "revert");
        assertThat(verify(document).getTestProgress().get(1).isTestResult()).isTrue();
    }

    @Test
    void rejectsACyclicBranchEvenWhenAnotherBranchTerminates() {
        CCTSResult result = verify(model(
                "start",
                state("start", edge("end", "approve", "customer", "approver"),
                        edge("loop", "retry", "customer", "approver")),
                state("loop", edge("loop", "again", "approver", "approver")),
                terminal("end")
        ));

        assertThat(result.getPathConstructionAndVerificationErrors())
                .containsExactly(CCTSStatusCode.CYCLIC_PATH_FOUND);
    }

    @Test
    void rejectsAnUnreachableTerminal() {
        CCTSResult result = verify(model(
                "start",
                state("start", edge("end", "submit", "customer", "approver")),
                terminal("end"),
                terminal("orphan")
        ));

        assertThat(result.getPathConstructionAndVerificationErrors())
                .containsExactly(CCTSStatusCode.CCTSDOCUMENT_ERROR_STATE_NOT_REACHABLE);
    }

    @Test
    void rejectsAnUnknownStartStateAsADocumentError() {
        CCTSResult result = verify(model(
                "missing",
                state("start", edge("end", "submit", "customer", "approver")),
                terminal("end")
        ));

        assertThat(result.getDocumentStageVerificationErrors())
                .containsExactly(CCTSStatusCode.CCTSDOCUMENT_STATE_NAME_NOT_FOUND);
    }

    @Test
    void rejectsEmptyOptionsAsADocumentError() {
        SimpleState start = state("start", edge("end", "submit", "customer", "approver"));
        start.setNextState(null);
        start.setOptions(new ArrayList<>());

        CCTSResult result = verify(model("start", start, terminal("end")));

        assertThat(result.getDocumentStageVerificationErrors())
                .containsExactly(CCTSStatusCode.CCTSDOCUMENT_REQUIRED_PROPERTIES_NULL_ERROR);
    }

    @Test
    void rejectsAnUnconnectedProvider() {
        CCTSResult result = verify(model(
                "start",
                state("start", edge("review", "submit", "customer", "approver")),
                state("review", edge("end", "approve", "other", "customer")),
                terminal("end")
        ));

        assertThat(result.getPathConstructionAndVerificationErrors())
                .containsExactly(CCTSStatusCode.PATH_NOT_CONNECTED);
    }

    @Test
    void stopsEnumeratingWhenACompactGraphProducesTooManyRoutes() {
        CCTSDocument model = branchingModel("checkout", 11, "final");
        ArrayList<ArrayList<NextState>> paths = new ArrayList<>();

        assertThat(CCTSDocumentParser.pathFinder(
                model, model.findSimpleState("step-0"), new ArrayList<>(), paths))
                .isEqualTo(CCTSStatusCode.GRAPH_COMPLEXITY_LIMIT_EXCEEDED);
        assertThat(paths).isEmpty();
    }

    @Test
    void boundsTheCombinedReportSizeWhenLabelsRepeatAcrossManyPaths() {
        String repeatedId = "核".repeat(1600);
        CCTSTest test = new CCTSTest();
        test.addDocuments(new ArrayList<>(List.of(
                branchingModel("model one", 10, repeatedId),
                branchingModel("model two", 10, repeatedId)
        )));

        verifier.verifyDirector(test);

        assertThat(test.getResults().get(0).getTestProgress().get(1).isTestResult()).isTrue();
        assertThat(test.getResults().get(1).getPathConstructionAndVerificationErrors())
                .containsExactly(CCTSStatusCode.REPORT_SIZE_LIMIT_EXCEEDED);
    }

    @Test
    void rejectsEmbeddedNulInIdentityFieldsUsedAsBsonKeys() {
        CCTSResult result = verify(model(
                "start",
                state("start", edge("end", "submit" + (char) 0, "customer", "approver")),
                terminal("end")
        ));

        assertThat(result.getDocumentStageVerificationErrors())
                .containsExactly(CCTSStatusCode.CCTSDOCUMENT_REQUIRED_PROPERTIES_NULL_ERROR);
    }

    private static CCTSDocument branchingModel(String title, int forks, String finalTestCase) {
        SimpleState[] states = new SimpleState[forks + 2];
        for (int step = 0; step < forks; step++) {
            String target = "step-" + (step + 1);
            states[step] = state("step-" + step, edge(target, "approve", "service", "service"),
                    edge(target, "cancel", "service", "service"));
        }
        states[forks] = state("step-" + forks, edge("complete", finalTestCase, "service", "service"));
        states[forks + 1] = terminal("complete");
        CCTSDocument model = model("step-0", states);
        model.setTitle(title);
        return model;
    }

    private CCTSResult verify(CCTSDocument document) {
        CCTSTest test = new CCTSTest();
        test.addDocuments(new ArrayList<>(List.of(document)));
        verifier.verifyDirector(test);
        return test.getResults().get(0);
    }

    private static CCTSDocument model(String startAt, SimpleState... states) {
        CCTSDocument document = new CCTSDocument();
        document.setTitle("checkout");
        document.setCCTSVersion("0.12");
        document.setStartAt(startAt);
        document.setStates(new ArrayList<>(Arrays.asList(states)));
        return document;
    }

    private static SimpleState state(String name, NextState... transitions) {
        SimpleState state = new SimpleState();
        state.setStateName(name);
        if (transitions.length == 1) {
            state.setNextState(transitions[0]);
        } else {
            state.setOptions(new ArrayList<>(Arrays.asList(transitions)));
        }
        return state;
    }

    private static SimpleState terminal(String name) {
        SimpleState state = new SimpleState();
        state.setStateName(name);
        state.setEnd(true);
        return state;
    }

    private static NextState edge(String target, String testCase, String provider, String consumer) {
        NextState transition = new NextState();
        transition.setStateName(target);
        transition.setTestCaseId(testCase);
        transition.setProvider(provider);
        transition.setConsumer(consumer);
        return transition;
    }
}
