package cms.gov.madie.measure.repositories;

import gov.cms.madie.models.common.ModelCapabilityStatement;
import java.util.Collection;
import java.util.Optional;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface ModelCapabilityStatementRepository
    extends MongoRepository<ModelCapabilityStatement, String> {
  Optional<ModelCapabilityStatement> findByModel(String model);

  boolean existsByModel(String model);

  void deleteAllByModelIn(Collection<String> models);
}
