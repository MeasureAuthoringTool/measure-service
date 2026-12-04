package cms.gov.madie.measure.resources;

import static org.hamcrest.CoreMatchers.containsString;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import cms.gov.madie.measure.config.security.SecurityConfigTest;
import cms.gov.madie.measure.exceptions.BadVersionRequestException;
import cms.gov.madie.measure.exceptions.InvalidCompositeMeasureException;
import cms.gov.madie.measure.exceptions.InvalidRequestException;
import cms.gov.madie.measure.exceptions.InvalidResourceStateException;
import cms.gov.madie.measure.exceptions.MeasureNotDraftableException;
import cms.gov.madie.measure.exceptions.ResourceNotFoundException;
import cms.gov.madie.measure.exceptions.UnauthorizedException;
import cms.gov.madie.measure.services.AppConfigService;
import cms.gov.madie.measure.services.MeasureService;
import cms.gov.madie.measure.services.MeasureVersionRevertService;
import cms.gov.madie.measure.services.VersionService;
import gov.cms.madie.models.common.Version;
import gov.cms.madie.models.measure.Measure;
import gov.cms.madie.models.measure.MeasureMetaData;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@WebMvcTest({MeasureVersionController.class})
@ExtendWith(MockitoExtension.class)
@ActiveProfiles("test")
@Import(SecurityConfigTest.class)
public class MeasureVersionControllerMvcTest {

  @Autowired private MockMvc mockMvc;

  @Autowired private VersionService versionService;
  @Autowired private MeasureService measureService;
  @Autowired private MeasureVersionRevertService measureVersionRevertService;
  @Autowired private AppConfigService appConfigService;

  @Captor private ArgumentCaptor<Measure> measureArgumentCaptor;

  private static final String TEST_USER_ID = "test-user-id";
  private static final String TEST_ACCESS_TOKEN = "test-user-access-token";

  @BeforeEach
  void setUp() {
    Mockito.reset(versionService, measureService, measureVersionRevertService, appConfigService);

    // Setup default mocks for lock check
    Measure mockMeasure = new Measure();
    mockMeasure.setId("testMeasureId");
    when(measureService.findMeasureById(anyString())).thenReturn(mockMeasure);
    when(appConfigService.isFlagEnabled(any())).thenReturn(false);
  }

  @TestConfiguration
  static class MockConfig {
    @Bean
    VersionService versionService() {
      return Mockito.mock(VersionService.class);
    }

    @Bean
    MeasureService measureService() {
      return Mockito.mock(MeasureService.class);
    }

    @Bean
    MeasureVersionRevertService measureVersionRevertService() {
      return Mockito.mock(MeasureVersionRevertService.class);
    }

    @Bean
    AppConfigService appConfigService() {
      return Mockito.mock(AppConfigService.class);
    }
  }

  @Test
  void testChangeVersionReturnsRevertedMeasure() throws Exception {
    Measure revertedMeasure =
        Measure.builder()
            .id("testMeasureId")
            .measureName("Test Measure")
            .version(Version.parse("1.2.000"))
            .measureMetaData(MeasureMetaData.builder().draft(true).build())
            .build();
    when(measureVersionRevertService.correctMeasureVersion(
            anyString(), anyString(), anyString(), anyString(), any(), anyBoolean()))
        .thenReturn(revertedMeasure);

    mockMvc
        .perform(
            put("/measures/testMeasureId/correct-version")
                .queryParam("inCorrectVersion", "1.3.000")
                .queryParam("draftVersion", "1.2.000")
                .with(user(TEST_USER_ID))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON_VALUE))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.version").value("1.2.000"))
        .andExpect(jsonPath("$.measureMetaData.draft").value(true));

    verify(measureVersionRevertService, times(1))
        .correctMeasureVersion(
            eq("testMeasureId"),
            eq("1.3.000"),
            eq("1.2.000"),
            eq(TEST_USER_ID),
            isNull(),
            eq(false));
  }

  @Test
  void testChangeVersionReturnsNotFoundWhenVersionDoesNotMatch() throws Exception {
    when(measureVersionRevertService.correctMeasureVersion(
            anyString(), anyString(), anyString(), anyString(), any(), anyBoolean()))
        .thenThrow(new ResourceNotFoundException("Measure", "testMeasureId"));

    mockMvc
        .perform(
            put("/measures/testMeasureId/correct-version")
                .queryParam("inCorrectVersion", "9.9.999")
                .queryParam("draftVersion", "1.2.000")
                .with(user(TEST_USER_ID))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON_VALUE))
        .andExpect(status().isNotFound());
  }

  @Test
  void testChangeVersionReturnsForbiddenForUnauthorizedUser() throws Exception {
    when(measureVersionRevertService.correctMeasureVersion(
            anyString(), anyString(), anyString(), anyString(), any(), anyBoolean()))
        .thenThrow(new UnauthorizedException("Measure", "testMeasureId", TEST_USER_ID));

    mockMvc
        .perform(
            put("/measures/testMeasureId/correct-version")
                .queryParam("inCorrectVersion", "1.3.000")
                .queryParam("draftVersion", "1.2.000")
                .with(user(TEST_USER_ID))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON_VALUE))
        .andExpect(status().isForbidden());
  }

  @Test
  void testChangeVersionReturnsBadRequestForVersionNotLower() throws Exception {
    when(measureVersionRevertService.correctMeasureVersion(
            anyString(), anyString(), anyString(), anyString(), any(), anyBoolean()))
        .thenThrow(new InvalidRequestException(MeasureVersionRevertService.VERSION_LOWER_ERROR));

    mockMvc
        .perform(
            put("/measures/testMeasureId/correct-version")
                .queryParam("inCorrectVersion", "1.3.000")
                .queryParam("draftVersion", "1.4.000")
                .with(user(TEST_USER_ID))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON_VALUE))
        .andExpect(status().isBadRequest());
  }

  @Test
  void testChangeVersionReturnsConflictForPreviouslyUsedVersion() throws Exception {
    when(measureVersionRevertService.correctMeasureVersion(
            anyString(), anyString(), anyString(), anyString(), any(), anyBoolean()))
        .thenThrow(
            new InvalidResourceStateException(MeasureVersionRevertService.VERSION_DUPLICATE_ERROR));

    mockMvc
        .perform(
            put("/measures/testMeasureId/correct-version")
                .queryParam("inCorrectVersion", "1.3.000")
                .queryParam("draftVersion", "1.1.000")
                .with(user(TEST_USER_ID))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON_VALUE))
        .andExpect(status().isConflict());
  }

  @Test
  public void testCreateVersionReturnsResourceNotFoundException() throws Exception {
    when(versionService.createVersion(anyString(), anyString(), anyString(), anyString()))
        .thenThrow(new ResourceNotFoundException("Measure", "testMeasureId"));
    mockMvc
        .perform(
            put("/measures/testMeasureId/version?versionType=MAJOR")
                .with(user(TEST_USER_ID))
                .with(csrf())
                .header("Authorization", "test-okta-token")
                .contentType(MediaType.APPLICATION_JSON_VALUE))
        .andExpect(status().isNotFound())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON_VALUE));

    verify(versionService, times(1))
        .createVersion(eq("testMeasureId"), eq("MAJOR"), eq(TEST_USER_ID), eq("test-okta-token"));
  }

  @Test
  public void testCreateVersionReturnsBadVersionRequestException() throws Exception {
    doThrow(
            new BadVersionRequestException(
                "Measure", "testMeasureId", TEST_USER_ID, "Invalid version request."))
        .when(versionService)
        .createVersion(anyString(), anyString(), anyString(), anyString());

    mockMvc
        .perform(
            put("/measures/testMeasureId/version?versionType=NOTVALIDVERSIONTYPE")
                .with(user(TEST_USER_ID))
                .with(csrf())
                .header("Authorization", "test-okta-token")
                .contentType(MediaType.APPLICATION_JSON_VALUE))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON_VALUE));

    verify(versionService, times(1))
        .createVersion(
            eq("testMeasureId"),
            eq("NOTVALIDVERSIONTYPE"),
            eq(TEST_USER_ID),
            eq("test-okta-token"));
  }

  @Test
  public void testCheckValidVersionReturnsUnprocessableContentForInvalidCompositeMeasure()
      throws Exception {
    doThrow(
            new InvalidCompositeMeasureException(
                "testMeasureId",
                List.of(
                    "Two component measures must be selected",
                    "The measure type of the component measure(s) is invalid")))
        .when(versionService)
        .checkValidVersioning(anyString(), anyString(), anyString(), anyString());

    mockMvc
        .perform(
            get("/measures/testMeasureId/version?versionType=MAJOR")
                .with(user(TEST_USER_ID))
                .with(csrf())
                .header("Authorization", "test-okta-token"))
        .andExpect(status().isUnprocessableContent())
        .andExpect(
            jsonPath("$.message")
                .value(
                    "Composite measure with ID testMeasureId is invalid: "
                        + "Two component measures must be selected, "
                        + "The measure type of the component measure(s) is invalid"));
  }

  @Test
  public void testCreateVersionReturnsUnauthorizedException() throws Exception {
    doThrow(new UnauthorizedException("Measure", "testMeasureId", TEST_USER_ID))
        .when(versionService)
        .createVersion(anyString(), anyString(), anyString(), anyString());

    mockMvc
        .perform(
            put("/measures/testMeasureId/version?versionType=MAJOR")
                .with(user(TEST_USER_ID))
                .with(csrf())
                .header("Authorization", "test-okta-token")
                .contentType(MediaType.APPLICATION_JSON_VALUE))
        .andExpect(status().isForbidden())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON_VALUE));

    verify(versionService, times(1))
        .createVersion(eq("testMeasureId"), eq("MAJOR"), eq(TEST_USER_ID), eq("test-okta-token"));
  }

  @Test
  public void testCreateVersionReturnsCreatedVersion() throws Exception {
    Measure updatedMeasure = Measure.builder().id("testMeasureId").createdBy("testUser").build();
    Version updatedVersion = Version.builder().major(3).minor(0).revisionNumber(0).build();
    updatedMeasure.setVersion(updatedVersion);
    MeasureMetaData updatedMetaData = new MeasureMetaData();
    updatedMetaData.setDraft(false);
    updatedMeasure.setMeasureMetaData(updatedMetaData);
    when(versionService.createVersion(anyString(), anyString(), anyString(), anyString()))
        .thenReturn(updatedMeasure);

    mockMvc
        .perform(
            put("/measures/testMeasureId/version?versionType=MAJOR")
                .with(user(TEST_USER_ID))
                .with(csrf())
                .header("Authorization", "test-okta-token")
                .contentType(MediaType.APPLICATION_JSON_VALUE))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON_VALUE));

    verify(versionService, times(1))
        .createVersion(eq("testMeasureId"), eq("MAJOR"), eq(TEST_USER_ID), eq("test-okta-token"));
  }

  @Test
  public void testCreateDraftSuccessfully() throws Exception {
    Measure measure =
        Measure.builder().id("testMeasureId").createdBy("testUser").model("QI-Core v4.1.1").build();
    measure.setMeasureName("Test");
    when(versionService.createDraft(
            anyString(), anyString(), anyString(), anyString(), anyString()))
        .thenReturn(measure);

    mockMvc
        .perform(
            post("/measures/testMeasureId/draft")
                .content("{\"measureName\": \"Test\", \"model\":\"QI-Core v4.1.1\"}")
                .with(user(TEST_USER_ID))
                .with(csrf())
                .header("Authorization", TEST_ACCESS_TOKEN)
                .contentType(MediaType.APPLICATION_JSON_VALUE))
        .andExpect(status().isCreated())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON_VALUE));

    verify(versionService, times(1))
        .createDraft(
            eq("testMeasureId"),
            eq("Test"),
            eq("QI-Core v4.1.1"),
            eq(TEST_USER_ID),
            eq(TEST_ACCESS_TOKEN));
  }

  @Test
  public void testCreateDraftWhenMeasureNameEmpty() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                post("/measures/testMeasureId/draft")
                    .content("{\"measureName\": \"\", \"model\":\"QDM v5.6\"}")
                    .with(user(TEST_USER_ID))
                    .with(csrf())
                    .header("Authorization", TEST_ACCESS_TOKEN)
                    .contentType(MediaType.APPLICATION_JSON_VALUE))
            .andExpect(status().isBadRequest())
            .andReturn();
    verifyNoInteractions(versionService);
    assertThat(
        result.getResponse().getContentAsString(), containsString("Measure name is required."));
  }

  @Test
  public void testCreateDraftWhenMeasureNotDraftable() throws Exception {
    when(versionService.createDraft(
            anyString(), anyString(), anyString(), anyString(), anyString()))
        .thenThrow(
            new MeasureNotDraftableException("Test", "Only one draft is permitted per measure."));
    MvcResult result =
        mockMvc
            .perform(
                post("/measures/testMeasureId/draft")
                    .content("{\"measureName\": \"Test\", \"model\":\"QI-Core v4.1.1\"}")
                    .with(user(TEST_USER_ID))
                    .with(csrf())
                    .header("Authorization", TEST_ACCESS_TOKEN)
                    .contentType(MediaType.APPLICATION_JSON_VALUE))
            .andExpect(status().isBadRequest())
            .andReturn();
    assertThat(
        result.getResponse().getContentAsString(),
        containsString("Only one draft is permitted per measure."));
  }
}
