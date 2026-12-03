package cms.gov.madie.measure.resources;

import cms.gov.madie.measure.dto.MeasureListDTO;
import cms.gov.madie.measure.dto.MeasureSearchCriteria;
import cms.gov.madie.measure.services.MeasureReviewService;
import gov.cms.madie.models.common.OwnershipType;
import gov.cms.madie.models.measure.MeasureReview;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import java.security.Principal;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Slf4j
@RestController
@RequiredArgsConstructor
public class MeasureReviewController {

  private final MeasureReviewService measureReviewService;

  @GetMapping("/measures/{measureId}/review/ready-note/read")
  public ResponseEntity<Boolean> isReviewNoteRead(
      @PathVariable String measureId,
      @RequestParam Instant markedForReviewAt,
      Principal principal) {
    return ResponseEntity.ok(
        measureReviewService.isReviewNoteRead(
            measureId, markedForReviewAt, principal.getName().toLowerCase(java.util.Locale.ROOT)));
  }

  @PostMapping("/measures/{measureId}/review/ready-note/read")
  public ResponseEntity<Void> markReviewNoteRead(
      @PathVariable String measureId,
      @RequestParam Instant markedForReviewAt,
      Principal principal) {
    measureReviewService.markReviewNoteRead(
        measureId, markedForReviewAt, principal.getName().toLowerCase(java.util.Locale.ROOT));
    return ResponseEntity.noContent().build();
  }

  @PostMapping("/measures/{measureId}/review/comments/read")
  public ResponseEntity<Void> markCommentsRead(
      @PathVariable String measureId,
      @Valid @RequestBody @NotEmpty List<@NotBlank String> commentIds,
      Principal principal) {
    measureReviewService.markCommentsRead(
        measureId, commentIds, principal.getName().toLowerCase(java.util.Locale.ROOT));
    return ResponseEntity.noContent().build();
  }

  @PostMapping("/measures/{measureId}/review")
  public ResponseEntity<MeasureReview> createReview(
      @PathVariable String measureId, @RequestBody MeasureReview review, Principal principal) {
    final String username = principal.getName().toLowerCase();
    log.info("User [{}] is creating a review for Measure [{}]", username, measureId);
    review.setMeasureId(measureId);
    MeasureReview created = measureReviewService.createReview(review, username);
    return ResponseEntity.status(HttpStatus.CREATED).body(created);
  }

  @PutMapping("/measures/{measureId}/review")
  public ResponseEntity<MeasureReview> updateReview(
      @PathVariable String measureId, @RequestBody MeasureReview review, Principal principal) {
    final String username = principal.getName().toLowerCase();
    log.info("User [{}] is updating the review for Measure [{}]", username, measureId);
    return ResponseEntity.ok(measureReviewService.updateReview(measureId, review, username));
  }

  @GetMapping("/measures/{measureId}/review")
  public ResponseEntity<MeasureReview> getReviewByMeasureId(@PathVariable String measureId) {
    return ResponseEntity.ok(measureReviewService.getReviewByMeasureId(measureId));
  }

  @PutMapping("/measures/reviews/searches")
  public ResponseEntity<Page<MeasureListDTO>> searchMeasuresInReview(
      Principal principal,
      @RequestBody(required = false) MeasureSearchCriteria searchCriteria,
      @RequestParam(name = "ownershipTypes", required = false) List<OwnershipType> ownershipTypes,
      @RequestParam(required = false, defaultValue = "10", name = "limit") int limit,
      @RequestParam(required = false, defaultValue = "0", name = "page") int page,
      @RequestParam(required = false, defaultValue = "lastModifiedAt", name = "sort") String sort,
      @RequestParam(required = false, defaultValue = "DESC", name = "direction") String direction) {
    final String username = principal.getName().toLowerCase();
    log.info("User [{}] is fetching [{}] measures under review", username, ownershipTypes);
    final Pageable pageReq =
        PageRequest.of(page, limit, Sort.by(Sort.Direction.valueOf(direction), sort));
    return ResponseEntity.ok(
        measureReviewService.getMeasuresInReview(
            searchCriteria, ownershipTypes, pageReq, username));
  }

  @GetMapping("/measures/measure-set/{measureSetId}/reviews")
  public ResponseEntity<List<MeasureReview>> getReviewsByMeasureSetId(
      @PathVariable String measureSetId) {
    return ResponseEntity.ok(measureReviewService.getReviewsByMeasureSetId(measureSetId));
  }
}
