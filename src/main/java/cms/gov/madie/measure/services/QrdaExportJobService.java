package cms.gov.madie.measure.services;

import cms.gov.madie.measure.dto.qrda.QrdaExportJob;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.RemovalCause;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.concurrent.DelegatingSecurityContextExecutor;
import org.springframework.stereotype.Service;

/**
 * Runs QRDA exports in the background and keeps their state in a short-lived cache so the UI can
 * long poll for the result instead of holding a single request open past the gateway timeout.
 *
 * <p>Entries are evicted as soon as the result (or failure) is delivered to the client and never
 * live longer than {@code madie.qrda-export.job-ttl-minutes} (default 5 minutes).
 */
@Slf4j
@Service
public class QrdaExportJobService {

  private final Executor executor;
  private final Cache<String, QrdaExportJob> jobs;

  public QrdaExportJobService(
      @Qualifier("qrdaExportExecutor") Executor qrdaExportExecutor,
      @Value("${madie.qrda-export.job-ttl-minutes:5}") long jobTtlMinutes) {
    // propagate the caller's SecurityContext so outbound clients can still attach the bearer token
    this.executor = new DelegatingSecurityContextExecutor(qrdaExportExecutor);
    this.jobs =
        Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofMinutes(jobTtlMinutes))
            .removalListener(
                (String jobId, QrdaExportJob job, RemovalCause cause) -> {
                  if (cause.wasEvicted()) {
                    log.warn(
                        "QRDA export job [{}] for measure [{}] expired with status [{}]",
                        jobId,
                        job.getMeasureId(),
                        job.getStatus());
                    job.getResult().cancel(false);
                  }
                })
            .build();
  }

  public QrdaExportJob submit(
      String measureId, String username, String fileName, Supplier<byte[]> exportTask) {
    String jobId = UUID.randomUUID().toString();
    QrdaExportJob job =
        QrdaExportJob.builder()
            .jobId(jobId)
            .measureId(measureId)
            .username(username)
            .fileName(fileName)
            .createdAt(Instant.now())
            .result(CompletableFuture.supplyAsync(exportTask, executor))
            .build();
    jobs.put(jobId, job);
    log.info(
        "Submitted QRDA export job [{}] for measure [{}] by user [{}]", jobId, measureId, username);
    return job;
  }

  /**
   * Returns the job only if it exists, belongs to the given measure and was started by the user.
   */
  public Optional<QrdaExportJob> findJob(String jobId, String measureId, String username) {
    return Optional.ofNullable(jobs.getIfPresent(jobId))
        .filter(job -> job.getMeasureId().equals(measureId))
        .filter(job -> job.getUsername().equals(username));
  }

  public void evict(String jobId) {
    jobs.invalidate(jobId);
  }
}
