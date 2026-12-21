package cms.gov.madie.measure.config.mongock;

import gov.cms.madie.models.common.ModelCapabilityStatement;
import cms.gov.madie.measure.repositories.ModelCapabilityStatementRepository;
import io.mongock.api.annotations.ChangeUnit;
import io.mongock.api.annotations.Execution;
import io.mongock.api.annotations.RollbackExecution;
import java.util.List;

@ChangeUnit(id = "add_model_capability_statements", order = "3", author = "madie_dev")
public class AddModelCapabilityStatementsChangeUnit {
  @Execution
  public void addModelCapabilityStatements(ModelCapabilityStatementRepository repository) {
    seedStatements().stream()
        .filter(statement -> !repository.existsByModel(statement.getModel()))
        .forEach(repository::save);
  }

  @RollbackExecution
  public void rollbackExecution(ModelCapabilityStatementRepository repository) {
    repository.deleteAllByModelIn(
        List.of(
            "US Quality Core v0.5.0",
            "US Core v6.1.0",
            "QI-Core v6.0.0",
            "QI-Core v4.1.1",
            "FHIR v4.0.1",
            "QDM v5.6"));
  }

  private List<ModelCapabilityStatement> seedStatements() {
    return List.of(
        fhirStatement(
            "US Quality Core v0.5.0",
            "usqualitycore05",
            "0.5.0",
            "http://fhir.org/guides/onc/us-quality-core/StructureDefinition/us-quality-core-patient",
            "https://fhir.org/guides/onc/us-quality-core/en/StructureDefinition-",
            "fhir.onc.us-quality-core",
            true,
            true,
            "asynchronous"),
        fhirStatement(
            "US Core v6.1.0",
            "uscore6",
            "6.1.0",
            "http://hl7.org/fhir/us/core/StructureDefinition/us-core-patient",
            "https://hl7.org/fhir/us/core/STU6.1-snapshot1/StructureDefinition-",
            null,
            false,
            false,
            "none"),
        fhirStatement(
            "QI-Core v6.0.0",
            "qicore6",
            "6.0.0",
            "http://hl7.org/fhir/us/qicore/StructureDefinition/qicore-patient",
            "https://hl7.org/fhir/us/qicore/STU6/StructureDefinition-",
            null,
            true,
            true,
            "asynchronous"),
        fhirStatement(
            "QI-Core v4.1.1",
            "qicore",
            "4.1.1",
            "http://hl7.org/fhir/us/qicore/StructureDefinition/qicore-patient",
            "https://hl7.org/fhir/us/qicore/STU4.1.1/StructureDefinition-",
            null,
            false,
            false,
            "synchronous"),
        fhirStatement(
            "FHIR v4.0.1",
            "fhir4",
            "4.0.1",
            "http://hl7.org/fhir/StructureDefinition/Patient",
            "https://hl7.org/fhir/R4",
            null,
            false,
            false,
            "none"),
        ModelCapabilityStatement.builder()
            .model("QDM v5.6")
            .modelShortName("qdm")
            .family("QDM")
            .version("5.6")
            .supportsBuilder(true)
            .supportsDraftCreation(true)
            .validationMode("none")
            .active(true)
            .build());
  }

  private ModelCapabilityStatement fhirStatement(
      String model,
      String modelShortName,
      String version,
      String primaryPatientProfile,
      String profileDocumentationBaseUrl,
      String npmPackageId,
      boolean supportsBuilder,
      boolean supportsDraftCreation,
      String validationMode) {
    return ModelCapabilityStatement.builder()
        .model(model)
        .modelShortName(modelShortName)
        .family("FHIR")
        .version(version)
        .baseFhirVersion("4.0.1")
        .primaryPatientProfile(primaryPatientProfile)
        .profileDocumentationBaseUrl(profileDocumentationBaseUrl)
        .supportsBuilder(supportsBuilder)
        .supportsDraftCreation(supportsDraftCreation)
        .validationMode(validationMode)
        .npmPackageId(npmPackageId)
        .active(true)
        .build();
  }
}
