package cms.gov.madie.measure.resources;

import gov.cms.madie.models.common.ModelCapabilityStatement;
import cms.gov.madie.measure.services.ModelCapabilityStatementService;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Validated
@RequiredArgsConstructor
@RequestMapping("/model-capability-statements")
public class ModelCapabilityStatementController {
  private final ModelCapabilityStatementService service;

  @GetMapping
  public ResponseEntity<ModelCapabilityStatement> getByModel(@RequestParam @NotBlank String model) {
    return ResponseEntity.ok(service.findByModel(model));
  }
}
