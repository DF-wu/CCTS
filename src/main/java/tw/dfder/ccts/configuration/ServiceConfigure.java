package tw.dfder.ccts.configuration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;

@Configuration
public class ServiceConfigure {
    @Value("${ccts.documents:classpath*:CCTSDocuments/*.yaml}")
    public Resource[] cctsFiles;

    @Value("${ccts.pact-broker:${CCTS.pact_broker:http://localhost:10141}}")
    public String pactBrokerUrl;

}
