package tw.dfder.ccts.configuration;

import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.mongodb.core.convert.MappingMongoConverter;

@Configuration(proxyBeanMethods = false)
class MongoMappingConfig {
    @Bean
    static BeanPostProcessor preserveReportMapKeys() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessBeforeInitialization(Object bean, String beanName) {
                if (bean instanceof MappingMongoConverter converter) {
                    // Report maps are read as whole documents. Keep Pact names and path labels verbatim.
                    converter.preserveMapKeys(true);
                }
                return bean;
            }
        };
    }
}
