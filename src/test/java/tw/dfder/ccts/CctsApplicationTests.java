package tw.dfder.ccts;

import com.mongodb.client.MongoClient;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest(properties = {
        "spring.data.mongodb.auto-index-creation=false",
        "spring.rabbitmq.listener.simple.auto-startup=false"
})
class CctsApplicationTests {
    @MockitoBean
    private MongoClient mongoClient;

    @Test
    void contextLoads() {
    }

}
