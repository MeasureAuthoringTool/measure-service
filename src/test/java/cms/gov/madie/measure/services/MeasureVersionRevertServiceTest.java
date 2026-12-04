package cms.gov.madie.measure.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import cms.gov.madie.measure.exceptions.HarpIdMismatchException;
import cms.gov.madie.measure.exceptions.InvalidRequestException;
import cms.gov.madie.measure.exceptions.InvalidResourceStateException;
import cms.gov.madie.measure.exceptions.MeasureNotDraftableException;
import cms.gov.madie.measure.exceptions.ResourceNotFoundException;
import cms.gov.madie.measure.exceptions.UnauthorizedException;
import cms.gov.madie.measure.repositories.CqmMeasureRepository;
import cms.gov.madie.measure.repositories.ExportRepository;
import cms.gov.madie.measure.repositories.MeasureRepository;
import gov.cms.madie.models.common.ActionType;
import gov.cms.madie.models.common.ModelType;
import gov.cms.madie.models.common.Version;
import gov.cms.madie.models.cqm.CqmMeasure;
import gov.cms.madie.models.measure.Export;
import gov.cms.madie.models.measure.Measure;
import gov.cms.madie.models.measure.MeasureMetaData;
import gov.cms.madie.models.measure.MeasureSet;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class MeasureVersionRevertServiceTest {

  @Mock private MeasureService measureService;
  @Mock private MeasureRepository measureRepository;
  @Mock private ExportRepository exportRepository;
  @Mock private CqmMeasureRepository cqmMeasureRepository;
  @Mock private ActionLogService actionLogService;

  @InjectMocks private MeasureVersionRevertService measureVersionRevertService;

  @Captor private ArgumentCaptor<String> additionalInfoCaptor;

  private static final String MEASURE_ID = "measure-id";
  private static final String MEASURE_SET_ID = "measure-set-id";
  private static final String USERNAME = "test.user";

  private Measure measure;

  @BeforeEach
  void setUp() {
    measure =
        Measure.builder()
            .id(MEASURE_ID)
            .measureSetId(MEASURE_SET_ID)
            .measureName("Test Measure")
            .cqlLibraryName("TestLib")
            .model(ModelType.QI_CORE.getValue())
            .version(Version.parse("3.2.003"))
            .cql("library TestLib version '3.2.003'\nusing FHIR version '4.0.1'")
            .measureMetaData(MeasureMetaData.builder().draft(false).build())
            .measureSet(MeasureSet.builder().owner(USERNAME).build())
            .build();

    when(measureService.findMeasureById(MEASURE_ID)).thenReturn(measure);
    when(measureRepository.findAllByMeasureSetIdInAndActiveAndMeasureMetaDataDraft(
            List.of(MEASURE_SET_ID), true, true))
        .thenReturn(List.of());
    when(measureRepository.findAllByMeasureSetIdAndActive(MEASURE_SET_ID, true))
        .thenReturn(List.of(measure));
    when(exportRepository.findByMeasureId(anyString())).thenReturn(Optional.empty());
    when(measureRepository.save(any(Measure.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));
  }

  @Test
  void revertsVersionToDraftAndLogsTheAction() {
    Measure reverted =
        measureVersionRevertService.correctMeasureVersion(
            MEASURE_ID, "3.2.003", "3.1.999", USERNAME, null, false);

    assertEquals("3.1.999", reverted.getVersion().toString());
    assertTrue(reverted.getMeasureMetaData().isDraft());
    assertTrue(reverted.getCql().contains("library TestLib version '3.1.999'"));
    assertTrue(reverted.getCql().contains("using FHIR version '4.0.1'"));

    verify(measureService, times(1)).verifyAuthorization(USERNAME, measure);
    verify(measureRepository, times(1)).save(measure);
    verify(actionLogService, times(1))
        .logAction(
            eq(MEASURE_ID),
            eq(Measure.class),
            eq(ActionType.VERSION_REVERT),
            eq(USERNAME),
            additionalInfoCaptor.capture());
    assertEquals("Reverted from version 3.2.003 to 3.1.999", additionalInfoCaptor.getValue());
  }

  @Test
  void throwsWhenMeasureDoesNotExist() {
    when(measureService.findMeasureById(MEASURE_ID)).thenReturn(null);

    assertThrows(
        ResourceNotFoundException.class,
        () ->
            measureVersionRevertService.correctMeasureVersion(
                MEASURE_ID, "3.2.003", "3.1.999", USERNAME, null, false));
    verify(measureRepository, never()).save(any(Measure.class));
    verifyNoInteractions(actionLogService);
  }

  @Test
  void throwsWhenCurrentVersionDoesNotMatch() {
    assertThrows(
        ResourceNotFoundException.class,
        () ->
            measureVersionRevertService.correctMeasureVersion(
                MEASURE_ID, "9.9.999", "3.1.999", USERNAME, null, false));
    verify(measureRepository, never()).save(any(Measure.class));
  }

  @Test
  void throwsWhenUserIsNotOwnerOrShared() {
    doThrow(new UnauthorizedException("Measure", MEASURE_ID, "other.user"))
        .when(measureService)
        .verifyAuthorization("other.user", measure);

    assertThrows(
        UnauthorizedException.class,
        () ->
            measureVersionRevertService.correctMeasureVersion(
                MEASURE_ID, "3.2.003", "3.1.999", "other.user", null, false));
    verify(measureRepository, never()).save(any(Measure.class));
  }

  @Test
  void throwsWhenMeasureSetAlreadyHasAnotherDraft() {
    Measure otherDraft = Measure.builder().id("other-id").measureSetId(MEASURE_SET_ID).build();
    when(measureRepository.findAllByMeasureSetIdInAndActiveAndMeasureMetaDataDraft(
            List.of(MEASURE_SET_ID), true, true))
        .thenReturn(List.of(otherDraft));

    assertThrows(
        MeasureNotDraftableException.class,
        () ->
            measureVersionRevertService.correctMeasureVersion(
                MEASURE_ID, "3.2.003", "3.1.999", USERNAME, null, false));
    verify(measureRepository, never()).save(any(Measure.class));
  }

  @Test
  void throwsWhenNewDraftVersionIsMalformed() {
    InvalidRequestException exception =
        assertThrows(
            InvalidRequestException.class,
            () ->
                measureVersionRevertService.correctMeasureVersion(
                    MEASURE_ID, "3.2.003", "3.1.99", USERNAME, null, false));
    assertEquals(MeasureVersionRevertService.VERSION_FORMAT_ERROR, exception.getMessage());
  }

  @Test
  void throwsWhenNewDraftVersionIsNotLowerThanCurrentVersion() {
    InvalidRequestException exception =
        assertThrows(
            InvalidRequestException.class,
            () ->
                measureVersionRevertService.correctMeasureVersion(
                    MEASURE_ID, "3.2.003", "3.2.003", USERNAME, null, false));
    assertEquals(MeasureVersionRevertService.VERSION_LOWER_ERROR, exception.getMessage());
  }

  @Test
  void throwsWhenNewDraftVersionWasUsedPreviously() {
    Measure previous =
        Measure.builder()
            .id("previous-id")
            .measureSetId(MEASURE_SET_ID)
            .version(Version.parse("3.1.999"))
            .build();
    when(measureRepository.findAllByMeasureSetIdAndActive(MEASURE_SET_ID, true))
        .thenReturn(List.of(measure, previous));

    InvalidResourceStateException exception =
        assertThrows(
            InvalidResourceStateException.class,
            () ->
                measureVersionRevertService.correctMeasureVersion(
                    MEASURE_ID, "3.2.003", "3.1.999", USERNAME, null, false));
    assertEquals(MeasureVersionRevertService.VERSION_DUPLICATE_ERROR, exception.getMessage());
  }

  @Test
  void deletesStaleExportForQiCoreMeasure() {
    Export export = Export.builder().id("export-id").measureId(MEASURE_ID).build();
    when(exportRepository.findByMeasureId(MEASURE_ID)).thenReturn(Optional.of(export));

    measureVersionRevertService.correctMeasureVersion(
        MEASURE_ID, "3.2.003", "3.1.999", USERNAME, null, false);

    verify(exportRepository, times(1)).delete(export);
    verifyNoInteractions(cqmMeasureRepository);
  }

  @Test
  void deletesStaleExportAndCqmMeasureForQdmMeasure() {
    measure.setModel(ModelType.QDM_5_6.getValue());
    Export export = Export.builder().id("export-id").measureId(MEASURE_ID).build();
    when(exportRepository.findByMeasureId(MEASURE_ID)).thenReturn(Optional.of(export));
    CqmMeasure cqmMeasure = new CqmMeasure();
    when(cqmMeasureRepository.findByHqmfSetIdAndHqmfVersionNumber(eq(MEASURE_SET_ID), any()))
        .thenReturn(cqmMeasure);

    measureVersionRevertService.correctMeasureVersion(
        MEASURE_ID, "3.2.003", "3.1.999", USERNAME, null, false);

    verify(exportRepository, times(1)).delete(export);
    verify(cqmMeasureRepository, times(1)).delete(cqmMeasure);
  }

  @Test
  void revertsVersionAsAdminAndLogsTheActionWithTheAdminSuffix() {
    Measure reverted =
        measureVersionRevertService.correctMeasureVersion(
            MEASURE_ID, "3.2.003", "3.1.999", "admin.user", USERNAME, true);

    assertEquals("3.1.999", reverted.getVersion().toString());
    assertTrue(reverted.getMeasureMetaData().isDraft());
    assertTrue(reverted.getCql().contains("library TestLib version '3.1.999'"));

    // the admin screen authorizes on the submitted HARP id, not on the acting user
    verify(measureService, never()).verifyAuthorization(anyString(), any(Measure.class));
    verify(measureRepository, times(1)).save(measure);
    verify(actionLogService, times(1))
        .logAction(
            eq(MEASURE_ID),
            eq(Measure.class),
            eq(ActionType.VERSION_REVERT),
            eq("admin.user"),
            additionalInfoCaptor.capture());
    assertEquals(
        "Reverted from version 3.2.003 to 3.1.999 by MADiE Admin", additionalInfoCaptor.getValue());
  }

  @Test
  void throwsWhenAdminHarpIdDoesNotMatchTheMeasureSetOwner() {
    assertThrows(
        HarpIdMismatchException.class,
        () ->
            measureVersionRevertService.correctMeasureVersion(
                MEASURE_ID, "3.2.003", "3.1.999", "admin.user", "someone.else", true));

    verify(measureRepository, never()).save(any(Measure.class));
    verifyNoInteractions(actionLogService);
  }

  @Test
  void throwsWhenAdminCurrentVersionDoesNotMatch() {
    assertThrows(
        ResourceNotFoundException.class,
        () ->
            measureVersionRevertService.correctMeasureVersion(
                MEASURE_ID, "9.9.999", "3.1.999", "admin.user", USERNAME, true));
  }

  @Test
  void throwsWhenAdminMeasureSetAlreadyHasAnotherDraft() {
    when(measureRepository.findAllByMeasureSetIdInAndActiveAndMeasureMetaDataDraft(
            List.of(MEASURE_SET_ID), true, true))
        .thenReturn(List.of(Measure.builder().id("another-draft").build()));

    assertThrows(
        MeasureNotDraftableException.class,
        () ->
            measureVersionRevertService.correctMeasureVersion(
                MEASURE_ID, "3.2.003", "3.1.999", "admin.user", USERNAME, true));
  }

  @Test
  void throwsWithTheOriginalMessageWhenAdminDraftVersionIsNotLower() {
    InvalidRequestException exception =
        assertThrows(
            InvalidRequestException.class,
            () ->
                measureVersionRevertService.correctMeasureVersion(
                    MEASURE_ID, "3.2.003", "3.2.004", "admin.user", USERNAME, true));

    assertEquals(MeasureVersionRevertService.ADMIN_VERSION_LOWER_ERROR, exception.getMessage());
  }

  @Test
  void throwsWithTheOriginalMessageWhenAdminDraftVersionWasUsedPreviously() {
    Measure previous =
        Measure.builder()
            .id("older")
            .measureSetId(MEASURE_SET_ID)
            .version(Version.parse("3.1.999"))
            .build();
    when(measureRepository.findAllByMeasureSetIdAndActive(MEASURE_SET_ID, true))
        .thenReturn(List.of(measure, previous));

    InvalidResourceStateException exception =
        assertThrows(
            InvalidResourceStateException.class,
            () ->
                measureVersionRevertService.correctMeasureVersion(
                    MEASURE_ID, "3.2.003", "3.1.999", "admin.user", USERNAME, true));

    assertEquals(MeasureVersionRevertService.ADMIN_VERSION_DUPLICATE_ERROR, exception.getMessage());
  }

  @Test
  void rejectsAMalformedDraftVersionInBothFlows() {
    // the #.#.### rule applies to the admin screen as well, with the same message
    for (boolean isAdmin : new boolean[] {false, true}) {
      InvalidRequestException exception =
          assertThrows(
              InvalidRequestException.class,
              () ->
                  measureVersionRevertService.correctMeasureVersion(
                      MEASURE_ID, "3.2.003", "3.1.9", "admin.user", USERNAME, isAdmin));
      assertEquals(MeasureVersionRevertService.VERSION_FORMAT_ERROR, exception.getMessage());
    }

    verify(measureRepository, never()).save(any(Measure.class));
    verifyNoInteractions(actionLogService);
  }

  @Test
  void rejectsABlankOrMissingDraftVersionRatherThanRevertingToZero() {
    // Version.parse would read these as 0.0.000, which must never look like a valid lower version
    for (String draftVersion : new String[] {"   ", null}) {
      for (boolean isAdmin : new boolean[] {false, true}) {
        InvalidRequestException exception =
            assertThrows(
                InvalidRequestException.class,
                () ->
                    measureVersionRevertService.correctMeasureVersion(
                        MEASURE_ID, "3.2.003", draftVersion, "admin.user", USERNAME, isAdmin));
        assertEquals(MeasureVersionRevertService.VERSION_FORMAT_ERROR, exception.getMessage());
      }
    }

    verify(measureRepository, never()).save(any(Measure.class));
    verifyNoInteractions(actionLogService);
  }
}
