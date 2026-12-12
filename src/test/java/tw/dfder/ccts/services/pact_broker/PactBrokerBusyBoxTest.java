package tw.dfder.ccts.services.pact_broker;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tw.dfder.ccts.configuration.ServiceConfigure;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class PactBrokerBusyBoxTest {
    private static final String PROVIDER = "Payment+ledger";
    private static final String CONSUMER = "Order intake";
    private static final Map<String, String> VERSIONS = Map.of(PROVIDER, "provider+v2", CONSUMER, "consumer/v1");
    private static final String SHA = "5a1e65ff6eea433cb3a117ab5e49bce09ad9e820";
    private static final String RESULT_PATH = "/pacts/provider/Payment%2Bledger/consumer/Order%20intake"
            + "/pact-version/" + SHA + "/verification-results/1";
    private static final String RESULT_URL = "https://irrelevant-host.example/broker" + RESULT_PATH;
    private static final String MESSAGE_PACT = """
            {
              "consumer":{"name":"Order intake"},
              "provider":{"name":"Payment+ledger"},
              "messages":[{"description":"charge-request","contents":{"amount":10}}],
              "metadata":{"pactSpecification":{"version":"3.0.0"}}
            }
            """;
    private static final String VERIFIED_MATRIX = """
            {
              "matrix":[{
                "consumer":{"name":"Order intake","version":{"number":"consumer/v1"}},
                "provider":{"name":"Payment+ledger","version":{"number":"provider+v2"}},
                "verificationResult":{
                  "success":true,
                  "_links":{"self":{"href":"%s"}}
                }
              }]
            }
            """.formatted(RESULT_URL);

    private HttpServer server;
    private PactBrokerBusyBox broker;
    private final AtomicReference<String> pactPath = new AtomicReference<>();
    private final AtomicReference<String> matrixQuery = new AtomicReference<>();
    private final AtomicReference<String> authorization = new AtomicReference<>();
    private String pactBody = MESSAGE_PACT;
    private String matrixBody = """
            {"matrix":[]}
            """;
    private int pactStatus = 200;

    @BeforeEach
    void startBroker() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/broker/pacts/", exchange -> {
            pactPath.set(exchange.getRequestURI().getRawPath());
            respond(exchange, pactStatus, pactBody);
        });
        server.createContext("/broker/matrix", exchange -> {
            matrixQuery.set(exchange.getRequestURI().getRawQuery());
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            respond(exchange, 200, matrixBody);
        });
        server.start();
        ServiceConfigure config = new ServiceConfigure();
        config.pactBrokerUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/broker/";
        broker = new PactBrokerBusyBox(new PactBrokerConnector(config, "reader", "secret"));
    }

    @AfterEach
    void stopBroker() {
        server.stop(0);
    }

    @Test
    void encodesPactParticipantNamesRelativeToTheConfiguredBrokerPath() {
        assertThat(broker.getEvidence(PROVIDER, CONSUMER, Map.of()).contract().getTestCaseIds())
                .isEqualTo(List.of("charge-request"));
        assertThat(pactPath.get()).isEqualTo("/broker/pacts/provider/Payment%2Bledger/consumer/Order%20intake/latest");
        assertThat(matrixQuery.get()).contains("q%5B%5D%5Blatest%5D=true");
    }

    @Test
    void rejectsBrokerResponseForADifferentConsumer() {
        pactBody = MESSAGE_PACT.replace("Order intake", "Unrelated service");
        assertThat(broker.getEvidence(PROVIDER, CONSUMER, Map.of()).contract()).isNull();
    }

    @Test
    void requestsExactVersionsAndReadsTheContentIdentifiedBySuccessfulVerification() {
        matrixBody = VERIFIED_MATRIX;

        var evidence = broker.getEvidence(PROVIDER, CONSUMER, VERSIONS);

        assertThat(evidence.verified()).isTrue();
        assertThat(evidence.contract().getTestCaseIds()).containsExactly("charge-request");
        assertThat(pactPath.get()).endsWith("/pact-version/" + SHA);
        assertThat(matrixQuery.get()).isEqualTo(
                "latestby=cvpv&q%5B%5D%5Bpacticipant%5D=Order%20intake&q%5B%5D%5Bversion%5D=consumer%2Fv1"
                        + "&q%5B%5D%5Bpacticipant%5D=Payment%2Bledger&q%5B%5D%5Bversion%5D=provider%2Bv2");
        assertThat(authorization.get()).isEqualTo("Basic cmVhZGVyOnNlY3JldA==");
    }

    @Test
    void acceptsRelativeVerificationPathsWithBrokerMetadata() {
        String path = RESULT_PATH.replace("/verification-results/", "/metadata/YWJj/verification-results/");
        matrixBody = VERIFIED_MATRIX.replace(RESULT_URL, path);

        assertThat(broker.getEvidence(PROVIDER, CONSUMER, VERSIONS).verified()).isTrue();
        assertThat(pactPath.get()).endsWith("/pact-version/" + SHA);
    }

    @Test
    void requiresTheVerificationResourceForTheSelectedParticipants() {
        for (String href : List.of(
                "/matrix?next=" + RESULT_PATH,
                "/matrix#" + RESULT_PATH,
                "not a URI" + RESULT_PATH,
                "urn:opaque:" + RESULT_PATH,
                RESULT_PATH.replace("Payment%2Bledger", "Other"),
                RESULT_PATH.replace("Order%20intake", "Other"),
                RESULT_PATH.replace("/verification-results/1", "/verification-results/latest"),
                RESULT_PATH + "/triggered-webhooks")) {
            matrixBody = VERIFIED_MATRIX.replace(RESULT_URL, href);

            assertThat(broker.getEvidence(PROVIDER, CONSUMER, VERSIONS).verified()).as(href).isFalse();
            assertThat(pactPath.get()).endsWith("/version/consumer%2Fv1");
        }
    }

    @Test
    void doesNotSelectLatestForAServiceMissingFromAnExplicitVersionMap() {
        matrixBody = VERIFIED_MATRIX;

        var evidence = broker.getEvidence(PROVIDER, CONSUMER, Map.of(PROVIDER, "provider+v2"));

        assertThat(evidence.verified()).isFalse();
        assertThat(evidence.contract()).isNull();
        assertThat(matrixQuery.get()).isNull();
    }

    @Test
    void rejectsSuccessForTheWrongVersion() {
        matrixBody = VERIFIED_MATRIX.replace("provider+v2", "provider+v3");

        var evidence = broker.getEvidence(PROVIDER, CONSUMER, VERSIONS);

        assertThat(evidence.verified()).isFalse();
        assertThat(evidence.contract().getTestCaseIds()).containsExactly("charge-request");
        assertThat(pactPath.get()).endsWith("/version/consumer%2Fv1");
    }

    @Test
    void failsClosedWhenVerificationIsUnknownOrMalformed() {
        for (String value : List.of("null", "false", "\"true\"")) {
            matrixBody = VERIFIED_MATRIX.replace("\"success\":true", "\"success\":" + value);
            assertThat(broker.getEvidence(PROVIDER, CONSUMER, VERSIONS).verified()).isFalse();
        }
    }

    @Test
    void failsClosedWhenVerifiedPactContentIsUnavailable() {
        matrixBody = VERIFIED_MATRIX;
        pactStatus = 404;

        var evidence = broker.getEvidence(PROVIDER, CONSUMER, VERSIONS);

        assertThat(evidence.verified()).isFalse();
        assertThat(evidence.contract()).isNull();
        assertThat(pactPath.get()).endsWith("/pact-version/" + SHA);
    }

    @Test
    void mapsOnlyAsynchronousInteractionsInAMixedV4Pact() {
        pactBody = """
                {
                  "consumer":{"name":"Order intake"},
                  "provider":{"name":"Payment+ledger"},
                  "interactions":[
                    {"description":"health","type":"Synchronous/HTTP"},
                    {"description":"charge-request","type":"Asynchronous/Messages"}
                  ],
                  "metadata":{"pactSpecification":{"version":"4.0"}}
                }
                """;
        assertThat(broker.getEvidence(PROVIDER, CONSUMER, Map.of()).contract().getTestCaseIds())
                .containsExactly("charge-request");
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] content = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/hal+json");
        exchange.sendResponseHeaders(status, content.length);
        try (var response = exchange.getResponseBody()) {
            response.write(content);
        }
    }
}
