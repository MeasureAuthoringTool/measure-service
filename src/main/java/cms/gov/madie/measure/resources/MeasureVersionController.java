package cms.gov.madie.measure.resources;

import static cms.gov.madie.measure.services.VersionService.VersionValidationResult.TEST_CASE_ERROR;

import cms.gov.madie.measure.exceptions.InvalidIdException;
import cms.gov.madie.measure.services.AppConfigService;
import cms.gov.madie.measure.services.MeasureService;
import cms.gov.madie.measure.services.MeasureVersionRevertService;
import cms.gov.madie.measure.services.VersionService;
import gov.cms.madie.models.measure.*;
import java.security.Principal;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/measures")
public class MeasureVersionController extends AbstractMeasureController {

  private final VersionService versionService;
  private final MeasureService measureService;
  private final MeasureVersionRevertService measureVersionRevertService;
  private final AppConfigService appConfigService;

  @Override
  protected AppConfigService getAppConfigService() {
    return appConfigService;
  }

  @PutMapping("/{id}/version")
  public ResponseEntity<Measure> createVersion(
      @PathVariable("id") String id,
      @RequestParam String versionType,
      Principal principal,
      @RequestHeader("Authorization") String accessToken) {
    final String username = principal.getName().toLowerCase();
    final Measure existingMeasure = measureService.findMeasureById(id);
    checkMeasureLock(existingMeasure, username);
    return ResponseEntity.ok(versionService.createVersion(id, versionType, username, accessToken));
  }

  @PutMapping("/{id}/correct-version")
  public ResponseEntity<Measure> changeMeasureVersion(
      @PathVariable("id") String id,
      @RequestParam String inCorrectVersion,
      @RequestParam String draftVersion,
      Principal principal) {
    return ResponseEntity.ok(
        measureVersionRevertService.revertToDraftVersion(
            id,
            inCorrectVersion,
            draftVersion,
            principal.getName().toLowerCase(),
            null,
            false));
  }

  @GetMapping("/{id}/version")
  public ResponseEntity<Void> checkValidVersion(
      @PathVariable("id") String id,
      @RequestParam String versionType,
      Principal principal,
      @RequestHeader("Authorization") String accessToken) {
    var validationResult =
        versionService.checkValidVersioning(
            id, versionType, principal.getName().toLowerCase(), accessToken);
    if (validationResult == TEST_CASE_ERROR) {
      return new ResponseEntity<>(HttpStatus.ACCEPTED);
    }
    return new ResponseEntity<>(HttpStatus.OK);
  }

  @GetMapping("/{id}/next-version")
  public ResponseEntity<String> getNextVersionNumber(
      @PathVariable("id") String id, @RequestParam String versionType) {
    Measure measure = measureService.findMeasureById(id);
    return ResponseEntity.ok(versionService.getNextVersion(measure, versionType).toString());
  }

  @PostMapping("/{id}/draft")
  public ResponseEntity<Measure> createDraft(
      @RequestHeader("Authorization") String accessToken,
      @PathVariable("id") String id,
      @RequestBody final Measure measure,
      Principal principal) {
    if (StringUtils.isBlank(measure.getMeasureName())) {
      throw new InvalidIdException("Measure name is required.");
    }
    var output =
        versionService.createDraft(
            id,
            measure.getMeasureName(),
            measure.getModel(),
            principal.getName().toLowerCase(),
            accessToken);
    return ResponseEntity.status(HttpStatus.CREATED).body(output);
  }
}
