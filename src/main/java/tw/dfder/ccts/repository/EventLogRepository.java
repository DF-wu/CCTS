package tw.dfder.ccts.repository;


import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;
import tw.dfder.ccts.entity.EventLog;

import java.util.stream.Stream;

@Repository
public interface EventLogRepository extends MongoRepository<EventLog, String> {
    Stream<EventLog> streamByRunId(String runId);

    long countByRunId(String runId);
}
