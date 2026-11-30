package tw.dfder.ccts.repository;


import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;
import tw.dfder.ccts.entity.EventLog;

import java.util.List;

@Repository
public interface EventLogRepository extends MongoRepository<EventLog, String> {
    List<EventLog> findByRunId(String runId);

    long countByRunId(String runId);
}
