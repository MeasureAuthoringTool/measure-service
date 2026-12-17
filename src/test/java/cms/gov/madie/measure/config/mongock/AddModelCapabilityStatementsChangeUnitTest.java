package cms.gov.madie.measure.config.mongock;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import gov.cms.madie.models.common.ModelCapabilityStatement;
import cms.gov.madie.measure.repositories.ModelCapabilityStatementRepository;
import java.util.List;
import org.junit.jupiter.api.Test;

class AddModelCapabilityStatementsChangeUnitTest {
  @Test
  void seedsSixUniqueModelStatements() {
    ModelCapabilityStatementRepository repository = mock(ModelCapabilityStatementRepository.class);
    when(repository.existsByModel(any())).thenReturn(false);

    new AddModelCapabilityStatementsChangeUnit().addModelCapabilityStatements(repository);

    org.mockito.ArgumentCaptor<ModelCapabilityStatement> captor =
        org.mockito.ArgumentCaptor.forClass(ModelCapabilityStatement.class);
    verify(repository, org.mockito.Mockito.times(6)).save(captor.capture());
    List<ModelCapabilityStatement> statements = captor.getAllValues();
    assertEquals(
        List.of(
            "US Quality Core v0.5.0",
            "US Core v6.1.0",
            "QI-Core v6.0.0",
            "QI-Core v4.1.1",
            "FHIR v4.0.1",
            "QDM v5.6"),
        statements.stream().map(ModelCapabilityStatement::getModel).toList());
    assertEquals("FHIR", statements.get(0).getFamily());
    assertEquals("usqualitycore05", statements.get(0).getModelShortName());
    assertEquals("4.0.1", statements.get(0).getBaseFhirVersion());
    assertTrue(statements.get(0).isSupportsBuilder());
    assertEquals("asynchronous", statements.get(0).getValidationMode());
    assertNull(statements.get(5).getBaseFhirVersion());
    assertEquals("QDM", statements.get(5).getFamily());
  }

  @Test
  void doesNotOverwriteExistingRecordsWhenSeeding() {
    ModelCapabilityStatementRepository repository = mock(ModelCapabilityStatementRepository.class);
    when(repository.existsByModel(any())).thenReturn(true);

    new AddModelCapabilityStatementsChangeUnit().addModelCapabilityStatements(repository);

    verify(repository, org.mockito.Mockito.never()).save(any(ModelCapabilityStatement.class));
  }

  @Test
  void rollbackDeletesStatements() {
    ModelCapabilityStatementRepository repository = mock(ModelCapabilityStatementRepository.class);

    new AddModelCapabilityStatementsChangeUnit().rollbackExecution(repository);

    verify(repository)
        .deleteAllByModelIn(
            List.of(
                "US Quality Core v0.5.0",
                "US Core v6.1.0",
                "QI-Core v6.0.0",
                "QI-Core v4.1.1",
                "FHIR v4.0.1",
                "QDM v5.6"));
  }
}
