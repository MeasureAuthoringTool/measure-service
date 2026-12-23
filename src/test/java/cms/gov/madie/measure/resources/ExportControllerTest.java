package cms.gov.madie.measure.resources;

import static cms.gov.madie.measure.constants.BundleTypeConstants.EXPORT;
import static cms.gov.madie.measure.constants.BundleTypeConstants.PUBLISH;

import cms.gov.madie.measure.clients.UserServiceClient;
import cms.gov.madie.measure.config.security.RoleConstants;
import cms.gov.madie.measure.dto.JobStatus;
import cms.gov.madie.measure.dto.PackageDto;
import cms.gov.madie.measure.dto.excel.TestCaseExcelExportDTO;
import cms.gov.madie.measure.dto.qrda.QrdaExportJob;
import cms.gov.madie.measure.dto.qrda.QrdaExportJobResponse;
import cms.gov.madie.measure.dto.qrda.QrdaRequestDTO;
import cms.gov.madie.measure.exceptions.ResourceNotFoundException;
import cms.gov.madie.measure.repositories.MeasureRepository;
import cms.gov.madie.measure.services.ActionLogService;
import cms.gov.madie.measure.services.ExcelClient;
import cms.gov.madie.measure.services.ExportService;
import cms.gov.madie.measure.services.FhirServicesClient;
import cms.gov.madie.measure.services.MeasureService;
import cms.gov.madie.measure.services.QrdaExportJobService;
import gov.cms.madie.models.common.ActionType;
import gov.cms.madie.models.common.Version;
import gov.cms.madie.models.measure.Measure;
import gov.cms.madie.models.measure.TestCase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.Principal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static java.util.Arrays.asList;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.anyList;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.times;

@ExtendWith(MockitoExtension.class)
class ExportControllerTest {

  @Mock private MeasureRepository measureRepository;
  @Mock private FhirServicesClient fhirServicesClient;
  @Mock private ExcelClient excelClient;
  @Mock private ExportService exportService;
  @Mock private MeasureService measureService;
  @Mock private ActionLogService actionLogService;
  @Mock private UserServiceClient userServiceClient;

  // when true, submitted QRDA tasks are never run so the job stays PENDING
  private boolean deferQrdaExecution = false;

  @Spy
  private QrdaExportJobService qrdaExportJobService =
      new QrdaExportJobService(
          task -> {
            if (!deferQrdaExecution) {
              task.run();
            }
          },
          5);

  @InjectMocks private ExportController exportController;

  @AfterEach
  void resetDeferredExecutionFlag() {
    deferQrdaExecution = false;
  }

  @Test
  void getZipThrowsNotFoundException() {
    Principal principal = mock(Principal.class);
    when(principal.getName()).thenReturn("test.user");
    when(measureService.findMeasureById(anyString())).thenReturn(null);
    assertThrows(
        ResourceNotFoundException.class,
        () -> exportController.getZip(principal, "test_id", "Info", EXPORT, "Bearer TOKEN"));
  }

  @Test
  void getZipReturnsACreatedResponse() {
    Principal principal = mock(Principal.class);
    when(principal.getName()).thenReturn("test.user");
    final Measure measure =
        Measure.builder()
            .ecqmTitle("test_ecqm_title")
            .version(new Version(0, 0, 0))
            .model("QiCore 4.1.1")
            .createdBy("test.user")
            .build();

    byte[] response = new byte[0];
    when(measureService.findMeasureById(anyString())).thenReturn(measure);
    when(exportService.getMeasureExport(eq(measure), anyString(), anyString(), anyString()))
        .thenReturn(PackageDto.builder().fromStorage(false).exportPackage(response).build());
    ResponseEntity<byte[]> output =
        exportController.getZip(principal, "test_id", "Info", EXPORT, "Bearer TOKEN");
    assertEquals(HttpStatus.CREATED, output.getStatusCode());
    verify(actionLogService, times(1))
        .logAction(
            "test_id",
            Measure.class,
            ActionType.EXPORTED_MEASURE,
            "test.user",
            "Executable Export");
  }

  @Test
  void getZipFromStorageReturnsAnOKResponse() {
    Principal principal = mock(Principal.class);
    when(principal.getName()).thenReturn("test.user");
    final Measure measure =
        Measure.builder()
            .ecqmTitle("test_ecqm_title")
            .version(new Version(0, 0, 0))
            .model("QiCore 4.1.1")
            .createdBy("test.user")
            .build();

    byte[] response = new byte[0];
    when(measureService.findMeasureById(anyString())).thenReturn(measure);
    when(exportService.getMeasureExport(eq(measure), anyString(), anyString(), anyString()))
        .thenReturn(PackageDto.builder().fromStorage(true).exportPackage(response).build());
    ResponseEntity<byte[]> output =
        exportController.getZip(principal, "test_id", "Info", EXPORT, "Bearer TOKEN");
    assertEquals(HttpStatus.OK, output.getStatusCode());
    verify(actionLogService, times(1))
        .logAction(
            "test_id",
            Measure.class,
            ActionType.EXPORTED_MEASURE,
            "test.user",
            "Executable Export");
  }

  @Test
  void getZipPassesPublishBundleTypeToExportService() {
    Principal principal = mock(Principal.class);
    when(principal.getName()).thenReturn("test.user");
    Measure measure =
        Measure.builder().ecqmTitle("test_ecqm_title").model("QI-Core v4.1.1").build();
    when(measureService.findMeasureById("test_id")).thenReturn(measure);
    when(exportService.getMeasureExport(measure, "token", PUBLISH, "Error"))
        .thenReturn(PackageDto.builder().fromStorage(false).exportPackage(new byte[0]).build());

    exportController.getZip(principal, "test_id", "Error", PUBLISH, "token");

    verify(exportService).getMeasureExport(measure, "token", PUBLISH, "Error");
    verify(actionLogService)
        .logAction(
            "test_id",
            Measure.class,
            ActionType.EXPORTED_MEASURE,
            "test.user",
            "Publishable Export");
  }

  @Test
  void getZipPassesMissingBundleTypeToExportServiceForBackwardCompatibility() {
    Principal principal = mock(Principal.class);
    when(principal.getName()).thenReturn("test.user");
    Measure measure =
        Measure.builder().ecqmTitle("test_ecqm_title").model("QI-Core v4.1.1").build();
    when(measureService.findMeasureById("test_id")).thenReturn(measure);
    when(exportService.getMeasureExport(measure, "token", null, "Error"))
        .thenReturn(PackageDto.builder().fromStorage(true).exportPackage(new byte[0]).build());

    exportController.getZip(principal, "test_id", "Error", null, "token");

    verify(exportService).getMeasureExport(measure, "token", null, "Error");
  }

  @Test
  void getZipByAdminAddsAdminActionMessage() {
    Principal principal = mock(Principal.class);
    when(principal.getName()).thenReturn("test.user");
    final Measure measure =
        Measure.builder()
            .ecqmTitle("test_ecqm_title")
            .version(new Version(0, 0, 0))
            .model("QiCore 4.1.1")
            .createdBy("test.user")
            .build();

    byte[] response = new byte[0];
    when(measureService.findMeasureById(anyString())).thenReturn(measure);
    when(exportService.getMeasureExport(eq(measure), anyString(), anyString(), anyString()))
        .thenReturn(PackageDto.builder().fromStorage(false).exportPackage(response).build());
    when(userServiceClient.hasRole(eq("test.user"), eq(RoleConstants.MADiE_ADMIN), anyString()))
        .thenReturn(true);
    ResponseEntity<byte[]> output =
        exportController.getZip(principal, "test_id", "Info", EXPORT, "Bearer TOKEN");
    assertEquals(HttpStatus.CREATED, output.getStatusCode());
    verify(actionLogService, times(1))
        .logAction(
            "test_id",
            Measure.class,
            ActionType.EXPORTED_MEASURE,
            "test.user",
            "Executable Export by MADiE Admin");
  }

  @Test
  void getTestCaseExportAll() throws IOException {
    Principal principal = mock(Principal.class);
    when(principal.getName()).thenReturn("test.user");
    List<TestCase> testCases = new ArrayList<>();
    File jsonFile =
        new File(this.getClass().getResource("/test_case_exported_json.json").getFile());

    String jsonData = new String(Files.readAllBytes(jsonFile.toPath()));

    testCases.add(TestCase.builder().json(jsonData).build());
    final Measure measure =
        Measure.builder()
            .ecqmTitle("test_ecqm_title")
            .version(new Version(0, 0, 0))
            .testCases(testCases)
            .model("QDM v5.6")
            .createdBy("test.user")
            .build();
    when(measureRepository.findById(anyString())).thenReturn(Optional.of(measure));
    when(fhirServicesClient.getTestCaseExports(
            any(Measure.class), anyString(), anyList(), anyString()))
        .thenReturn(
            new ResponseEntity<>(
                partialExportZip(List.of("example-test-case-id-1", "example-test-case-id-2")),
                HttpStatus.OK));
    ResponseEntity<byte[]> output =
        exportController.getTestCaseExport(
            principal,
            "access-token",
            "example-measure-id",
            Optional.of("COLLECTION"),
            asList("example-test-case-id-1", "example-test-case-id-2"));
    assertEquals(HttpStatus.OK, output.getStatusCode());
    verify(actionLogService)
        .logTestCaseAction(
            "example-test-case-id-1",
            ActionType.EXPORTED,
            "test.user",
            "example-measure-id",
            "Collection Bundle");
    verify(actionLogService)
        .logTestCaseAction(
            "example-test-case-id-2",
            ActionType.EXPORTED,
            "test.user",
            "example-measure-id",
            "Collection Bundle");
  }

  @Test
  void getTestCaseExportTransactionBundleLogsTransactionBundle() throws IOException {
    Principal principal = mock(Principal.class);
    when(principal.getName()).thenReturn("test.user");
    final Measure measure =
        Measure.builder()
            .ecqmTitle("test_ecqm_title")
            .version(new Version(0, 0, 0))
            .model("QiCore 4.1.1")
            .createdBy("test.user")
            .build();
    when(measureRepository.findById(anyString())).thenReturn(Optional.of(measure));
    when(fhirServicesClient.getTestCaseExports(
            any(Measure.class), anyString(), anyList(), eq("TRANSACTION")))
        .thenReturn(
            new ResponseEntity<>(
                partialExportZip(List.of("example-test-case-id-1", "example-test-case-id-2")),
                HttpStatus.OK));
    ResponseEntity<byte[]> output =
        exportController.getTestCaseExport(
            principal,
            "access-token",
            "example-measure-id",
            Optional.of("TRANSACTION"),
            asList("example-test-case-id-1", "example-test-case-id-2"));
    assertEquals(HttpStatus.OK, output.getStatusCode());
    verify(actionLogService, times(1))
        .logAction(
            "example-measure-id",
            Measure.class,
            ActionType.EXPORTED_TESTCASES,
            "test.user",
            "Transaction Bundle");
    verify(actionLogService)
        .logTestCaseAction(
            "example-test-case-id-1",
            ActionType.EXPORTED,
            "test.user",
            "example-measure-id",
            "Transaction Bundle");
    verify(actionLogService)
        .logTestCaseAction(
            "example-test-case-id-2",
            ActionType.EXPORTED,
            "test.user",
            "example-measure-id",
            "Transaction Bundle");
  }

  @Test
  void getTestCaseExportByAdminAddsAdminActionMessage() throws IOException {
    Principal principal = mock(Principal.class);
    when(principal.getName()).thenReturn("test.user");
    final Measure measure =
        Measure.builder()
            .ecqmTitle("test_ecqm_title")
            .version(new Version(0, 0, 0))
            .model("QiCore 4.1.1")
            .createdBy("test.user")
            .build();
    when(measureRepository.findById(anyString())).thenReturn(Optional.of(measure));
    when(fhirServicesClient.getTestCaseExports(
            any(Measure.class), anyString(), anyList(), anyString()))
        .thenReturn(
            new ResponseEntity<>(
                partialExportZip(List.of("example-test-case-id-1", "example-test-case-id-2")),
                HttpStatus.OK));
    when(userServiceClient.hasRole(eq("test.user"), eq(RoleConstants.MADiE_ADMIN), anyString()))
        .thenReturn(true);
    ResponseEntity<byte[]> output =
        exportController.getTestCaseExport(
            principal,
            "access-token",
            "example-measure-id",
            Optional.of("COLLECTION"),
            asList("example-test-case-id-1", "example-test-case-id-2"));
    assertEquals(HttpStatus.OK, output.getStatusCode());
    verify(actionLogService, times(1))
        .logAction(
            "example-measure-id",
            Measure.class,
            ActionType.EXPORTED_TESTCASES,
            "test.user",
            "Collection Bundle by MADiE Admin");
    verify(actionLogService)
        .logTestCaseAction(
            "example-test-case-id-1",
            ActionType.EXPORTED,
            "test.user",
            "example-measure-id",
            "Collection Bundle");
    verify(actionLogService)
        .logTestCaseAction(
            "example-test-case-id-2",
            ActionType.EXPORTED,
            "test.user",
            "example-measure-id",
            "Collection Bundle");
  }

  @Test
  void getTestCaseExportAllPartialContent() throws IOException {
    Principal principal = mock(Principal.class);
    when(principal.getName()).thenReturn("test.user");
    final Measure measure =
        Measure.builder()
            .ecqmTitle("test_ecqm_title")
            .version(new Version(0, 0, 0))
            .model("QiCore 4.1.1")
            .createdBy("test.user")
            .build();
    when(measureRepository.findById(anyString())).thenReturn(Optional.of(measure));
    when(fhirServicesClient.getTestCaseExports(
            any(Measure.class), anyString(), anyList(), anyString()))
        .thenReturn(
            new ResponseEntity<>(
                partialExportZip(List.of("example-test-case-id-1")), HttpStatus.PARTIAL_CONTENT));
    ResponseEntity<byte[]> output =
        exportController.getTestCaseExport(
            principal,
            "access-token",
            "example-measure-id",
            Optional.of("COLLECTION"),
            asList("example-test-case-id-1", "example-test-case-id-2"));
    assertEquals(HttpStatus.PARTIAL_CONTENT, output.getStatusCode());
    verify(actionLogService)
        .logTestCaseAction(
            "example-test-case-id-1",
            ActionType.EXPORTED,
            "test.user",
            "example-measure-id",
            "Collection Bundle");
    verify(actionLogService, times(0))
        .logTestCaseAction(
            "example-test-case-id-2",
            ActionType.EXPORTED,
            "test.user",
            "example-measure-id",
            "Collection Bundle");
  }

  @Test
  void getTestCaseExportAllPartialContentWithDefaultBundleType() {
    Principal principal = mock(Principal.class);
    when(principal.getName()).thenReturn("test.user");
    final Measure measure =
        Measure.builder()
            .ecqmTitle("test_ecqm_title")
            .version(new Version(0, 0, 0))
            .model("QiCore 4.1.1")
            .createdBy("test.user")
            .build();
    when(measureRepository.findById(anyString())).thenReturn(Optional.of(measure));
    when(fhirServicesClient.getTestCaseExports(
            any(Measure.class), anyString(), anyList(), anyString()))
        .thenReturn(new ResponseEntity<byte[]>(HttpStatus.PARTIAL_CONTENT));
    ResponseEntity<byte[]> output =
        exportController.getTestCaseExport(
            principal,
            "access-token",
            "example-measure-id",
            Optional.empty(),
            asList("example-test-case-id-1", "example-test-case-id-2"));
    assertEquals(HttpStatus.PARTIAL_CONTENT, output.getStatusCode());
    verify(actionLogService, times(0))
        .logTestCaseAction(any(), any(), any(), any(), any(String[].class));
  }

  @Test
  void getTestCaseExportPartialContentWithInvalidMetadataDoesNotLogTestCaseHistory()
      throws IOException {
    Principal principal = mock(Principal.class);
    when(principal.getName()).thenReturn("test.user");
    Measure measure =
        Measure.builder()
            .ecqmTitle("test_ecqm_title")
            .version(new Version(0, 0, 0))
            .model("QiCore 4.1.1")
            .createdBy("test.user")
            .build();
    when(measureRepository.findById(anyString())).thenReturn(Optional.of(measure));
    byte[] exportBytes = partialExportZipWithContent("{}");
    when(fhirServicesClient.getTestCaseExports(
            any(Measure.class), anyString(), anyList(), anyString()))
        .thenReturn(new ResponseEntity<>(exportBytes, HttpStatus.PARTIAL_CONTENT));

    exportController.getTestCaseExport(
        principal,
        "access-token",
        "example-measure-id",
        Optional.of("COLLECTION"),
        List.of("example-test-case-id-1"));

    verify(actionLogService, times(0))
        .logTestCaseAction(any(), any(), any(), any(), any(String[].class));
  }

  @Test
  void getTestCaseExportPartialContentWithoutMadieMetadataDoesNotLogTestCaseHistory()
      throws IOException {
    Principal principal = mock(Principal.class);
    when(principal.getName()).thenReturn("test.user");
    Measure measure =
        Measure.builder()
            .ecqmTitle("test_ecqm_title")
            .version(new Version(0, 0, 0))
            .model("QiCore 4.1.1")
            .createdBy("test.user")
            .build();
    when(measureRepository.findById(anyString())).thenReturn(Optional.of(measure));
    when(fhirServicesClient.getTestCaseExports(
            any(Measure.class), anyString(), anyList(), anyString()))
        .thenReturn(new ResponseEntity<>(zipWithoutMetadata(), HttpStatus.PARTIAL_CONTENT));

    exportController.getTestCaseExport(
        principal,
        "access-token",
        "example-measure-id",
        Optional.of("COLLECTION"),
        List.of("example-test-case-id-1"));

    verify(actionLogService, times(0))
        .logTestCaseAction(any(), any(), any(), any(), any(String[].class));
  }

  @Test
  void getTestCaseExportErrorResponse() {
    Principal principal = mock(Principal.class);
    when(principal.getName()).thenReturn("test.user");

    final Measure measure =
        Measure.builder()
            .ecqmTitle("test_ecqm_title")
            .version(new Version(0, 0, 0))
            .model("QiCore 4.1.1")
            .createdBy("test.user")
            .build();

    when(measureRepository.findById(anyString())).thenReturn(Optional.of(measure));

    when(fhirServicesClient.getTestCaseExports(
            any(Measure.class), anyString(), anyList(), anyString()))
        .thenReturn(new ResponseEntity<byte[]>(HttpStatus.INTERNAL_SERVER_ERROR));

    ResponseEntity<byte[]> output =
        exportController.getTestCaseExport(
            principal,
            "access-token",
            "example-measure-id",
            Optional.of("COLLECTION"),
            asList("example-test-case-id-1", "example-test-case-id-2"));

    assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, output.getStatusCode());
    verifyNoInteractions(actionLogService);
  }

  @Test
  void getTestCaseExportAllThrowsResourceNotFoundException() {
    Principal principal = mock(Principal.class);
    when(principal.getName()).thenReturn("test.user");
    when(measureRepository.findById(anyString())).thenReturn(Optional.empty());
    assertThrows(
        ResourceNotFoundException.class,
        () ->
            exportController.getTestCaseExport(
                principal,
                "access-token",
                "example-measure-id",
                Optional.of("COLLECTION"),
                asList("example-test-case-id-1", "example-test-case-id-2")));
  }

  @Test
  void testGetQRDAThrowsNotFoundException() {
    Principal principal = mock(Principal.class);
    when(principal.getName()).thenReturn("test.user");
    when(measureRepository.existsById(anyString())).thenReturn(false);
    assertThrows(
        ResourceNotFoundException.class,
        () -> exportController.getQRDA(principal, "test_id", new QrdaRequestDTO(), "******"));
    assertTrue(qrdaExportJobService.findJob("any", "test_id", "test.user").isEmpty());
  }

  @Test
  @SuppressWarnings("unchecked")
  void testGetQRDASuccessThenPollReturnsZipAndEvictsJob() {
    Principal principal = mock(Principal.class);
    when(principal.getName()).thenReturn("test.user");
    final Measure measure = qrdaMeasure();
    byte[] zip = {1, 2, 3};

    when(measureRepository.existsById(anyString())).thenReturn(true);
    when(exportService.getQRDA(eq(QrdaRequestDTO.builder().measure(measure).build()), anyString()))
        .thenReturn(zip);

    ResponseEntity<QrdaExportJobResponse> started =
        exportController.getQRDA(
            principal, "test_id", QrdaRequestDTO.builder().measure(measure).build(), "******");

    assertEquals(HttpStatus.ACCEPTED, started.getStatusCode());
    String jobId = started.getBody().getJobId();
    assertNotNull(jobId);
    assertEquals(
        "/measures/test_id/test-cases/qrda/" + jobId,
        started.getHeaders().getLocation().toString());
    verify(actionLogService, times(1))
        .logAction("test_id", Measure.class, ActionType.EXPORTED_TESTCASES, "test.user", "QRDA");

    ResponseEntity<byte[]> result =
        (ResponseEntity<byte[]>) exportController.pollQRDA(principal, "test_id", jobId);

    assertEquals(HttpStatus.OK, result.getStatusCode());
    assertArrayEquals(zip, result.getBody());
    assertTrue(
        result
            .getHeaders()
            .getFirst(HttpHeaders.CONTENT_DISPOSITION)
            .startsWith("attachment;filename=\"test_ecqm_title-v"));
    // result delivered -> entry removed from cache
    assertTrue(qrdaExportJobService.findJob(jobId, "test_id", "test.user").isEmpty());
    assertThrows(
        ResourceNotFoundException.class,
        () -> exportController.pollQRDA(principal, "test_id", jobId));
  }

  @Test
  void testGetQRDAThrowsException() {
    Principal principal = mock(Principal.class);
    when(principal.getName()).thenReturn("test.user");
    final Measure measure = qrdaMeasure();

    when(measureRepository.existsById(anyString())).thenReturn(true);
    when(exportService.getQRDA(eq(QrdaRequestDTO.builder().measure(measure).build()), anyString()))
        .thenThrow(new RuntimeException("Export failed"));

    QrdaRequestDTO requestDTO = QrdaRequestDTO.builder().measure(measure).build();
    String jobId =
        exportController.getQRDA(principal, "test_id", requestDTO, "******").getBody().getJobId();

    RuntimeException error =
        assertThrows(
            RuntimeException.class, () -> exportController.pollQRDA(principal, "test_id", jobId));

    assertEquals("Export failed", error.getMessage());
    verifyNoInteractions(actionLogService);
    // failed jobs are not evicted; the job remains cached so a retried poll surfaces the same
    // error instead of a misleading "not found"
    assertTrue(qrdaExportJobService.findJob(jobId, "test_id", "test.user").isPresent());
    RuntimeException secondPollError =
        assertThrows(
            RuntimeException.class, () -> exportController.pollQRDA(principal, "test_id", jobId));
    assertEquals("Export failed", secondPollError.getMessage());
  }

  @Test
  void testPollQRDAReturnsPendingAndKeepsJob() {
    Principal principal = mock(Principal.class);
    when(principal.getName()).thenReturn("test.user");
    deferQrdaExecution = true;
    QrdaExportJob job = qrdaExportJobService.submit("test_id", "test.user", "file", () -> null);

    ResponseEntity<?> polled = exportController.pollQRDA(principal, "test_id", job.getJobId());

    assertEquals(HttpStatus.OK, polled.getStatusCode());
    assertEquals(JobStatus.PENDING, ((QrdaExportJobResponse) polled.getBody()).getStatus());
    assertTrue(qrdaExportJobService.findJob(job.getJobId(), "test_id", "test.user").isPresent());
  }

  @Test
  void testPollQRDANotFoundForOtherUserOrMeasure() {
    Principal principal = mock(Principal.class);
    when(principal.getName()).thenReturn("other.user");
    QrdaExportJob job =
        qrdaExportJobService.submit("test_id", "test.user", "file", () -> new byte[0]);

    assertThrows(
        ResourceNotFoundException.class,
        () -> exportController.pollQRDA(principal, "test_id", job.getJobId()));
    when(principal.getName()).thenReturn("test.user");
    assertThrows(
        ResourceNotFoundException.class,
        () -> exportController.pollQRDA(principal, "another_measure", job.getJobId()));
  }

  private byte[] partialExportZip(List<String> testCaseIds) throws IOException {
    String metadata =
        testCaseIds.stream()
            .map(id -> "{\"testCaseId\":\"" + id + "\"}")
            .collect(Collectors.joining(",", "[", "]"));
    return partialExportZipWithContent(metadata);
  }

  private byte[] partialExportZipWithContent(String content) throws IOException {
    return zipWithEntry(".madie", content);
  }

  private byte[] zipWithoutMetadata() throws IOException {
    return zipWithEntry("README.txt", "partial export");
  }

  private byte[] zipWithEntry(String name, String content) throws IOException {
    ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
    try (ZipOutputStream zipOutputStream = new ZipOutputStream(outputStream)) {
      zipOutputStream.putNextEntry(new ZipEntry(name));
      zipOutputStream.write(content.getBytes(StandardCharsets.UTF_8));
      zipOutputStream.closeEntry();
    }
    return outputStream.toByteArray();
  }

  private Measure qrdaMeasure() {
    return Measure.builder()
        .ecqmTitle("test_ecqm_title")
        .version(new Version(0, 0, 0))
        .model("QI-Core v4.1.1")
        .createdBy("test.user")
        .build();
  }

  @Test
  void testGetExcelSuccess() {
    Principal principal = mock(Principal.class);
    when(principal.getName()).thenReturn("test.user");

    final List<TestCaseExcelExportDTO> testCaseDtos = List.of(new TestCaseExcelExportDTO());

    byte[] excelBytes = "excel-data".getBytes();

    when(excelClient.exportExcel(eq("measure-id"), eq(testCaseDtos), eq("Bearer TOKEN")))
        .thenReturn(excelBytes);

    ResponseEntity<byte[]> response =
        exportController.getExcel(principal, "measure-id", testCaseDtos, "Bearer TOKEN");

    assertEquals(HttpStatus.OK, response.getStatusCode());

    assertNotNull(
        response.getHeaders().get(HttpHeaders.CONTENT_DISPOSITION),
        "Content-Disposition header missing");
    assertFalse(
        response.getHeaders().get(HttpHeaders.CONTENT_DISPOSITION).isEmpty(),
        "Content-Disposition header empty");
    assertEquals(
        "attachment; filename=\"testCases.xlsx\"",
        response.getHeaders().get(HttpHeaders.CONTENT_DISPOSITION).get(0));

    assertNotNull(
        response.getHeaders().get(HttpHeaders.CONTENT_TYPE), "Content-Type header missing");
    assertFalse(
        response.getHeaders().get(HttpHeaders.CONTENT_TYPE).isEmpty(), "Content-Type header empty");
    assertEquals(
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        response.getHeaders().get(HttpHeaders.CONTENT_TYPE).get(0));

    assertEquals(response.getBody(), excelBytes);

    verify(actionLogService, times(1))
        .logAction(
            "measure-id", Measure.class, ActionType.EXPORTED_TESTCASES, "test.user", "Excel");
  }

  @Test
  void testGetExcelThrowsException() {
    Principal principal = mock(Principal.class);
    when(principal.getName()).thenReturn("test.user");

    final List<TestCaseExcelExportDTO> testCaseDtos = List.of(new TestCaseExcelExportDTO());

    when(excelClient.exportExcel(eq("measure-id"), eq(testCaseDtos), eq("Bearer TOKEN")))
        .thenThrow(new RuntimeException("Excel export failed"));

    RuntimeException thrown =
        assertThrows(
            RuntimeException.class,
            () -> exportController.getExcel(principal, "measure-id", testCaseDtos, "Bearer TOKEN"));

    assertEquals("Excel export failed", thrown.getMessage());

    verifyNoInteractions(actionLogService);
  }
}
