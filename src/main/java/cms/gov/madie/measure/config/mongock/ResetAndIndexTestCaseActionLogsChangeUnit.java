package cms.gov.madie.measure.config.mongock;

import cms.gov.madie.measure.utils.ActionLogCollectionType;
import com.mongodb.client.result.DeleteResult;
import io.mongock.api.annotations.ChangeUnit;
import io.mongock.api.annotations.Execution;
import io.mongock.api.annotations.RollbackExecution;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Sort.Direction;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.query.Query;

@Slf4j
@ChangeUnit(
    id = "reset_and_index_test_case_action_logs",
    order = "2",
    author = "madie_dev",
    transactional = false)
public class ResetAndIndexTestCaseActionLogsChangeUnit {

  @Execution
  public void resetAndIndexTestCaseActionLogs(MongoTemplate mongoTemplate) {
    String collection = ActionLogCollectionType.TESTCASE.getCollectionName();
    DeleteResult result = mongoTemplate.remove(new Query(), collection);
    log.info("Deleted {} records from {}", result.getDeletedCount(), collection);
    mongoTemplate
        .indexOps(collection)
        .createIndex(
            new Index()
                .on("measureId", Direction.ASC)
                .on("targetId", Direction.ASC)
                .unique()
                .named("measure_id_target_id_unique"));
  }

  @RollbackExecution
  public void rollbackExecution() {
    log.warn("Deleted test case action log records cannot be restored by this change unit");
  }
}
