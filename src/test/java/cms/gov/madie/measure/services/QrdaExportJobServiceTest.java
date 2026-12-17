package cms.gov.madie.measure.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cms.gov.madie.measure.dto.JobStatus;
import cms.gov.madie.measure.dto.qrda.QrdaExportJob;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class QrdaExportJobServiceTest {

  @Test
  void jobRunsAsynchronouslyAndCanBeEvicted() throws Exception {
    ExecutorService pool = Executors.newSingleThreadExecutor();
    try {
      QrdaExportJobService service = new QrdaExportJobService(pool, 5);
      CountDownLatch release = new CountDownLatch(1);

      QrdaExportJob job =
          service.submit(
              "m1",
              "user",
              "file",
              () -> {
                try {
                  release.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                  Thread.currentThread().interrupt();
                }
                return new byte[] {1};
              });

      assertEquals(JobStatus.PENDING, job.getStatus());
      release.countDown();
      job.getResult().get(5, TimeUnit.SECONDS);
      assertEquals(JobStatus.COMPLETED, job.getStatus());
      assertTrue(service.findJob(job.getJobId(), "m1", "user").isPresent());

      service.evict(job.getJobId());
      assertTrue(service.findJob(job.getJobId(), "m1", "user").isEmpty());
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void failedJobReportsFailedStatus() {
    QrdaExportJobService service = new QrdaExportJobService(Runnable::run, 5);
    QrdaExportJob job =
        service.submit(
            "m1",
            "user",
            "file",
            () -> {
              throw new IllegalStateException("boom");
            });
    assertEquals(JobStatus.FAILED, job.getStatus());
  }

  @Test
  void entriesExpireAfterTtl() throws Exception {
    QrdaExportJobService service = new QrdaExportJobService(Runnable::run, 0);
    QrdaExportJob job = service.submit("m1", "user", "file", () -> new byte[0]);
    Thread.sleep(5);
    assertTrue(service.findJob(job.getJobId(), "m1", "user").isEmpty());
  }
}
