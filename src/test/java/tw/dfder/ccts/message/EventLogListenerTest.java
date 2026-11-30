package tw.dfder.ccts.message;

import com.rabbitmq.client.Channel;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import tw.dfder.ccts.entity.EventLog;
import tw.dfder.ccts.repository.EventLogRepository;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.never;

class EventLogListenerTest {
    private final EventLogRepository repository = mock(EventLogRepository.class);
    private final Channel channel = mock(Channel.class);
    private final EventLogListener listener = new EventLogListener(repository);

    @Test
    void savesAnEventWithoutLegacySequenceMetadataBeforeAcknowledging() throws Exception {
        listener.fetchEventLogMessage(new Message(new byte[0], headers()), channel);

        InOrder order = inOrder(repository, channel);
        order.verify(repository).save(any(EventLog.class));
        order.verify(channel).basicAck(7L, false);
    }

    @Test
    void rejectsAMessageMissingARequiredHeader() throws Exception {
        MessageProperties properties = headers();
        properties.getHeaders().remove("testCaseId");

        listener.fetchEventLogMessage(new Message(new byte[0], properties), channel);

        verifyNoInteractions(repository);
        verify(channel).basicReject(7L, false);
    }

    @Test
    void returnsTheDeliveryToRabbitMqOnPersistenceFailure() throws Exception {
        when(repository.save(any(EventLog.class))).thenThrow(new IllegalStateException("DB unavailable"));

        listener.fetchEventLogMessage(new Message(new byte[0], headers()), channel);

        verify(channel).basicNack(7L, false, true);
        verify(channel, never()).basicAck(7L, false);
    }

    @Test
    void rejectsAnInvalidRunIdentifier() throws Exception {
        MessageProperties properties = headers();
        properties.setHeader("runId", "invalid run id");

        listener.fetchEventLogMessage(new Message(new byte[0], properties), channel);

        verifyNoInteractions(repository);
        verify(channel).basicReject(7L, false);
    }

    private static MessageProperties headers() {
        MessageProperties properties = new MessageProperties();
        properties.setDeliveryTag(7L);
        properties.setHeader("provider", "gateway");
        properties.setHeader("consumer", "payment");
        properties.setHeader("testCaseId", "request");
        properties.setHeader("CCTSTimestamp", 1L);
        return properties;
    }
}
