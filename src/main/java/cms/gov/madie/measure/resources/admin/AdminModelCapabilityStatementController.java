package cms.gov.madie.measure.resources.admin;

import cms.gov.madie.measure.config.security.AdminOnly;
import gov.cms.madie.models.common.ModelCapabilityStatement;
import cms.gov.madie.measure.services.ModelCapabilityStatementService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@AdminOnly
@RequiredArgsConstructor
@RequestMapping("/admin/model-capability-statements")
public class AdminModelCapabilityStatementController {
  private final ModelCapabilityStatementService modelCapabilityStatementService;

  @PostMapping
  public ResponseEntity<ModelCapabilityStatement> create(
      @Valid @RequestBody ModelCapabilityStatement statement) {
    return ResponseEntity.status(HttpStatus.CREATED)
        .body(modelCapabilityStatementService.create(statement));
  }

  @PutMapping("/{model}")
  public ResponseEntity<ModelCapabilityStatement> update(
      @PathVariable String model, @Valid @RequestBody ModelCapabilityStatement statement) {
    return ResponseEntity.ok(modelCapabilityStatementService.update(model, statement));
  }
}
