package cms.gov.madie.measure.resources;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.security.Principal;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletionException;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import cms.gov.madie.measure.clients.UserServiceClient;
import cms.gov.madie.measure.config.security.RoleConstants;
import cms.gov.madie.measure.dto.JobStatus;
import cms.gov.madie.measure.dto.excel.TestCaseExcelExportDTO;
import cms.gov.madie.measure.dto.qrda.QrdaExportJob;
import cms.gov.madie.measure.dto.qrda.QrdaExportJobResponse;
import cms.gov.madie.measure.dto.qrda.QrdaRequestDTO;
import cms.gov.madie.measure.services.ActionLogService;
import cms.gov.madie.measure.services.ExcelClient;
import cms.gov.madie.measure.services.ExportService;
import cms.gov.madie.measure.services.MeasureService;
import cms.gov.madie.measure.services.QrdaExportJobService;
import gov.cms.madie.models.common.ActionType;
import gov.cms.madie.models.dto.TestCaseExportMetaData;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import cms.gov.madie.measure.exceptions.ResourceNotFoundException;
import cms.gov.madie.measure.repositories.MeasureRepository;
import cms.gov.madie.measure.services.FhirServicesClient;
import cms.gov.madie.measure.utils.ControllerUtil;
import cms.gov.madie.measure.utils.ExportFileNamesUtil;
import gov.cms.madie.models.measure.Measure;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@RestController
@RequiredArgsConstructor
public class ExportController {

  private final MeasureRepository measureRepository;
  private final FhirServicesClient fhirServicesClient;
  private final ExcelClient excelClient;
  private final ExportService exportService;
  private final MeasureService measureService;
  private final ActionLogService actionLogService;
  private final UserServiceClient userServiceClient;
  private final QrdaExportJobService qrdaExportJobService;

  /**
   * Builds the additional action message for an export audit log entry: the export type the user
   * selected (e.g. "Executable Export", "QRDA"). When the user performing the export holds the
   * MADiE Admin role, " by MADiE Admin" is appended so that ADMIN-initiated exports can be
   * distinguished from standard user exports in the measure history.
   */
  private String buildExportActionMessage(String exportType, String username, String accessToken) {
    boolean isAdmin = userServiceClient.hasRole(username, RoleConstants.MADiE_ADMIN, accessToken);
    return isAdmin ? exportType + " by MADiE Admin" : exportType;
  }

  @GetMapping(path = "/measures/{id}/exports", produces = "application/zip")
  public ResponseEntity<byte[]> getZip(
      Principal principal,
      @PathVariable("id") String id,
      @RequestParam(value = "elmErrorSeverity", required = false, defaultValue = "Info")
          String elmErrorSeverity,
      @RequestParam(value = "bundleType", required = false) String bundleType,
      @RequestHeader("Authorization") String accessToken) {

    final String username = principal.getName().toLowerCase();
    log.info(
        "User [{}] is attempting to export measure [{}] with bundleType [{}]",
        username,
        id,
        bundleType);

    Measure measure = measureService.findMeasureById(id);

    if (measure == null) {
      throw new ResourceNotFoundException("Measure", id);
    }
    var packageDto =
        exportService.getMeasureExport(measure, accessToken, bundleType, elmErrorSeverity);

    String exportType =
        "Error".equals(elmErrorSeverity) ? "Publishable Export" : "Executable Export";
    actionLogService.logAction(
        id,
        Measure.class,
        ActionType.EXPORTED_MEASURE,
        username,
        buildExportActionMessage(exportType, username, accessToken));

    return ResponseEntity.status(
            packageDto.isFromStorage() ? HttpStatus.OK.value() : HttpStatus.CREATED.value())
        .header(
            HttpHeaders.CONTENT_DISPOSITION,
            "attachment;filename=\"" + ExportFileNamesUtil.getExportFileName(measure) + ".zip\"")
        .contentType(MediaType.APPLICATION_OCTET_STREAM)
        .body(packageDto.getExportPackage());
  }

  @PutMapping(path = ControllerUtil.TEST_CASES + "/exports", produces = "application/zip")
  public ResponseEntity<byte[]> getTestCaseExport(
      Principal principal,
      @RequestHeader("Authorization") String accessToken,
      @PathVariable String measureId,
      @RequestParam Optional<String> bundleType,
      @RequestBody List<String> testCaseId) {

    final String username = principal.getName().toLowerCase();
    log.info("User [{}] is attempting to export test cases for [{}]", username, measureId);

    Optional<Measure> measureOptional = measureRepository.findById(measureId);

    if (measureOptional.isEmpty()) {
      throw new ResourceNotFoundException("Measure", measureId);
    }

    Measure measure = measureOptional.get();
    // change Measure Bundle Type to "type" for export

    ResponseEntity<byte[]> exportResponse =
        fhirServicesClient.getTestCaseExports(
            measure, accessToken, testCaseId, bundleType.orElse(("COLLECTION").toUpperCase()));

    int statusCode = exportResponse.getStatusCode().value();
    String exportType =
        "TRANSACTION".equals(bundleType.orElse(null)) ? "Transaction Bundle" : "Collection Bundle";

    if (statusCode == 200) {
      log.info(
          "Successfully exported all [{}] test cases for measure [{}] by user [{}]",
          testCaseId.size(),
          measureId,
          username);
      actionLogService.logAction(
          measureId,
          Measure.class,
          ActionType.EXPORTED_TESTCASES,
          username,
          buildExportActionMessage(exportType, username, accessToken));
      findExportedTestCaseIds(exportResponse, testCaseId)
          .forEach(
              id ->
                  actionLogService.logTestCaseAction(
                      id, ActionType.EXPORTED, username, measureId, exportType));
    } else if (statusCode == 206) {
      log.warn(
          "Partial export for measure [{}] by user [{}]. Some test cases could not be exported.",
          measureId,
          username);
      actionLogService.logAction(
          measureId,
          Measure.class,
          ActionType.EXPORTED_TESTCASES,
          username,
          buildExportActionMessage(exportType, username, accessToken));
      findExportedTestCaseIds(exportResponse, testCaseId)
          .forEach(
              id ->
                  actionLogService.logTestCaseAction(
                      id, ActionType.EXPORTED, username, measureId, exportType));
    } else {
      log.error(
          "Failed to export test cases for measure [{}] by user [{}]. Status: [{}]",
          measureId,
          username,
          statusCode);
    }

    return exportResponse;
  }

  private List<String> findExportedTestCaseIds(
      ResponseEntity<byte[]> exportResponse, List<String> requestedTestCaseIds) {
    if (exportResponse.getBody() == null) {
      return List.of();
    }

    try (ZipInputStream zipInputStream =
        new ZipInputStream(new ByteArrayInputStream(exportResponse.getBody()))) {
      ZipEntry entry;
      while ((entry = zipInputStream.getNextEntry()) != null) {
        if (".madie".equals(entry.getName())) {
          Set<String> requestedIds = requestedTestCaseIds.stream().collect(Collectors.toSet());
          TestCaseExportMetaData[] metadata =
              new ObjectMapper()
                  .readValue(zipInputStream.readAllBytes(), TestCaseExportMetaData[].class);
          return Arrays.stream(metadata)
              .map(item -> item == null ? null : item.getTestCaseId())
              .filter(requestedIds::contains)
              .toList();
        }
      }
    } catch (IOException | JacksonException exception) {
      log.error("Unable to determine test cases included in partial export", exception);
    }
    return List.of();
  }

  /**
   * Starts a QRDA export in the background and returns 202 with a job id. The UI then polls {@code
   * GET /measures/{id}/test-cases/qrda/{jobId}} until the zip is returned.
   */
  @PutMapping(path = "/measures/{id}/test-cases/qrda")
  public ResponseEntity<QrdaExportJobResponse> getQRDA(
      Principal principal,
      @PathVariable("id") String id,
      @RequestBody QrdaRequestDTO requestDTO,
      @RequestHeader("Authorization") String accessToken) {

    final String username = principal.getName().toLowerCase();

    log.info("User [{}] is attempting to export QRDA for measure [{}]", username, id);

    if (!measureRepository.existsById(id)) {
      throw new ResourceNotFoundException("Measure", id);
    }

    // resolve on the request thread: the token may expire while the export runs, and a failure here
    // must not discard an otherwise successful export
    String actionMessage = buildExportActionMessage("QRDA", username, accessToken);
    String fileName = ExportFileNamesUtil.getExportFileName(requestDTO.getMeasure());
    QrdaExportJob job =
        qrdaExportJobService.submit(
            id,
            username,
            fileName,
            () -> {
              byte[] qrdaPackage = exportService.getQRDA(requestDTO, accessToken);
              log.info("QRDA export successful for measure [{}] by user [{}]", id, username);
              actionLogService.logAction(
                  id, Measure.class, ActionType.EXPORTED_TESTCASES, username, actionMessage);
              return qrdaPackage;
            });

    return ResponseEntity.accepted()
        .location(URI.create("/measures/" + id + "/test-cases/qrda/" + job.getJobId()))
        .body(toJobResponse(job));
  }

  /**
   * Non-blocking poll for a QRDA export. Returns 200 with status PENDING while the export is still
   * running, 200 with the zip once complete, or the mapped error if the export failed. The job is
   * evicted from the cache once the zip has been delivered successfully; a failed job is kept so a
   * retried poll surfaces the same error instead of a "not found" response.
   */
  @GetMapping(path = "/measures/{id}/test-cases/qrda/{jobId}")
  public ResponseEntity<?> pollQRDA(
      Principal principal, @PathVariable("id") String id, @PathVariable("jobId") String jobId) {
    final String username = principal.getName().toLowerCase();

    QrdaExportJob job =
        qrdaExportJobService
            .findJob(jobId, id, username)
            .orElseThrow(() -> new ResourceNotFoundException("QRDA export job not found", jobId));

    QrdaExportJobResponse response = toJobResponse(job);
    if (response.getStatus() == JobStatus.PENDING) {
      return ResponseEntity.ok().body(response);
    }

    byte[] qrdaPackage;
    try {
      qrdaPackage = job.getResult().join(); // already done, does not block
    } catch (CompletionException ex) {
      log.error("Failed to export QRDA for measure [{}], job [{}]", jobId, job.getJobId(), ex);
      throw ex.getCause() instanceof RuntimeException cause ? cause : ex;
    }

    qrdaExportJobService.evict(jobId);

    return ResponseEntity.ok()
        .header(
            HttpHeaders.CONTENT_DISPOSITION,
            "attachment;filename=\"" + job.getFileName() + ".zip\"")
        .contentType(MediaType.APPLICATION_OCTET_STREAM)
        .body(qrdaPackage);
  }

  private QrdaExportJobResponse toJobResponse(QrdaExportJob job) {
    return QrdaExportJobResponse.builder()
        .jobId(job.getJobId())
        .measureId(job.getMeasureId())
        .status(job.getStatus())
        .build();
  }

  @PutMapping(
      path = "/measures/{id}/test-cases/excel",
      produces = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
  public ResponseEntity<byte[]> getExcel(
      Principal principal,
      @PathVariable("id") String id,
      @RequestBody List<TestCaseExcelExportDTO> testCaseExcelExportDtos,
      @RequestHeader("Authorization") String accessToken) {
    byte[] excelBytes;
    final String username = principal.getName().toLowerCase();

    log.info("User [{}] is attempting to export Excel for measure [{}]", username, id);

    excelBytes = excelClient.exportExcel(id, testCaseExcelExportDtos, accessToken);

    log.info("Excel export successful for measure [{}] by user [{}]", id, username);
    actionLogService.logAction(
        id,
        Measure.class,
        ActionType.EXPORTED_TESTCASES,
        username,
        buildExportActionMessage("Excel", username, accessToken));

    return ResponseEntity.ok()
        .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"testCases.xlsx\"")
        .header(
            HttpHeaders.CONTENT_TYPE,
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
        .body(excelBytes);
  }
}
