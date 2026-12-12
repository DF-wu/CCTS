package tw.dfder.ccts.services.pact_broker;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.springframework.stereotype.Service;
import org.springframework.web.util.UriUtils;
import tw.dfder.ccts.entity.Contract;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Map;
import java.util.regex.Pattern;

@Service("PactBrokerBusyBox")
public class PactBrokerBusyBox {
    private static final Pattern VERIFICATION_PATH = Pattern.compile(
            "(?:^|/)pacts/provider/([^/]+)/consumer/([^/]+)/pact-version/([0-9a-f]{40})"
                    + "(?:/metadata/[A-Za-z0-9_-]+)?/verification-results/[0-9]+$");
    private final PactBrokerConnector broker;

    public PactBrokerBusyBox(PactBrokerConnector broker) {
        this.broker = broker;
    }

    public record PactEvidence(Contract contract, boolean verified) {}

    public PactEvidence getEvidence(String provider, String consumer, Map<String, String> versions) {
        String consumerVersion = versions.get(consumer);
        String providerVersion = versions.get(provider);
        if (!versions.isEmpty() && (blank(consumerVersion) || blank(providerVersion))) {
            return new PactEvidence(null, false);
        }

        var matrix = broker.retrieveMatrix(provider, consumer, providerVersion, consumerVersion);
        String verifiedContent = verifiedPactContent(matrix, provider, consumer, providerVersion, consumerVersion);
        if (verifiedContent != null) {
            // The verification link identifies the content that was tested, even on Brokers that allow Pact overwrites.
            Contract pact = readMessagePact(broker.retrievePact(provider, consumer, "pact-version", verifiedContent),
                    provider, consumer);
            return new PactEvidence(pact, pact != null);
        }
        String selector = consumerVersion == null ? "latest" : "version";
        Contract pact = readMessagePact(broker.retrievePact(provider, consumer, selector, consumerVersion),
                provider, consumer);
        return new PactEvidence(pact, false);
    }

    private static String verifiedPactContent(JsonObject matrix, String provider, String consumer,
                                              String providerVersion, String consumerVersion) {
        JsonArray rows = array(matrix, "matrix");
        if (rows == null) {
            return null;
        }
        JsonObject selected = null;
        for (JsonElement element : rows) {
            if (!element.isJsonObject()) {
                return null;
            }
            JsonObject row = element.getAsJsonObject();
            if (row.has("ignored") && !booleanIs(row, "ignored", false)) {
                continue;
            }
            if (matches(object(row, "provider"), provider, providerVersion)
                    && matches(object(row, "consumer"), consumer, consumerVersion)) {
                if (selected != null) {
                    return null;
                }
                selected = row;
            }
        }
        JsonObject verification = object(selected, "verificationResult");
        if (!booleanIs(verification, "success", true)) {
            return null;
        }
        String href = text(object(object(verification, "_links"), "self"), "href");
        if (href == null) {
            return null;
        }
        // Match raw path segments before decoding names. Never follow the advertised link.
        URI link;
        try {
            link = URI.create(href);
        } catch (IllegalArgumentException malformed) {
            return null;
        }
        if (link.isOpaque()) {
            return null;
        }
        var match = VERIFICATION_PATH.matcher(link.getRawPath());
        if (!match.find()
                || !provider.equals(UriUtils.decode(match.group(1), StandardCharsets.UTF_8))
                || !consumer.equals(UriUtils.decode(match.group(2), StandardCharsets.UTF_8))) {
            return null;
        }
        return match.group(3);
    }

    private static boolean matches(JsonObject participant, String name, String expectedVersion) {
        String version = text(object(participant, "version"), "number");
        return name.equals(text(participant, "name"))
                && !blank(version)
                && (expectedVersion == null || expectedVersion.equals(version));
    }

    private static Contract readMessagePact(JsonObject pact, String provider, String consumer) {
        if (!provider.equals(text(object(pact, "provider"), "name"))
                || !consumer.equals(text(object(pact, "consumer"), "name"))) {
            return null;
        }
        JsonArray messages = array(pact, "messages");
        boolean typedInteractions = messages == null;
        if (typedInteractions) {
            messages = array(pact, "interactions");
        }
        if (messages == null) {
            return null;
        }

        ArrayList<String> descriptions = new ArrayList<>();
        for (JsonElement element : messages) {
            if (!element.isJsonObject()) {
                return null;
            }
            JsonObject interaction = element.getAsJsonObject();
            if (typedInteractions && !"Asynchronous/Messages".equals(text(interaction, "type"))) {
                continue;
            }
            String description = text(interaction, "description");
            if (blank(description)) {
                return null;
            }
            descriptions.add(description);
        }

        if (descriptions.isEmpty()) {
            return null;
        }
        Contract contract = new Contract();
        contract.setConsumerName(consumer);
        contract.setProviderName(provider);
        contract.setTestCaseIds(descriptions);
        return contract;
    }

    private static JsonObject object(JsonObject parent, String name) {
        JsonElement value = parent == null ? null : parent.get(name);
        return value != null && value.isJsonObject() ? value.getAsJsonObject() : null;
    }

    private static JsonArray array(JsonObject parent, String name) {
        JsonElement value = parent == null ? null : parent.get(name);
        return value != null && value.isJsonArray() ? value.getAsJsonArray() : null;
    }

    private static String text(JsonObject parent, String name) {
        JsonElement value = parent == null ? null : parent.get(name);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()
                ? value.getAsString() : null;
    }

    private static boolean booleanIs(JsonObject parent, String name, boolean expected) {
        JsonElement value = parent == null ? null : parent.get(name);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean()
                && value.getAsBoolean() == expected;
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
