package tw.dfder.ccts.configuration;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.annotation.EnableRabbit;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableRabbit
public class RabbitmqConfig {
    public static final String EVENT_LOG_QUEUE = "EventLog";

    @Bean
    public TopicExchange cctsExchange() {
        return new TopicExchange("EXCHANGE_CCTS_ORCHESTRATOR");
    }

    @Bean
    public Queue eventLogQueue() {
        return new Queue(EVENT_LOG_QUEUE, true);
    }

    @Bean
    public Binding eventLogBinding(Queue eventLogQueue, TopicExchange cctsExchange) {
        return BindingBuilder.bind(eventLogQueue).to(cctsExchange).with("#");
    }
}
