package cms.gov.madie.measure.utils;

import gov.cms.madie.models.common.ModelType;
import gov.cms.madie.models.measure.Measure;

public class ExportFileNamesUtil {

  public static String getExportFileName(Measure measure) {
    if (ModelType.QDM_5_6.getValue().equalsIgnoreCase(measure.getModel())) {
      return measure.getEcqmTitle().trim() + "-v" + measure.getVersion() + "-" + measure.getModel();
    }
    return measure.getEcqmTitle().trim() + "-v" + measure.getVersion() + "-FHIR";
  }

  public static String getTestCaseExportZipName(Measure measure) {
    return measure.getEcqmTitle().trim() + "-v" + measure.getVersion().toString() + "-TestCases";
  }
}
