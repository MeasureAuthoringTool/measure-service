package cms.gov.madie.measure.dto.qrda;

import cms.gov.madie.measure.dto.JobStatus;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import lombok.Builder;
import lombok.Getter;

/** In-memory state for an asynchronous QRDA export that the UI long polls for. */
@Getter
@Builder
public class QrdaExportJob {
  private final String jobId;
  private final String measureId;
  private final String username;
  private final String fileName;
  private final Instant createdAt;
  private final CompletableFuture<byte[]> result;

  public JobStatus getStatus() {
    if (!result.isDone()) {
      return JobStatus.PENDING;
    }
    return result.isCompletedExceptionally() ? JobStatus.FAILED : JobStatus.COMPLETED;
  }
}
