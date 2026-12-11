package cms.gov.madie.measure.repositories;

import com.mongodb.client.result.UpdateResult;
import gov.cms.madie.models.common.Action;
import gov.cms.madie.models.common.TestCaseActionLog;
import lombok.RequiredArgsConstructor;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Repository;
import org.springframework.util.Assert;

@RequiredArgsConstructor
@Repository
public class TestCaseActionLogEventRepositoryImpl implements TestCaseActionLogEventRepository {
  private final MongoTemplate mongoTemplate;

  @Override
  public boolean pushEvent(String measureId, String testCaseId, Action action) {
    Assert.hasText(measureId, "Measure ID is required");
    Assert.hasText(testCaseId, "Test case ID is required");
    Assert.notNull(action, "Action is required");
    UpdateResult upsert =
        mongoTemplate.upsert(
            Query.query(Criteria.where("measureId").is(measureId).and("targetId").is(testCaseId)),
            new Update().push("actions", action),
            TestCaseActionLog.class);
    return upsert.getUpsertedId() != null || upsert.getModifiedCount() == 1;
  }
}
