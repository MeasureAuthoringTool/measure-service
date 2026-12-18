package cms.gov.madie.measure.resources.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import gov.cms.madie.models.common.ModelCapabilityStatement;
import cms.gov.madie.measure.services.ModelCapabilityStatementService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

@ExtendWith(MockitoExtension.class)
class AdminModelCapabilityStatementControllerTest {
  @Mock private ModelCapabilityStatementService service;

  @InjectMocks private AdminModelCapabilityStatementController controller;

  @Test
  void createReturnsCreatedStatement() {
    ModelCapabilityStatement statement = statement();
    when(service.create(statement)).thenReturn(statement);

    var response = controller.create(statement);

    assertEquals(HttpStatus.CREATED, response.getStatusCode());
    assertEquals(statement, response.getBody());
    verify(service).create(statement);
  }

  @Test
  void updateReturnsUpdatedStatement() {
    ModelCapabilityStatement statement = statement();
    when(service.update(statement.getModel(), statement)).thenReturn(statement);

    var response = controller.update(statement.getModel(), statement);

    assertEquals(HttpStatus.OK, response.getStatusCode());
    assertEquals(statement, response.getBody());
    verify(service).update(statement.getModel(), statement);
  }

  private ModelCapabilityStatement statement() {
    return ModelCapabilityStatement.builder()
        .model("QI-Core v6.0.0")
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
