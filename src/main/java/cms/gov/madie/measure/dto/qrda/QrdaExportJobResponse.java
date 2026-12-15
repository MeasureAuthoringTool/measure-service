package cms.gov.madie.measure.dto.qrda;

import cms.gov.madie.measure.dto.JobStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class QrdaExportJobResponse {
  private String jobId;
  private String measureId;
  private JobStatus status;
}
