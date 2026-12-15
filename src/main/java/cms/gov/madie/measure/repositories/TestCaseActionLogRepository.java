package cms.gov.madie.measure.repositories;

import gov.cms.madie.models.common.TestCaseActionLog;
import org.springframework.data.mongodb.repository.MongoRepository;

import java.util.Collection;

public interface TestCaseActionLogRepository
    extends MongoRepository<TestCaseActionLog, String>, TestCaseActionLogEventRepository {
  long deleteByMeasureIdIn(Collection<String> measureIds);
}
