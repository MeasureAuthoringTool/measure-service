package cms.gov.madie.measure.services;

import cms.gov.madie.measure.repositories.MeasureActionLogRepository;
import cms.gov.madie.measure.repositories.MeasureSetActionLogRepository;
import cms.gov.madie.measure.repositories.TestCaseActionLogRepository;
import cms.gov.madie.measure.utils.ActionLogCollectionType;
import gov.cms.madie.models.common.Action;
import gov.cms.madie.models.common.ActionType;
import gov.cms.madie.models.measure.Measure;
import gov.cms.madie.models.measure.MeasureSet;
import gov.cms.madie.models.measure.TestCase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;

import java.time.Instant;

import static org.hamcrest.CoreMatchers.allOf;
import static org.hamcrest.CoreMatchers.containsString;
import static org.hamcrest.CoreMatchers.equalTo;
import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.CoreMatchers.notNullValue;
import static org.hamcrest.CoreMatchers.nullValue;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.lessThanOrEqualTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ActionLogServiceTest {

  @Mock MeasureActionLogRepository measureActionLogRepository;
  @Mock MeasureSetActionLogRepository measureSetActionLogRepository;
  @Mock TestCaseActionLogRepository testCaseActionLogRepository;
  @InjectMocks ActionLogService actionLogService;

  @Captor private ArgumentCaptor<Action> actionArgumentCaptor;
  @Captor private ArgumentCaptor<String> stringArgumentCaptor;
  @Captor private ArgumentCaptor<String> collectionArgumentCaptor;

  @Test
  void recordsCreatedActionWithTestCaseAndMeasureIds() {
    // given
    when(testCaseActionLogRepository.pushEvent(eq("measure"), eq("case"), any(Action.class)))
        .thenReturn(true);
    Instant before = Instant.now();

    // when
    boolean recorded =
        actionLogService.logTestCaseAction("case", ActionType.CREATED, "harp", "measure");
    Instant after = Instant.now();

    // then
    assertThat(recorded, is(true));
    verify(testCaseActionLogRepository)
        .pushEvent(eq("measure"), eq("case"), actionArgumentCaptor.capture());
    Action action = actionArgumentCaptor.getValue();
    assertThat(action.getActionType(), is(equalTo(ActionType.CREATED)));
    assertThat(action.getPerformedBy(), is(equalTo("harp")));
    assertThat(action.getAdditionalActionMessage(), is(nullValue()));
    assertThat(action.getPerformedAt(), is(greaterThanOrEqualTo(before)));
    assertThat(action.getPerformedAt(), is(lessThanOrEqualTo(after)));
  }

  @Test
  @ExtendWith(OutputCaptureExtension.class)
  void reportsTestCaseActionWhenRepositoryDoesNotRecordIt(CapturedOutput output) {
    // given
    when(testCaseActionLogRepository.pushEvent(eq("measure"), eq("case"), any(Action.class)))
        .thenReturn(false);

    // when
    boolean recorded =
        actionLogService.logTestCaseAction("case", ActionType.UPDATED, "harp", "measure");

    // then
    assertThat(recorded, is(false));
    assertThat(
        output.getAll(),
        allOf(containsString("UPDATED"), containsString("case"), containsString("measure")));
  }

  @Test
  @ExtendWith(OutputCaptureExtension.class)
  void reportsTestCaseActionWhenRepositoryWriteFails(CapturedOutput output) {
    // given
    when(testCaseActionLogRepository.pushEvent(eq("measure"), eq("case"), any(Action.class)))
        .thenThrow(new DataAccessResourceFailureException("MongoDB unavailable"));

    // when
    boolean recorded =
        actionLogService.logTestCaseAction("case", ActionType.UPDATED, "harp", "measure");

    // then
    assertThat(recorded, is(false));
    assertThat(
        output.getAll(),
        allOf(
            containsString("UPDATED"),
            containsString("case"),
            containsString("measure"),
            containsString("MongoDB unavailable")));
  }

  @Test
  void recordsTestCaseActionWithAdditionalActionMessage() {
    // given
    when(testCaseActionLogRepository.pushEvent(eq("measure"), eq("case"), any(Action.class)))
        .thenReturn(true);

    // when
    boolean recorded =
        actionLogService.logTestCaseAction(
            "case",
            ActionType.CREATED,
            "harp",
            "measure",
            "Test Case created on versioned measure");

    // then
    assertThat(recorded, is(true));
    verify(testCaseActionLogRepository)
        .pushEvent(eq("measure"), eq("case"), actionArgumentCaptor.capture());
    assertThat(
        actionArgumentCaptor.getValue().getAdditionalActionMessage(),
        is(equalTo("Test Case created on versioned measure")));
  }

  @Test
  void joinsTestCaseActionMessagesSkippingNullAndBlankValues() {
    // given
    when(testCaseActionLogRepository.pushEvent(eq("measure"), eq("case"), any(Action.class)))
        .thenReturn(true);

    // when
    actionLogService.logTestCaseAction(
        "case", ActionType.CREATED, "harp", "measure", "first", null, " ", "second");

    // then
    verify(testCaseActionLogRepository)
        .pushEvent(eq("measure"), eq("case"), actionArgumentCaptor.capture());
    assertThat(
        actionArgumentCaptor.getValue().getAdditionalActionMessage(), is(equalTo("first, second")));
  }

  @Test
  void recordsTestCaseActionWithoutMessageWhenMessagesAreNull() {
    // given
    when(testCaseActionLogRepository.pushEvent(eq("measure"), eq("case"), any(Action.class)))
        .thenReturn(true);

    // when
    boolean recorded =
        actionLogService.logTestCaseAction(
            "case", ActionType.CREATED, "harp", "measure", (String[]) null);

    // then
    assertThat(recorded, is(true));
    verify(testCaseActionLogRepository)
        .pushEvent(eq("measure"), eq("case"), actionArgumentCaptor.capture());
    assertThat(actionArgumentCaptor.getValue().getAdditionalActionMessage(), is(nullValue()));
  }

  @Test
  void testLogActionReturnsTrue() {
    when(measureActionLogRepository.pushEvent(anyString(), any(Action.class), anyString()))
        .thenReturn(true);
    boolean output =
        actionLogService.logAction("TARGET_ID", TestCase.class, ActionType.CREATED, "firstUser");
    assertThat(output, is(true));
    verify(measureActionLogRepository, times(1))
        .pushEvent(
            stringArgumentCaptor.capture(),
            actionArgumentCaptor.capture(),
            collectionArgumentCaptor.capture());
    assertThat(stringArgumentCaptor.getValue(), is(equalTo("TARGET_ID")));
    Action value = actionArgumentCaptor.getValue();
    assertThat(value, is(notNullValue()));
    assertThat(value.getActionType(), is(equalTo(ActionType.CREATED)));
    assertThat(value.getPerformedBy(), is(equalTo("firstUser")));
    assertThat(
        collectionArgumentCaptor.getValue(),
        is(equalTo(ActionLogCollectionType.TESTCASE.getCollectionName())));
  }

  @Test
  void testLogActionReturnsFalse() {
    when(measureActionLogRepository.pushEvent(anyString(), any(Action.class), anyString()))
        .thenReturn(false);
    boolean output =
        actionLogService.logAction(
            "TARGET_ID", Measure.class, ActionType.VERSIONED_MAJOR, "secondUser");
    assertThat(output, is(false));
    verify(measureActionLogRepository, times(1))
        .pushEvent(
            stringArgumentCaptor.capture(),
            actionArgumentCaptor.capture(),
            collectionArgumentCaptor.capture());
    assertThat(stringArgumentCaptor.getValue(), is(equalTo("TARGET_ID")));
    Action value = actionArgumentCaptor.getValue();
    assertThat(value, is(notNullValue()));
    assertThat(value.getActionType(), is(equalTo(ActionType.VERSIONED_MAJOR)));
    assertThat(value.getPerformedBy(), is(equalTo("secondUser")));
    assertThat(
        collectionArgumentCaptor.getValue(),
        is(equalTo(ActionLogCollectionType.MEASURE.getCollectionName())));
  }

  @Test
  void testLogMeasureSetActionReturnsTrue() {
    when(measureSetActionLogRepository.pushEvent(anyString(), any(Action.class), anyString()))
        .thenReturn(true);
    boolean output =
        actionLogService.logMeasureSetAction(
            "TARGET_ID", MeasureSet.class, ActionType.CREATED, "firstUser");
    assertThat(output, is(true));
    verify(measureSetActionLogRepository, times(1))
        .pushEvent(
            stringArgumentCaptor.capture(),
            actionArgumentCaptor.capture(),
            collectionArgumentCaptor.capture());
    assertThat(stringArgumentCaptor.getValue(), is(equalTo("TARGET_ID")));
    Action value = actionArgumentCaptor.getValue();
    assertThat(value, is(notNullValue()));
    assertThat(value.getActionType(), is(equalTo(ActionType.CREATED)));
    assertThat(value.getPerformedBy(), is(equalTo("firstUser")));
    assertThat(
        collectionArgumentCaptor.getValue(),
        is(equalTo(ActionLogCollectionType.MEASURESET.getCollectionName())));
  }

  @Test
  void testLogMeasureSetActionReturnsFalse() {
    when(measureSetActionLogRepository.pushEvent(anyString(), any(Action.class), anyString()))
        .thenReturn(false);
    boolean output =
        actionLogService.logMeasureSetAction(
            "TARGET_ID", MeasureSet.class, ActionType.ASSOCIATED, "secondUser");
    assertThat(output, is(false));
    verify(measureSetActionLogRepository, times(1))
        .pushEvent(
            stringArgumentCaptor.capture(),
            actionArgumentCaptor.capture(),
            collectionArgumentCaptor.capture());
    assertThat(stringArgumentCaptor.getValue(), is(equalTo("TARGET_ID")));
    Action value = actionArgumentCaptor.getValue();
    assertThat(value, is(notNullValue()));
    assertThat(value.getActionType(), is(equalTo(ActionType.ASSOCIATED)));
    assertThat(value.getPerformedBy(), is(equalTo("secondUser")));
    assertThat(
        collectionArgumentCaptor.getValue(),
        is(equalTo(ActionLogCollectionType.MEASURESET.getCollectionName())));
  }
}
