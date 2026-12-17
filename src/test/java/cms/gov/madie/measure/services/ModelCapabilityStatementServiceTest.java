package cms.gov.madie.measure.services;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import cms.gov.madie.measure.exceptions.InvalidRequestException;
import cms.gov.madie.measure.exceptions.ResourceNotFoundException;
import gov.cms.madie.models.common.ModelCapabilityStatement;
import cms.gov.madie.measure.repositories.ModelCapabilityStatementRepository;
import cms.gov.madie.measure.resources.DuplicateKeyException;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ModelCapabilityStatementServiceTest {
  @Mock private ModelCapabilityStatementRepository repository;

  @InjectMocks private ModelCapabilityStatementService service;

  @Test
  void createPersistsNewStatement() {
    ModelCapabilityStatement statement = statement("QI-Core v6.0.0");
    when(repository.existsByModel(statement.getModel())).thenReturn(false);
    when(repository.save(statement)).thenReturn(statement);

    assertEquals(statement, service.create(statement));
    verify(repository).save(statement);
  }

  @Test
  void createRejectsDuplicateModel() {
    ModelCapabilityStatement statement = statement("QI-Core v6.0.0");
    when(repository.existsByModel(statement.getModel())).thenReturn(true);

    assertThrows(DuplicateKeyException.class, () -> service.create(statement));
  }

  @Test
  void updateReplacesExistingStatementAndRetainsId() {
    ModelCapabilityStatement existing = statement("QI-Core v6.0.0");
    existing.setId("existing-id");
    ModelCapabilityStatement update = statement("QI-Core v6.0.0");
    update.setSupportsBuilder(true);
    when(repository.findByModel(existing.getModel())).thenReturn(Optional.of(existing));
    when(repository.save(update)).thenReturn(update);

    ModelCapabilityStatement result = service.update(existing.getModel(), update);

    assertEquals("existing-id", result.getId());
    assertTrue(result.isSupportsBuilder());
    verify(repository).save(update);
  }

  @Test
  void updateRejectsChangingTheUniqueModel() {
    ModelCapabilityStatement statement = statement("QI-Core v6.0.0");

    assertThrows(InvalidRequestException.class, () -> service.update("QI-Core v4.1.1", statement));
  }

  @Test
  void findByModelReturnsStatement() {
    ModelCapabilityStatement statement = statement("QDM v5.6");
    when(repository.findByModel(statement.getModel())).thenReturn(Optional.of(statement));

    assertEquals(statement, service.findByModel(statement.getModel()));
  }

  @Test
  void findByModelReturnsUserFacingNotFoundError() {
    when(repository.findByModel("unknown")).thenReturn(Optional.empty());

    ResourceNotFoundException exception =
        assertThrows(ResourceNotFoundException.class, () -> service.findByModel("unknown"));

    assertEquals(
        "Model Capability Statement could not be resolved for model: unknown",
        exception.getMessage());
  }

  private ModelCapabilityStatement statement(String model) {
    return ModelCapabilityStatement.builder()
        .model(model)
        .modelShortName("qicore6")
        .family("FHIR")
        .version("6.0.0")
        .baseFhirVersion("4.0.1")
        .primaryPatientProfile("http://hl7.org/fhir/us/qicore/StructureDefinition/qicore-patient")
        .profileDocumentationBaseUrl("https://hl7.org/fhir/us/qicore/STU6/StructureDefinition-")
        .supportsBuilder(false)
        .supportsDraftCreation(false)
        .validationMode("none")
        .build();
  }
}
