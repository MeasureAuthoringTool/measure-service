package cms.gov.madie.measure.resources;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import cms.gov.madie.measure.exceptions.LockNotObtainedException;
import cms.gov.madie.measure.services.AppConfigService;
import cms.gov.madie.measure.services.DraftValueSetOverrideService;
import cms.gov.madie.measure.services.MeasureService;
import gov.cms.madie.models.measure.DraftValueSetOverride;
import gov.cms.madie.models.measure.Measure;
import gov.cms.madie.models.measure.MeasureLock;
import java.security.Principal;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

@ExtendWith(MockitoExtension.class)
class DraftValueSetOverrideControllerTest {

  private static final String MEASURE_ID = "measure-1";
  private static final String USERNAME = "test.user";
  private static final String HYPERTENSION_OID = "2.16.840.1.113883.3.666.5.1002";

  @InjectMocks private DraftValueSetOverrideController controller;

  @Mock private DraftValueSetOverrideService draftValueSetOverrideService;

  @Mock private MeasureService measureService;

  @Mock private AppConfigService appConfigService;

  private Principal principal;
  private Measure measure;
  private DraftValueSetOverride override;

  @BeforeEach
  void setUp() {
    principal = mock(Principal.class);
    measure = Measure.builder().id(MEASURE_ID).measureName("Test Measure").build();
    override = DraftValueSetOverride.builder().oid(HYPERTENSION_OID).name("Hypertension").build();
  }

  @Test
  void getDraftValueSetOverridesReturnsList() {
    when(principal.getName()).thenReturn(USERNAME);
    when(draftValueSetOverrideService.getDraftValueSetOverrides(MEASURE_ID))
        .thenReturn(List.of(override));

    ResponseEntity<List<DraftValueSetOverride>> response =
        controller.getDraftValueSetOverrides(MEASURE_ID, principal);

    assertEquals(HttpStatus.OK, response.getStatusCode());
    assertEquals(1, response.getBody().size());
    assertEquals(HYPERTENSION_OID, response.getBody().get(0).getOid());
  }

  @Test
  void updateDraftValueSetOverridesReturnsSavedList() {
    when(principal.getName()).thenReturn("Test.User");
    when(measureService.findMeasureById(MEASURE_ID)).thenReturn(measure);
    when(draftValueSetOverrideService.updateDraftValueSetOverrides(
            MEASURE_ID, List.of(override), USERNAME))
        .thenReturn(List.of(override));

    ResponseEntity<List<DraftValueSetOverride>> response =
        controller.updateDraftValueSetOverrides(MEASURE_ID, List.of(override), principal);

    assertEquals(HttpStatus.OK, response.getStatusCode());
    assertEquals(1, response.getBody().size());
    assertEquals(HYPERTENSION_OID, response.getBody().get(0).getOid());
  }

  @Test
  void updateDraftValueSetOverridesRejectsMeasureLockedByAnotherUser() {
    when(principal.getName()).thenReturn(USERNAME);
    measure.setMeasureLock(MeasureLock.builder().lockedBy("another.user").build());
    when(measureService.findMeasureById(MEASURE_ID)).thenReturn(measure);

    assertThrows(
        LockNotObtainedException.class,
        () -> controller.updateDraftValueSetOverrides(MEASURE_ID, List.of(override), principal));
    verify(draftValueSetOverrideService, never())
        .updateDraftValueSetOverrides(anyString(), anyList(), anyString());
  }
}
