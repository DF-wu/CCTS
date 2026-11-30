package tw.dfder.ccts.services.pact_broker;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.Strictness;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.util.UriUtils;
import tw.dfder.ccts.configuration.ServiceConfigure;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Service
public class PactBrokerConnector {
    private static final Logger log = LoggerFactory.getLogger(PactBrokerConnector.class);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(5);
    private static final Gson JSON = new GsonBuilder().setStrictness(Strictness.STRICT).create();

    private final String baseUrl;
    private final String authorization;
    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(REQUEST_TIMEOUT)
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    public PactBrokerConnector(ServiceConfigure config,
                               @Value("${ccts.pact-broker-username:}") String username,
                               @Value("${ccts.pact-broker-password:}") String password) {
        URI broker = URI.create(config.pactBrokerUrl);
        if (!("https".equalsIgnoreCase(broker.getScheme()) || "http".equalsIgnoreCase(broker.getScheme()))
                || broker.getHost() == null || broker.getUserInfo() != null
                || broker.getQuery() != null || broker.getFragment() != null) {
            throw new IllegalArgumentException("Configure an HTTP(S) Pact Broker base URL without credentials, query or fragment");
        }
        if (username.isEmpty() != password.isEmpty() || username.contains(":")) {
            throw new IllegalArgumentException("Configure both Pact Broker username and password for basic authentication");
        }
        this.baseUrl = broker.toString().replaceFirst("/+$", "");
        this.authorization = username.isEmpty() ? null : "Basic " + Base64.getEncoder()
                .encodeToString((username + ":" + password).getBytes(StandardCharsets.UTF_8));
    }

    JsonObject retrievePact(String provider, String consumer, String selector, String identifier) {
        String path = "/pacts/provider/" + encode(provider) + "/consumer/" + encode(consumer) + "/" + selector;
        if (identifier != null) {
            path += "/" + encode(identifier);
        }
        return getJson(URI.create(baseUrl + path), "pact");
    }

    JsonObject retrieveMatrix(String provider, String consumer, String providerVersion, String consumerVersion) {
        String query = "?latestby=cvpv" + matrixSelector(consumer, consumerVersion);
        if (!provider.equals(consumer)) {
            query += matrixSelector(provider, providerVersion);
        }
        return getJson(URI.create(baseUrl + "/matrix" + query), "matrix");
    }

    private static String matrixSelector(String name, String version) {
        // Rack groups adjacent q[][key] parameters into the same selector. Preserve their order.
        return "&" + encode("q[][pacticipant]") + "=" + encode(name)
                + (version == null ? "&" + encode("q[][latest]") + "=true"
                                    : "&" + encode("q[][version]") + "=" + encode(version));
    }

    private static String encode(String value) {
        return UriUtils.encode(value, StandardCharsets.UTF_8);
    }

    private JsonObject getJson(URI uri, String operation) {
        var request = HttpRequest.newBuilder(uri)
                .timeout(REQUEST_TIMEOUT)
                .header("Accept", "application/hal+json, application/json")
                .GET();
        if (authorization != null) {
            request.header("Authorization", authorization);
        }

        var responseFuture = client.sendAsync(request.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        try {
            var response = responseFuture.get(REQUEST_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            if (response.statusCode() == 200) {
                return JSON.fromJson(response.body(), JsonObject.class);
            }
            log.warn("Pact Broker {} request returned HTTP {}", operation, response.statusCode());
        } catch (InterruptedException error) {
            responseFuture.cancel(true);
            Thread.currentThread().interrupt();
        } catch (TimeoutException error) {
            responseFuture.cancel(true);
            log.warn("Pact Broker {} request timed out", operation);
        } catch (ExecutionException | JsonParseException error) {
            log.warn("Pact Broker {} response was unavailable or invalid ({})", operation, error.getClass().getSimpleName());
        }
        return null;
    }
}
