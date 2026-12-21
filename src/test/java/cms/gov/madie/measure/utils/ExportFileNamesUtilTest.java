package cms.gov.madie.measure.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;

import gov.cms.madie.models.common.ModelType;
import gov.cms.madie.models.common.Version;
import gov.cms.madie.models.measure.Measure;
import org.junit.jupiter.api.Test;

class ExportFileNamesUtilTest {

  private final Measure measure =
      Measure.builder().ecqmTitle("ecqm").version(Version.parse("1.0.000")).build();

  @Test
  void getExportFileNameUsesFhirForUsQualityCore() {
    Measure msr = measure.toBuilder().model(ModelType.US_QUALITY_CORE_0_5_0.getValue()).build();
    assertEquals("ecqm-v1.0.000-FHIR", ExportFileNamesUtil.getExportFileName(msr));
  }

  @Test
  void getExportFileNameKeepsModelForQdm() {
    Measure msr = measure.toBuilder().model(ModelType.QDM_5_6.getValue()).build();
    assertEquals("ecqm-v1.0.000-QDM v5.6", ExportFileNamesUtil.getExportFileName(msr));
  }
}
