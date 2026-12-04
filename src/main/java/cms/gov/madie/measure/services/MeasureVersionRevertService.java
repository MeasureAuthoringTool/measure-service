package cms.gov.madie.measure.services;

import cms.gov.madie.measure.exceptions.HarpIdMismatchException;
import cms.gov.madie.measure.exceptions.InvalidRequestException;
import cms.gov.madie.measure.exceptions.InvalidResourceStateException;
import cms.gov.madie.measure.exceptions.MeasureNotDraftableException;
import cms.gov.madie.measure.exceptions.ResourceNotFoundException;
import cms.gov.madie.measure.repositories.CqmMeasureRepository;
import cms.gov.madie.measure.repositories.ExportRepository;
import cms.gov.madie.measure.repositories.MeasureRepository;
import cms.gov.madie.measure.utils.MeasureServiceUtil;
import gov.cms.madie.models.common.ActionType;
import gov.cms.madie.models.common.ModelType;
import gov.cms.madie.models.common.Version;
import gov.cms.madie.models.cqm.CqmMeasure;
import gov.cms.madie.models.measure.Export;
import gov.cms.madie.models.measure.Measure;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.collections4.CollectionUtils;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
public class MeasureVersionRevertService {

  public static final String VERSION_FORMAT_ERROR =
      "New Draft Version # must be in the format #.#.###";
  public static final String VERSION_LOWER_ERROR =
      "New Draft Version # must be lower than existing version number";
  public static final String VERSION_DUPLICATE_ERROR =
      "New Draft Version # must not be a version that has been used previously for this measure";

  public static final String ADMIN_VERSION_LOWER_ERROR =
      "New version # must be lower than the intended final version number";
  public static final String ADMIN_VERSION_DUPLICATE_ERROR =
      "New version # must not be one that has been used previously for this measure";

  private static final Pattern VERSION_FORMAT = Pattern.compile("^\\d+\\.\\d+\\.\\d{3}$");

  private static final Comparator<Version> VERSION_ORDER =
      Comparator.comparingInt(Version::getMajor)
          .thenComparingInt(Version::getMinor)
          .thenComparingInt(Version::getRevisionNumber);

  private final MeasureService measureService;
  private final MeasureRepository measureRepository;
  private final ExportRepository exportRepository;
  private final CqmMeasureRepository cqmMeasureRepository;
  private final ActionLogService actionLogService;

  public Measure correctMeasureVersion(
      String id,
      String inCorrectVersion,
      String draftVersion,
      String username,
      String ownerHarpId,
      boolean isAdmin) {
    Measure measure = findMeasureAtVersion(id, inCorrectVersion);

    if (isAdmin) {
      verifyHarpIdMatchesMeasureSetOwner(measure, ownerHarpId);
    } else {
      // owner or shared-with user only
      measureService.verifyAuthorization(username, measure);
    }

    verifyNoOtherDraftInSet(measure);

    if (draftVersion == null || !VERSION_FORMAT.matcher(draftVersion).matches()) {
      throw new InvalidRequestException(VERSION_FORMAT_ERROR);
    }
    verifyDraftVersionIsLower(
        inCorrectVersion, draftVersion, isAdmin ? ADMIN_VERSION_LOWER_ERROR : VERSION_LOWER_ERROR);
    verifyDraftVersionIsUnused(
        measure, draftVersion, isAdmin ? ADMIN_VERSION_DUPLICATE_ERROR : VERSION_DUPLICATE_ERROR);

    Measure revertedMeasure =
        applyRevert(
            id,
            measure,
            draftVersion,
            username,
            String.format(
                "Reverted from version %s to %s%s",
                inCorrectVersion, draftVersion, isAdmin ? " by MADiE Admin" : ""));

    log.info(
        "{} [{}] reverted measure [{}] from version [{}] to draft version [{}]",
        isAdmin ? "Admin user" : "User",
        username,
        id,
        inCorrectVersion,
        draftVersion);

    return revertedMeasure;
  }

  private void verifyHarpIdMatchesMeasureSetOwner(Measure measure, String harpId) {
    if (!measure.getMeasureSet().getOwner().equalsIgnoreCase(harpId)) {
      throw new HarpIdMismatchException(
          harpId, measure.getMeasureSet().getOwner(), measure.getId());
    }
  }

  private Measure findMeasureAtVersion(String id, String inCorrectVersion) {
    Measure measure = measureService.findMeasureById(id);
    if (measure == null || !measure.getVersion().toString().equals(inCorrectVersion)) {
      throw new ResourceNotFoundException(
          String.format(
              "Could not find Measure with id of %s and / or a version of %s",
              id, inCorrectVersion));
    }
    return measure;
  }

  private void verifyNoOtherDraftInSet(Measure measure) {
    List<Measure> draftsInSet =
        measureRepository.findAllByMeasureSetIdInAndActiveAndMeasureMetaDataDraft(
            List.of(measure.getMeasureSetId()), true, true);
    if (!CollectionUtils.isEmpty(draftsInSet)
        && !draftsInSet.get(0).getId().equals(measure.getId())) {
      throw new MeasureNotDraftableException(
          measure.getId(), "Only one draft is permitted per measure.");
    }
  }

  private void verifyDraftVersionIsLower(
      String inCorrectVersion, String draftVersion, String error) {
    if (VERSION_ORDER.compare(Version.parse(draftVersion), Version.parse(inCorrectVersion)) >= 0) {
      throw new InvalidRequestException(error);
    }
  }

  private void verifyDraftVersionIsUnused(Measure measure, String draftVersion, String error) {
    Version requestedVersion = Version.parse(draftVersion);
    boolean alreadyUsed =
        measureRepository.findAllByMeasureSetIdAndActive(measure.getMeasureSetId(), true).stream()
            .anyMatch(
                candidate ->
                    candidate.getVersion() != null
                        && VERSION_ORDER.compare(requestedVersion, candidate.getVersion()) == 0);
    if (alreadyUsed) {
      throw new InvalidResourceStateException(error);
    }
  }

  private Measure applyRevert(
      String id, Measure measure, String draftVersion, String username, String auditMessage) {
    Version newDraftVersion = Version.parse(draftVersion);
    measure.setCql(
        measure
            .getCql()
            .replace(
                MeasureServiceUtil.generateLibraryContentLine(
                    measure.getCqlLibraryName(), measure.getVersion()),
                MeasureServiceUtil.generateLibraryContentLine(
                    measure.getCqlLibraryName(), newDraftVersion)));
    measure.setVersion(newDraftVersion);
    measure.getMeasureMetaData().setDraft(true);

    deleteRelevantPackageData(id, measure);

    Measure revertedMeasure = measureRepository.save(measure);

    actionLogService.logAction(
        measure.getId(), Measure.class, ActionType.VERSION_REVERT, username, auditMessage);

    return revertedMeasure;
  }

  private void deleteRelevantPackageData(String id, Measure measure) {
    // QI-Core measure: delete the export
    // QDM measure: delete the export and the cqmMeasure
    Export export = exportRepository.findByMeasureId(id).orElse(null);
    if (export != null) {
      exportRepository.delete(export);
    }

    if (ModelType.QDM_5_6.getValue().equals(measure.getModel())) {
      CqmMeasure cqmMeasure =
          cqmMeasureRepository.findByHqmfSetIdAndHqmfVersionNumber(
              measure.getMeasureSetId(), measure.getVersionId());
      if (cqmMeasure != null) {
        cqmMeasureRepository.delete(cqmMeasure);
      }
    }
  }
}
