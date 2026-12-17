package cms.gov.madie.measure.services;

import cms.gov.madie.measure.exceptions.InvalidRequestException;
import cms.gov.madie.measure.exceptions.ResourceNotFoundException;
import gov.cms.madie.models.common.ModelCapabilityStatement;
import cms.gov.madie.measure.repositories.ModelCapabilityStatementRepository;
import cms.gov.madie.measure.resources.DuplicateKeyException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class ModelCapabilityStatementService {
  private final ModelCapabilityStatementRepository repository;

  public ModelCapabilityStatement create(ModelCapabilityStatement statement) {
    if (repository.existsByModel(statement.getModel())) {
      throw duplicateModelException(statement.getModel());
    }

    try {
      return repository.save(statement);
      // Guards against a race condition.
    } catch (org.springframework.dao.DuplicateKeyException exception) {
      throw duplicateModelException(statement.getModel());
    }
  }

  public ModelCapabilityStatement update(String model, ModelCapabilityStatement statement) {
    if (!model.equals(statement.getModel())) {
      throw new InvalidRequestException("The model in the request must match the model in the URL");
    }

    ModelCapabilityStatement existing = findByModel(model);

    statement.setId(existing.getId());
    return repository.save(statement);
  }

  public ModelCapabilityStatement findByModel(String model) {
    return repository
        .findByModel(model)
        .orElseThrow(
            () ->
                new ResourceNotFoundException(
                    "Model Capability Statement could not be resolved for model: " + model));
  }

  private DuplicateKeyException duplicateModelException(String model) {
    return new DuplicateKeyException(
        "model", "A Model Capability Statement already exists for model: " + model);
  }
}
