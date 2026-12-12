package tw.dfder.ccts.services;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import tw.dfder.ccts.configuration.ServiceConfigure;
import tw.dfder.ccts.entity.CCTSStatusCode;
import tw.dfder.ccts.entity.cctsdocumentmodel.NextState;
import tw.dfder.ccts.entity.cctsresultmodel.CCTSResult;
import tw.dfder.ccts.entity.cctsresultmodel.CCTSTest;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;

import static org.assertj.core.api.Assertions.assertThat;

class CCTSDocumentParserTest {
    private static final String ARCHIVED_POSITIVE_MODEL = "inactiveDocument/PDVPS_saga_pass_CASE_CCTS-T-07.yaml";
    private final ServiceConfigure config = new ServiceConfigure();
    private final CCTSDocumentParser parser = new CCTSDocumentParser(config);

    @Test
    void rejectsAnEmptyResourceSet() {
        config.cctsFiles = new Resource[0];
        CCTSTest result = new CCTSTest();

        assertThat(parser.parseDocuments(result)).isEqualTo(CCTSStatusCode.CCTSDOCUMENT_PARSE_ERROR);
        assertThat(result.getDocumentErrors()).singleElement()
                .satisfies(error -> assertThat(error.getError()).contains("No CCTS model files"));
    }

    @Test
    void rejectsAnEmptyYamlDocument() {
        assertRejected("# an empty document\n");
    }

    @Test
    void rejectsAnExplicitGlobalTag() {
        assertRejected("!!java.lang.String checkout\n");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "title: &name checkout\nstartAt: *name\n",
            "states: [&state {stateName: started}, *state]\n"
    })
    void rejectsScalarAndCollectionAliasesBeforeConstructingModels(String yaml) {
        config.cctsFiles = new Resource[]{yamlResource("alias.yaml", yaml)};
        CCTSTest result = new CCTSTest();

        assertThat(parser.parseDocuments(result)).isEqualTo(CCTSStatusCode.CCTSDOCUMENT_PARSE_ERROR);
        assertThat(result.getResults()).isEmpty();
        assertThat(result.getDocumentErrors()).singleElement().satisfies(error -> {
            assertThat(error.getDocument_file_name()).isEqualTo("alias.yaml");
            assertThat(error.getError()).contains("YAML aliases");
        });
    }

    @Test
    void treatsQuotedAliasSyntaxAsText() {
        config.cctsFiles = new Resource[]{yamlResource("literal.yaml", "title: '*name'\n")};
        CCTSTest result = new CCTSTest();

        assertThat(parser.parseDocuments(result)).isEqualTo(CCTSStatusCode.ALLGREEN);
        assertThat(result.getResults().get(0).getDocument().getTitle()).isEqualTo("*name");
    }

    @Test
    void rejectsDuplicateYamlKeys() {
        assertRejected("""
                CCTSVersion: "0.12"
                title: checkout
                title: overwrite
                startAt: started
                states: []
                """);
    }

    @Test
    void rejectsOversizedCombinedModelInput() {
        config.cctsFiles = new Resource[5];
        for (int file = 0; file < config.cctsFiles.length; file++) {
            config.cctsFiles[file] = yamlResource("model-" + file + ".yaml",
                    "CCTSVersion: \"0.12\"\ntitle: model-" + file + "\n# " + "x".repeat(220_000));
        }
        CCTSTest result = new CCTSTest();

        assertThat(parser.parseDocuments(result)).isEqualTo(CCTSStatusCode.CCTSDOCUMENT_PARSE_ERROR);
        assertThat(result.getResults()).isEmpty();
        assertThat(result.getDocumentErrors()).singleElement().satisfies(error -> {
            assertThat(error.getDocument_file_name()).isEqualTo("model-4.yaml");
            assertThat(error.getError()).contains("1 MiB");
        });
    }

    @Test
    void rejectsAnOversizedNumberOfModelFiles() {
        config.cctsFiles = new Resource[17];
        for (int file = 0; file < config.cctsFiles.length; file++) {
            config.cctsFiles[file] = yamlResource("model-" + file + ".yaml", "title: model-" + file);
        }
        CCTSTest result = new CCTSTest();

        assertThat(parser.parseDocuments(result)).isEqualTo(CCTSStatusCode.CCTSDOCUMENT_PARSE_ERROR);
        assertThat(result.getDocumentErrors()).singleElement()
                .satisfies(error -> assertThat(error.getError()).contains("16 model files"));
    }

    @Test
    void reportsTheFilenameAndTitleWhenTwoModelsHaveTheSameTitle() {
        String model = """
                CCTSVersion: "0.12"
                title: checkout
                startAt: started
                states: []
                """;
        config.cctsFiles = new Resource[]{yamlResource("one.yaml", model), yamlResource("two.yaml", model)};
        CCTSTest test = new CCTSTest();

        assertThat(new DocumentVerifier(parser).prepareDocumentVerify(test))
                .isEqualTo(CCTSStatusCode.CCTSDOCUMENT_DUPLICATED_TITLE_ERROR);
        assertThat(test.isDuplicatedTitle()).isTrue();
        assertThat(test.getDocumentErrors()).singleElement().satisfies(error -> {
            assertThat(error.getDocument_file_name()).isEqualTo("two.yaml");
            assertThat(error.getError()).contains("checkout", "one.yaml");
        });
    }

    @Test
    void reportsTheSpellingMismatchInTheArchivedPositiveModel() {
        CCTSResult result = verify(new ClassPathResource(ARCHIVED_POSITIVE_MODEL));
        assertThat(result.getDocumentStageVerificationErrors())
                .containsExactly(CCTSStatusCode.CCTSDOCUMENT_STATE_NAME_NOT_FOUND);
    }

    @Test
    void constructsTheThreeThesisModelRoutesWithTheStateNameSpellingCorrected() throws IOException {
        String source = new ClassPathResource(ARCHIVED_POSITIVE_MODEL).getContentAsString(StandardCharsets.UTF_8);
        CCTSResult result = verify(yamlResource("CCTS-T-07-corrected.yaml",
                source.replace("stateName: Payment  processed", "stateName: Payment processed")));

        assertThat(result.getDocument().getCCTSVersion()).isEqualTo("0.12");
        assertThat(result.getTestProgress().get(0).isTestResult()).isTrue();
        assertThat(result.getTestProgress().get(1).isTestResult()).isTrue();
        var paths = new ArrayList<ArrayList<NextState>>();
        var model = result.getDocument();
        assertThat(CCTSDocumentParser.pathFinder(model, model.findSimpleState(model.getStartAt()),
                new ArrayList<>(), paths)).isEqualTo(CCTSStatusCode.ALLGREEN);
        assertThat(paths).hasSize(3);
    }

    private CCTSResult verify(Resource resource) {
        config.cctsFiles = new Resource[]{resource};
        CCTSTest test = new CCTSTest();
        DocumentVerifier verifier = new DocumentVerifier(parser);

        assertThat(verifier.prepareDocumentVerify(test)).isEqualTo(CCTSStatusCode.ALLGREEN);
        return verifier.verifyDirector(test).getResults().get(0);
    }

    private static Resource yamlResource(String filename, String yaml) {
        return new ByteArrayResource(yaml.getBytes(StandardCharsets.UTF_8), filename) {
            @Override
            public String getFilename() {
                return filename;
            }
        };
    }

    private void assertRejected(String yaml) {
        config.cctsFiles = new Resource[]{yamlResource("checkout.yaml", yaml)};
        CCTSTest result = new CCTSTest();

        assertThat(parser.parseDocuments(result)).isEqualTo(CCTSStatusCode.CCTSDOCUMENT_PARSE_ERROR);
        assertThat(result.getDocumentErrors()).singleElement()
                .satisfies(error -> assertThat(error.getDocument_file_name()).isEqualTo("checkout.yaml"));
    }
}
