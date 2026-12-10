package cms.gov.madie.measure.resources;

import cms.gov.madie.measure.services.AppConfigService;
import cms.gov.madie.measure.services.DraftValueSetOverrideService;
import cms.gov.madie.measure.services.MeasureService;
import gov.cms.madie.models.measure.DraftValueSetOverride;
import java.security.Principal;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@Slf4j
@RestController
@RequiredArgsConstructor
public class DraftValueSetOverrideController extends AbstractMeasureController {

  private final DraftValueSetOverrideService draftValueSetOverrideService;
  private final MeasureService measureService;
  private final AppConfigService appConfigService;

  @Override
  protected AppConfigService getAppConfigService() {
    return appConfigService;
  }

  @GetMapping("/measures/{measureId}/draft-value-set-overrides")
  public ResponseEntity<List<DraftValueSetOverride>> getDraftValueSetOverrides(
      @PathVariable("measureId") String measureId, Principal principal) {
    final String username = principal.getName().toLowerCase();
    log.info(
        "User [{}] is retrieving the draft value set override list of Measure [{}]",
        username,
        measureId);
    return ResponseEntity.ok(draftValueSetOverrideService.getDraftValueSetOverrides(measureId));
  }

  @PutMapping("/measures/{measureId}/draft-value-set-overrides")
  public ResponseEntity<List<DraftValueSetOverride>> updateDraftValueSetOverrides(
      @PathVariable("measureId") String measureId,
      @RequestBody List<DraftValueSetOverride> draftValueSetOverrides,
      Principal principal) {
    final String username = principal.getName().toLowerCase();
    log.info(
        "User [{}] is saving the draft value set override list of Measure [{}]",
        username,
        measureId);
    checkMeasureLock(measureService.findMeasureById(measureId), username);
    return ResponseEntity.ok(
        draftValueSetOverrideService.updateDraftValueSetOverrides(
            measureId, draftValueSetOverrides, username));
  }
}
