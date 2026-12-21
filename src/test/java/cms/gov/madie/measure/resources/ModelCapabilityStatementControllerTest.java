package cms.gov.madie.measure.resources;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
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
class ModelCapabilityStatementControllerTest {
  @Mock private ModelCapabilityStatementService service;

  @InjectMocks private ModelCapabilityStatementController controller;

  @Test
  void getByModelReturnsResolvedStatement() {
    ModelCapabilityStatement statement =
        ModelCapabilityStatement.builder()
            .model("QI-Core v6.0.0")
            .modelShortName("qicore6")
            .family("FHIR")
            .version("6.0.0")
            .baseFhirVersion("4.0.1")
            .primaryPatientProfile(
                "http://hl7.org/fhir/us/qicore/StructureDefinition/qicore-patient")
            .profileDocumentationBaseUrl("https://hl7.org/fhir/us/qicore/STU6/StructureDefinition-")
            .supportsBuilder(false)
            .supportsDraftCreation(false)
            .validationMode("none")
            .build();
    when(service.findByModel(statement.getModel())).thenReturn(statement);

    var response = controller.getByModel(statement.getModel());

    assertEquals(HttpStatus.OK, response.getStatusCode());
    assertEquals(statement, response.getBody());
    verify(service).findByModel(statement.getModel());
  }

  @Test
  void getByModelPropagatesUnknownModelError() {
    when(service.findByModel("unknown"))
        .thenThrow(new cms.gov.madie.measure.exceptions.ResourceNotFoundException("missing"));

    assertThrows(
        cms.gov.madie.measure.exceptions.ResourceNotFoundException.class,
        () -> controller.getByModel("unknown"));
  }
}
