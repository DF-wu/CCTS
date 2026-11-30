package tw.dfder.ccts.message;

import com.rabbitmq.client.Channel;
import com.rabbitmq.client.LongString;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Service;
import tw.dfder.ccts.entity.EventLog;
import tw.dfder.ccts.repository.EventLogRepository;

import java.io.IOException;
import java.util.Map;

@Service("EventLogListener")
public class EventLogListener {
    private static final Logger LOGGER = LoggerFactory.getLogger(EventLogListener.class);
    private final EventLogRepository eventLogRepository;

    public EventLogListener(EventLogRepository eventLogRepository) {
        this.eventLogRepository = eventLogRepository;
    }

    @RabbitListener(queues = "EventLog")
    public void fetchEventLogMessage(Message message, Channel channel) throws IOException {
        long deliveryTag = message.getMessageProperties().getDeliveryTag();
        EventLog event;
        try {
            event = parseHeaders(message.getMessageProperties().getHeaders());
        } catch (IllegalArgumentException exception) {
            LOGGER.warn("Rejecting an event with invalid CCTS headers");
            channel.basicReject(deliveryTag, false);
            return;
        }

        try {
            eventLogRepository.save(event);
        } catch (RuntimeException exception) {
            LOGGER.warn("Event persistence failed ({}). Returning the delivery to RabbitMQ.",
                    exception.getClass().getSimpleName());
            channel.basicNack(deliveryTag, false, true);
            return;
        }
        channel.basicAck(deliveryTag, false);
    }

    private static EventLog parseHeaders(Map<String, Object> headers) {
        long timestamp = Long.parseLong(numberHeader(headers.get("CCTSTimestamp")));
        if (timestamp < 0) {
            throw new IllegalArgumentException("CCTSTimestamp must be non-negative");
        }
        Object sequence = headers.get("timeSequenceLabel");
        Integer sequenceLabel = sequence == null ? null : Integer.valueOf(numberHeader(sequence));
        EventLog event = new EventLog(timestamp, textHeader(headers.get("provider")),
                textHeader(headers.get("consumer")), textHeader(headers.get("testCaseId")), sequenceLabel);
        if (headers.containsKey("runId")) {
            String runId = textHeader(headers.get("runId"));
            if (!EventLog.isValidRunId(runId)) {
                throw new IllegalArgumentException("Invalid runId");
            }
            event.setRunId(runId);
        }
        return event;
    }

    private static String textHeader(Object value) {
        if ((value instanceof String || value instanceof LongString) && !value.toString().isBlank()) {
            return value.toString();
        }
        throw new IllegalArgumentException("Expected non-blank text");
    }

    private static String numberHeader(Object value) {
        if (value instanceof Byte || value instanceof Short || value instanceof Integer || value instanceof Long) {
            return value.toString();
        }
        return textHeader(value);
    }
}
