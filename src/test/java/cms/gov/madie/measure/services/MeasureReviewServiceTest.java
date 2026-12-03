package cms.gov.madie.measure.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import cms.gov.madie.measure.dto.MeasureListDTO;
import cms.gov.madie.measure.dto.MeasureSearchCriteria;
import cms.gov.madie.measure.exceptions.InvalidResourceStateException;
import cms.gov.madie.measure.exceptions.ResourceNotFoundException;
import cms.gov.madie.measure.repositories.MeasureReviewRepository;
import gov.cms.madie.models.common.ActionType;
import gov.cms.madie.models.common.Comment;
import gov.cms.madie.models.common.OwnershipType;
import gov.cms.madie.models.common.ReviewStatus;
import gov.cms.madie.models.measure.Measure;
import gov.cms.madie.models.measure.MeasureReview;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

@ExtendWith(MockitoExtension.class)
class MeasureReviewServiceTest {

  private static final String USERNAME = "test.user";

  @Mock private MeasureReviewRepository measureReviewRepository;

  @Mock private ActionLogService actionLogService;

  @Mock private MeasureService measureService;

  @Mock private UserNameService userNameService;
  @Mock private MongoTemplate mongoTemplate;

  @InjectMocks private MeasureReviewService measureReviewService;

  @Captor private ArgumentCaptor<MeasureReview> reviewCaptor;

  private MeasureReview review;

  @Test
  void reviewNoteReceiptsAreScopedToUserAndReadyEvent() {
    Instant stamp = Instant.parse("2026-12-02T00:00:00Z");
    review.setMarkedForReviewAt(stamp);
    when(measureReviewRepository.findByMeasureId("m1")).thenReturn(Optional.of(review));
    measureReviewService.markReviewNoteRead("m1", stamp, USERNAME);
    ArgumentCaptor<Query> query = ArgumentCaptor.forClass(Query.class);
    ArgumentCaptor<Update> update = ArgumentCaptor.forClass(Update.class);
    verify(mongoTemplate).upsert(query.capture(), update.capture(), eq("reviewNoteReadReceipts"));
    assertEquals(
        "measure:review-1:" + stamp.toEpochMilli() + ":" + USERNAME,
        query.getValue().getQueryObject().get("_id"));
    assertNotNull(
        ((Document) update.getValue().getUpdateObject().get("$setOnInsert")).get("readAt"));
    when(mongoTemplate.exists(any(Query.class), eq("reviewNoteReadReceipts")))
        .thenReturn(true, false);
    org.junit.jupiter.api.Assertions.assertTrue(
        measureReviewService.isReviewNoteRead("m1", stamp, USERNAME));
    assertFalse(measureReviewService.isReviewNoteRead("m1", stamp, "another-reader"));
    verify(measureReviewRepository, never()).save(any());
  }

  @Test
  void staleOrMissingReviewNoteCannotBeMarkedRead() {
    Instant stamp = Instant.parse("2026-12-02T00:00:00Z");
    when(measureReviewRepository.findByMeasureId("m1")).thenReturn(Optional.of(review));
    assertThrows(
        ResourceNotFoundException.class,
        () -> measureReviewService.markReviewNoteRead("m1", stamp, USERNAME));
    review.setMarkedForReviewAt(stamp.plusSeconds(1));
    assertThrows(
        ResourceNotFoundException.class,
        () -> measureReviewService.markReviewNoteRead("m1", stamp, USERNAME));
    verify(mongoTemplate, never()).upsert(any(Query.class), any(Update.class), anyString());
  }

  @Test
  void marksOnlyRequestedLiveEntriesReadWithoutReplacingTheReview() {
    when(measureReviewRepository.existsByMeasureId("m1")).thenReturn(true);
    String id = "507f1f77bcf86cd799439011";
    measureReviewService.markCommentsRead("m1", List.of(id, "reply"), USERNAME);

    ArgumentCaptor<Query> queries = ArgumentCaptor.forClass(Query.class);
    ArgumentCaptor<Update> updates = ArgumentCaptor.forClass(Update.class);
    verify(mongoTemplate, times(2))
        .updateFirst(queries.capture(), updates.capture(), eq(MeasureReview.class));
    assertEquals(new Document("measureId", "m1"), queries.getValue().getQueryObject());
    List<Update> writes = updates.getAllValues();
    assertEquals(
        Set.of("comments.$[entry].readBy"),
        ((Document) writes.get(0).getUpdateObject().get("$addToSet")).keySet());
    Comment.ReadStatus receipt =
        (Comment.ReadStatus)
            ((Document) writes.get(0).getUpdateObject().get("$addToSet"))
                .get("comments.$[entry].readBy");
    assertEquals(USERNAME, receipt.getHarpId());
    assertNotNull(receipt.getReadAt());
    Document expectedFilter =
        new Document("entry._id", new Document("$in", List.of(new ObjectId(id), "reply")))
            .append("entry.content", new Document("$ne", null))
            .append("entry.readBy.harpId", new Document("$ne", USERNAME));
    assertEquals(expectedFilter, writes.get(0).getArrayFilters().get(0).asDocument());
    assertEquals(expectedFilter, writes.get(1).getArrayFilters().get(1).asDocument());
    assertEquals(
        new Document("thread.replies", new Document("$type", 4)),
        writes.get(1).getArrayFilters().get(0).asDocument());
    verify(measureReviewRepository, never()).save(any());
    verify(actionLogService, never()).logAction(anyString(), any(), any(), anyString());
  }

  @Test
  void cannotMarkCommentsOnMissingReviewRead() {
    assertThrows(
        ResourceNotFoundException.class,
        () -> measureReviewService.markCommentsRead("missing", List.of("comment"), USERNAME));
    verify(mongoTemplate, never())
        .updateFirst(any(Query.class), any(Update.class), eq(MeasureReview.class));
  }

  @Test
  void ordinaryEditsCannotOverwriteStoredReadReceipts() {
    Comment.ReadStatus receipt =
        Comment.ReadStatus.builder().harpId("reader").readAt(Instant.now()).build();
    Comment reply =
        Comment.builder()
            .id("reply")
            .harpId(USERNAME)
            .content("reply")
            .readBy(Set.of(receipt))
            .build();
    Comment parent =
        Comment.builder()
            .id("parent")
            .harpId(USERNAME)
            .content("comment")
            .readBy(Set.of(receipt))
            .replies(List.of(reply))
            .build();
    review.setComments(List.of(parent));
    when(measureReviewRepository.findByMeasureId("m1")).thenReturn(Optional.of(review));
    when(measureReviewRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    MeasureReview payload =
        MeasureReview.builder()
            .comments(
                List.of(
                    parent.toBuilder()
                        .content("edit")
                        .readBy(Set.of())
                        .replies(
                            List.of(
                                reply.toBuilder().content("edit reply").readBy(Set.of()).build()))
                        .build()))
            .build();
    MeasureReview saved = measureReviewService.updateReview("m1", payload, USERNAME);
    assertEquals(Set.of(receipt), saved.getComments().get(0).getReadBy());
    assertEquals(Set.of(receipt), saved.getComments().get(0).getReplies().get(0).getReadBy());
  }

  @BeforeEach
  void setUp() {
    // Resolving display names is covered by ReviewDisplayNameServiceTest; here it
    // just has to hand the review back untouched.
    lenient()
        .when(userNameService.getUserDisplayName(any()))
        .thenAnswer(invocation -> invocation.getArgument(0));
    lenient()
        .when(userNameService.getCommentAuthorDisplayName(any()))
        .thenAnswer(invocation -> invocation.getArgument(0));
    lenient().when(userNameService.getUsersDisplayNames(anyList())).thenReturn(Map.of());

    review =
        MeasureReview.builder()
            .id("review-1")
            .measureId("m1")
            .measureSetId("set-1")
            .status(ReviewStatus.READY_FOR_REVIEW)
            .comments(List.of(Comment.builder().content("Looks good").build()))
            .build();
  }

  @Test
  void createReviewSucceedsWhenNoneExists() {
    MeasureReview persisted =
        MeasureReview.builder()
            .id("review-1")
            .measureId("m1")
            .measureSetId("set-1")
            .status(ReviewStatus.READY_FOR_REVIEW)
            .comments(List.of(Comment.builder().content("Looks good").build()))
            .build();
    when(measureReviewRepository.existsByMeasureId("m1")).thenReturn(false);
    when(measureReviewRepository.save(any(MeasureReview.class))).thenReturn(persisted);

    MeasureReview result = measureReviewService.createReview(review, USERNAME);

    assertEquals("review-1", result.getId());
    verify(measureReviewRepository).save(reviewCaptor.capture());
    assertNull(reviewCaptor.getValue().getId(), "id should be cleared before save");
    verify(actionLogService, times(1))
        .logAction("m1", Measure.class, ActionType.READY_FOR_REVIEW, USERNAME);
  }

  @Test
  void createReviewStampsReadyForReviewUser() {
    when(measureReviewRepository.existsByMeasureId("m1")).thenReturn(false);
    when(measureReviewRepository.save(any(MeasureReview.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));

    measureReviewService.createReview(review, USERNAME);

    verify(measureReviewRepository).save(reviewCaptor.capture());
    assertEquals(USERNAME, reviewCaptor.getValue().getMarkedForReviewBy());
    assertNotNull(reviewCaptor.getValue().getMarkedForReviewAt());
  }

  @Test
  void createReviewIgnoresClientSuppliedMarkedForReviewStamp() {
    Instant forged = Instant.parse("2000-01-01T00:00:00Z");
    review.setStatus(ReviewStatus.IN_PROGRESS);
    review.setMarkedForReviewBy("someone.else");
    review.setMarkedForReviewAt(forged);
    when(measureReviewRepository.existsByMeasureId("m1")).thenReturn(false);
    when(measureReviewRepository.save(any(MeasureReview.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));

    measureReviewService.createReview(review, USERNAME);

    verify(measureReviewRepository).save(reviewCaptor.capture());
    assertNull(reviewCaptor.getValue().getMarkedForReviewBy());
    assertNull(reviewCaptor.getValue().getMarkedForReviewAt());
  }

  @Test
  void updateReviewStampsReadyForReviewUserOnFirstTransition() {
    MeasureReview existing =
        MeasureReview.builder()
            .id("review-1")
            .measureId("m1")
            .status(ReviewStatus.NOT_READY_FOR_REVIEW)
            .build();
    MeasureReview update = MeasureReview.builder().status(ReviewStatus.READY_FOR_REVIEW).build();

    when(measureReviewRepository.findByMeasureId("m1")).thenReturn(Optional.of(existing));
    when(measureReviewRepository.save(any(MeasureReview.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));

    MeasureReview result = measureReviewService.updateReview("m1", update, USERNAME);

    assertEquals(USERNAME, result.getMarkedForReviewBy());
    assertNotNull(result.getMarkedForReviewAt());
  }

  @Test
  void updateReviewKeepsOriginalStampWhenMovingThroughReviewStatuses() {
    Instant originallyReadyAt = Instant.parse("2026-08-12T09:00:00Z");
    MeasureReview existing =
        MeasureReview.builder()
            .id("review-1")
            .measureId("m1")
            .status(ReviewStatus.READY_FOR_REVIEW)
            .markedForReviewBy("original.user")
            .markedForReviewAt(originallyReadyAt)
            .build();
    MeasureReview update = MeasureReview.builder().status(ReviewStatus.IN_PROGRESS).build();

    when(measureReviewRepository.findByMeasureId("m1")).thenReturn(Optional.of(existing));
    when(measureReviewRepository.save(any(MeasureReview.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));

    MeasureReview result = measureReviewService.updateReview("m1", update, USERNAME);

    assertEquals("original.user", result.getMarkedForReviewBy());
    assertEquals(originallyReadyAt, result.getMarkedForReviewAt());
  }

  @Test
  void updateReviewClearsStampWhenMarkedNotReadyForReview() {
    MeasureReview existing =
        MeasureReview.builder()
            .id("review-1")
            .measureId("m1")
            .status(ReviewStatus.READY_FOR_REVIEW)
            .markedForReviewBy("original.user")
            .markedForReviewAt(Instant.parse("2026-08-12T09:00:00Z"))
            .build();
    MeasureReview update =
        MeasureReview.builder().status(ReviewStatus.NOT_READY_FOR_REVIEW).build();

    when(measureReviewRepository.findByMeasureId("m1")).thenReturn(Optional.of(existing));
    when(measureReviewRepository.save(any(MeasureReview.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));

    MeasureReview result = measureReviewService.updateReview("m1", update, USERNAME);

    assertNull(result.getMarkedForReviewBy());
    assertNull(result.getMarkedForReviewAt());
  }

  @Test
  void updateReviewLeavesStampAloneOnCommentOnlyUpdate() {
    Instant originallyReadyAt = Instant.parse("2026-08-12T09:00:00Z");
    MeasureReview existing =
        MeasureReview.builder()
            .id("review-1")
            .measureId("m1")
            .status(ReviewStatus.READY_FOR_REVIEW)
            .markedForReviewBy("original.user")
            .markedForReviewAt(originallyReadyAt)
            .build();
    MeasureReview update =
        MeasureReview.builder()
            .comments(List.of(Comment.builder().content("just a comment").build()))
            .build();

    when(measureReviewRepository.findByMeasureId("m1")).thenReturn(Optional.of(existing));
    when(measureReviewRepository.save(any(MeasureReview.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));

    MeasureReview result = measureReviewService.updateReview("m1", update, USERNAME);

    assertEquals("original.user", result.getMarkedForReviewBy());
    assertEquals(originallyReadyAt, result.getMarkedForReviewAt());
  }

  @Test
  void createReviewSavesTheHarpIdButReturnsTheDisplayName() {
    List<String> markedForReviewByWhenSaved = new ArrayList<>();
    when(measureReviewRepository.existsByMeasureId("m1")).thenReturn(false);
    when(measureReviewRepository.save(any(MeasureReview.class)))
        .thenAnswer(
            invocation -> {
              MeasureReview toSave = invocation.getArgument(0);
              markedForReviewByWhenSaved.add(toSave.getMarkedForReviewBy());
              return toSave;
            });
    when(userNameService.getUserDisplayName(USERNAME)).thenReturn("Test User");

    MeasureReview result = measureReviewService.createReview(review, USERNAME);

    assertEquals(List.of(USERNAME), markedForReviewByWhenSaved);
    assertEquals("Test User", result.getMarkedForReviewBy());
  }

  @Test
  void updateReviewReturnsTheDisplayNameOfWhoMarkedItForReview() {
    MeasureReview existing =
        MeasureReview.builder()
            .id("review-1")
            .measureId("m1")
            .status(ReviewStatus.READY_FOR_REVIEW)
            .markedForReviewBy(USERNAME)
            .comments(List.of())
            .build();
    // a comment-only save sends back the display name it was given; it is not stored
    MeasureReview update =
        MeasureReview.builder()
            .status(ReviewStatus.READY_FOR_REVIEW)
            .markedForReviewBy("Test User")
            .comments(List.of(Comment.builder().content("new").build()))
            .build();
    List<String> markedForReviewByWhenSaved = new ArrayList<>();
    when(measureReviewRepository.findByMeasureId("m1")).thenReturn(Optional.of(existing));
    when(measureReviewRepository.save(any(MeasureReview.class)))
        .thenAnswer(
            invocation -> {
              MeasureReview toSave = invocation.getArgument(0);
              markedForReviewByWhenSaved.add(toSave.getMarkedForReviewBy());
              return toSave;
            });
    when(userNameService.getUserDisplayName(USERNAME)).thenReturn("Test User");

    MeasureReview result = measureReviewService.updateReview("m1", update, USERNAME);

    assertEquals(List.of(USERNAME), markedForReviewByWhenSaved);
    assertEquals("Test User", result.getMarkedForReviewBy());
  }

  @Test
  void createReviewThrowsWhenReviewAlreadyExists() {
    when(measureReviewRepository.existsByMeasureId("m1")).thenReturn(true);

    assertThrows(
        InvalidResourceStateException.class,
        () -> measureReviewService.createReview(review, USERNAME));

    verify(measureReviewRepository, never()).save(any(MeasureReview.class));
    verify(actionLogService, never())
        .logAction(anyString(), any(), any(ActionType.class), anyString());
  }

  @Test
  void updateReviewLogsWhenStatusChanges() {
    MeasureReview existing =
        MeasureReview.builder()
            .id("review-1")
            .measureId("m1")
            .measureSetId("set-1")
            .status(ReviewStatus.NOT_READY_FOR_REVIEW)
            .comments(List.of(Comment.builder().id("c1").harpId(USERNAME).content("old").build()))
            .build();

    MeasureReview update =
        MeasureReview.builder()
            .status(ReviewStatus.READY_FOR_REVIEW)
            .comments(List.of(Comment.builder().id("c1").content("updated").build()))
            .measureSetId("set-2")
            .build();

    when(measureReviewRepository.findByMeasureId("m1")).thenReturn(Optional.of(existing));
    when(measureReviewRepository.save(any(MeasureReview.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));

    MeasureReview result = measureReviewService.updateReview("m1", update, USERNAME);

    assertEquals("review-1", result.getId());
    assertEquals(ReviewStatus.READY_FOR_REVIEW, result.getStatus());
    assertEquals(1, result.getComments().size());
    assertEquals("updated", result.getComments().get(0).getContent());
    assertEquals("set-1", result.getMeasureSetId());
    verify(actionLogService, times(1))
        .logAction("m1", Measure.class, ActionType.READY_FOR_REVIEW, USERNAME);
  }

  @Test
  void updateReviewLogsNotReadyForReviewWhenToggledOff() {
    MeasureReview existing =
        MeasureReview.builder()
            .id("review-1")
            .measureId("m1")
            .measureSetId("set-1")
            .status(ReviewStatus.READY_FOR_REVIEW)
            .comments(List.of(Comment.builder().content("old").build()))
            .build();

    MeasureReview update =
        MeasureReview.builder()
            .status(ReviewStatus.NOT_READY_FOR_REVIEW)
            .comments(List.of(Comment.builder().content("needs work").build()))
            .build();

    when(measureReviewRepository.findByMeasureId("m1")).thenReturn(Optional.of(existing));
    when(measureReviewRepository.save(any(MeasureReview.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));

    measureReviewService.updateReview("m1", update, USERNAME);

    verify(actionLogService, times(1))
        .logAction("m1", Measure.class, ActionType.NOT_READY_FOR_REVIEW, USERNAME);
  }

  @Test
  void updateReviewLogsReviewInProgressWhenStatusIsInProgress() {
    MeasureReview existing =
        MeasureReview.builder()
            .id("review-1")
            .measureId("m1")
            .measureSetId("set-1")
            .status(ReviewStatus.READY_FOR_REVIEW)
            .build();

    MeasureReview update = MeasureReview.builder().status(ReviewStatus.IN_PROGRESS).build();

    when(measureReviewRepository.findByMeasureId("m1")).thenReturn(Optional.of(existing));
    when(measureReviewRepository.save(any(MeasureReview.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));

    measureReviewService.updateReview("m1", update, USERNAME);

    verify(actionLogService, times(1))
        .logAction("m1", Measure.class, ActionType.REVIEW_IN_PROGRESS, USERNAME);
  }

  @Test
  void updateReviewLogsReviewCompleteWhenStatusIsComplete() {
    MeasureReview existing =
        MeasureReview.builder()
            .id("review-1")
            .measureId("m1")
            .measureSetId("set-1")
            .status(ReviewStatus.IN_PROGRESS)
            .build();

    MeasureReview update = MeasureReview.builder().status(ReviewStatus.COMPLETE).build();

    when(measureReviewRepository.findByMeasureId("m1")).thenReturn(Optional.of(existing));
    when(measureReviewRepository.save(any(MeasureReview.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));

    measureReviewService.updateReview("m1", update, USERNAME);

    verify(actionLogService, times(1))
        .logAction("m1", Measure.class, ActionType.REVIEW_COMPLETE, USERNAME);
  }

  @Test
  void updateReviewPersistsReviewers() {
    MeasureReview existing =
        MeasureReview.builder()
            .id("review-1")
            .measureId("m1")
            .measureSetId("set-1")
            .status(ReviewStatus.READY_FOR_REVIEW)
            .reviewers(List.of("olduser"))
            .build();

    MeasureReview update =
        MeasureReview.builder()
            .status(ReviewStatus.READY_FOR_REVIEW)
            .reviewers(List.of("jtraeger", "zuser"))
            .build();

    when(measureReviewRepository.findByMeasureId("m1")).thenReturn(Optional.of(existing));
    when(measureReviewRepository.save(any(MeasureReview.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));

    MeasureReview result = measureReviewService.updateReview("m1", update, USERNAME);

    assertEquals(List.of("jtraeger", "zuser"), result.getReviewers());
    // A reviewer-only change must not add a history record.
    verify(actionLogService, never())
        .logAction(anyString(), any(), any(ActionType.class), anyString());
  }

  @Test
  void updateReviewKeepsExistingStatusWhenPayloadHasNoStatus() {
    MeasureReview existing =
        MeasureReview.builder()
            .id("review-1")
            .measureId("m1")
            .measureSetId("set-1")
            .status(ReviewStatus.COMPLETE)
            .build();

    // Reviewer-only edit: no status supplied.
    MeasureReview update = MeasureReview.builder().reviewers(List.of("jtraeger")).build();

    when(measureReviewRepository.findByMeasureId("m1")).thenReturn(Optional.of(existing));
    when(measureReviewRepository.save(any(MeasureReview.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));

    MeasureReview result = measureReviewService.updateReview("m1", update, USERNAME);

    assertEquals(ReviewStatus.COMPLETE, result.getStatus());
    verify(actionLogService, never())
        .logAction(anyString(), any(), any(ActionType.class), anyString());
  }

  @Test
  void createReviewPersistsReviewersAndLogsInProgress() {
    MeasureReview newReview =
        MeasureReview.builder()
            .measureId("m1")
            .measureSetId("set-1")
            .status(ReviewStatus.IN_PROGRESS)
            .reviewers(List.of("jtraeger"))
            .build();

    when(measureReviewRepository.existsByMeasureId("m1")).thenReturn(false);
    when(measureReviewRepository.save(any(MeasureReview.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));

    MeasureReview result = measureReviewService.createReview(newReview, USERNAME);

    assertEquals(List.of("jtraeger"), result.getReviewers());
    verify(actionLogService, times(1))
        .logAction("m1", Measure.class, ActionType.REVIEW_IN_PROGRESS, USERNAME);
  }

  @Test
  void updateReviewIgnoresMeasureSetIdFromPayload() {
    MeasureReview existing =
        MeasureReview.builder()
            .id("review-1")
            .measureId("m1")
            .measureSetId("set-1")
            .status(ReviewStatus.READY_FOR_REVIEW)
            .comments(List.of(Comment.builder().content("old").build()))
            .build();

    // Payload attempts to change measureSetId; it must be ignored.
    MeasureReview update =
        MeasureReview.builder()
            .status(ReviewStatus.READY_FOR_REVIEW)
            .comments(List.of(Comment.builder().content("updated").build()))
            .measureSetId("hacked-set")
            .build();

    when(measureReviewRepository.findByMeasureId("m1")).thenReturn(Optional.of(existing));
    when(measureReviewRepository.save(any(MeasureReview.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));

    MeasureReview result = measureReviewService.updateReview("m1", update, USERNAME);

    assertEquals("set-1", result.getMeasureSetId());
  }

  @Test
  void updateReviewDoesNotLogWhenStatusUnchanged() {
    MeasureReview existing =
        MeasureReview.builder()
            .id("review-1")
            .measureId("m1")
            .measureSetId("set-1")
            .status(ReviewStatus.READY_FOR_REVIEW)
            .comments(
                List.of(
                    Comment.builder()
                        .id("c1")
                        .harpId(USERNAME)
                        .content("original comment")
                        .build()))
            .build();

    // Same status, only the comment changes.
    MeasureReview update =
        MeasureReview.builder()
            .status(ReviewStatus.READY_FOR_REVIEW)
            .comments(List.of(Comment.builder().id("c1").content("updated comment").build()))
            .build();

    when(measureReviewRepository.findByMeasureId("m1")).thenReturn(Optional.of(existing));
    when(measureReviewRepository.save(any(MeasureReview.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));

    MeasureReview result = measureReviewService.updateReview("m1", update, USERNAME);

    assertEquals(1, result.getComments().size());
    assertEquals("updated comment", result.getComments().get(0).getContent());
    verify(actionLogService, never())
        .logAction(anyString(), any(), any(ActionType.class), anyString());
  }

  @Test
  void updateReviewThrowsWhenReviewNotFound() {
    when(measureReviewRepository.findByMeasureId("m1")).thenReturn(Optional.empty());

    assertThrows(
        ResourceNotFoundException.class,
        () -> measureReviewService.updateReview("m1", review, USERNAME));

    verify(measureReviewRepository, never()).save(any(MeasureReview.class));
    verify(actionLogService, never())
        .logAction(anyString(), any(), any(ActionType.class), anyString());
  }

  @Test
  void getReviewByMeasureIdSucceeds() {
    when(measureReviewRepository.findByMeasureId("m1")).thenReturn(Optional.of(review));

    MeasureReview result = measureReviewService.getReviewByMeasureId("m1");

    assertEquals("review-1", result.getId());
  }

  @Test
  void getReviewByMeasureIdThrowsWhenNotFound() {
    when(measureReviewRepository.findByMeasureId(anyString())).thenReturn(Optional.empty());

    assertThrows(
        ResourceNotFoundException.class, () -> measureReviewService.getReviewByMeasureId("m1"));
  }

  @Test
  void getReviewsByMeasureSetIdReturnsAllReviews() {
    MeasureReview other =
        MeasureReview.builder().id("review-2").measureId("m2").measureSetId("set-1").build();
    when(measureReviewRepository.findAllByMeasureSetId("set-1")).thenReturn(List.of(review, other));

    List<MeasureReview> results = measureReviewService.getReviewsByMeasureSetId("set-1");

    assertEquals(2, results.size());
    verify(measureReviewRepository, times(1)).findAllByMeasureSetId("set-1");
    verify(actionLogService, never())
        .logAction(anyString(), any(), any(ActionType.class), eq(USERNAME));
  }

  @Test
  void getMeasuresInReviewReturnsMeasuresFromMeasureService() {
    PageRequest pageRequest = PageRequest.of(0, 10);
    MeasureListDTO measureInReview =
        MeasureListDTO.builder().id("m1").measureName("Measure 1").reviewStatus("Ready").build();
    MeasureSearchCriteria searchCriteria =
        MeasureSearchCriteria.builder().searchField("Measure").build();
    when(measureService.getMeasuresInReview(
            searchCriteria, List.of(OwnershipType.ALL), pageRequest, USERNAME))
        .thenReturn(new PageImpl<>(List.of(measureInReview)));

    Page<MeasureListDTO> measures =
        measureReviewService.getMeasuresInReview(
            searchCriteria, List.of(OwnershipType.ALL), pageRequest, USERNAME);

    assertEquals(1, measures.getContent().size());
    assertEquals("m1", measures.getContent().get(0).getId());
    assertEquals("Ready", measures.getContent().get(0).getReviewStatus());
    verify(measureService, times(1))
        .getMeasuresInReview(searchCriteria, List.of(OwnershipType.ALL), pageRequest, USERNAME);
  }

  @Test
  void getMeasuresInReviewForTheAssignedScopeReturnsMeasuresFromMeasureService() {
    PageRequest pageRequest = PageRequest.of(0, 10);
    MeasureListDTO assigned = MeasureListDTO.builder().id("m1").reviewStatus("In Progress").build();
    MeasureSearchCriteria searchCriteria =
        MeasureSearchCriteria.builder().searchField("Measure").build();
    when(measureService.getMeasuresInReview(
            searchCriteria, List.of(OwnershipType.OWNED), pageRequest, USERNAME))
        .thenReturn(new PageImpl<>(List.of(assigned)));

    Page<MeasureListDTO> measures =
        measureReviewService.getMeasuresInReview(
            searchCriteria, List.of(OwnershipType.OWNED), pageRequest, USERNAME);

    assertEquals(1, measures.getContent().size());
    assertEquals("m1", measures.getContent().get(0).getId());
    verify(measureService, times(1))
        .getMeasuresInReview(searchCriteria, List.of(OwnershipType.OWNED), pageRequest, USERNAME);
  }

  @Test
  void createReviewAssignsIdsToCommentsWithoutOne() {
    review.setComments(
        List.of(
            Comment.builder().content("no id yet").build(),
            Comment.builder().id("c-existing").content("already has one").build()));
    when(measureReviewRepository.existsByMeasureId("m1")).thenReturn(false);
    when(measureReviewRepository.save(any(MeasureReview.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));

    MeasureReview result = measureReviewService.createReview(review, USERNAME);

    assertNotNull(
        result.getComments().get(0).getId(), "embedded comments need a service-assigned id");
    assertEquals("c-existing", result.getComments().get(1).getId());
  }

  @Test
  void updateReviewAssignsIdsOnlyToCommentsWithoutOne() {
    MeasureReview existing =
        MeasureReview.builder()
            .id("review-1")
            .measureId("m1")
            .comments(List.of(Comment.builder().id("c1").harpId(USERNAME).content("kept").build()))
            .status(ReviewStatus.READY_FOR_REVIEW)
            .build();
    MeasureReview update =
        MeasureReview.builder()
            .comments(
                List.of(
                    Comment.builder().id("c1").content("kept").build(),
                    Comment.builder().content("new").build()))
            .build();
    when(measureReviewRepository.findByMeasureId("m1")).thenReturn(Optional.of(existing));
    when(measureReviewRepository.save(any(MeasureReview.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));

    MeasureReview result = measureReviewService.updateReview("m1", update, USERNAME);

    assertEquals("c1", result.getComments().get(0).getId());
    assertNotNull(result.getComments().get(1).getId());
  }

  @Test
  void updateReviewLogsAddedEditedAndDeletedCommentsAgainstTheReview() {
    MeasureReview existing =
        MeasureReview.builder()
            .id("review-1")
            .measureId("m1")
            .status(ReviewStatus.READY_FOR_REVIEW)
            .comments(
                List.of(
                    Comment.builder().harpId(USERNAME).id("c1").content("old text").build(),
                    Comment.builder().harpId(USERNAME).id("c2").content("to be removed").build(),
                    Comment.builder().harpId(USERNAME).id("c3").content("untouched").build()))
            .build();
    MeasureReview update =
        MeasureReview.builder()
            .comments(
                List.of(
                    Comment.builder().harpId(USERNAME).id("c1").content("new text").build(),
                    Comment.builder().harpId(USERNAME).id("c3").content("untouched").build(),
                    Comment.builder().content("brand new").build()))
            .build();
    when(measureReviewRepository.findByMeasureId("m1")).thenReturn(Optional.of(existing));
    when(measureReviewRepository.save(any(MeasureReview.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));

    MeasureReview result = measureReviewService.updateReview("m1", update, USERNAME);

    String newCommentId = result.getComments().get(2).getId();
    assertNotNull(newCommentId);
    verify(actionLogService)
        .logAction(
            "m1",
            MeasureReview.class,
            ActionType.COMMENT_ADDED,
            USERNAME,
            "relatedCommentId: " + newCommentId);
    verify(actionLogService)
        .logAction(
            "m1", MeasureReview.class, ActionType.COMMENT_EDITED, USERNAME, "relatedCommentId: c1");
    verify(actionLogService)
        .logAction(
            "m1",
            MeasureReview.class,
            ActionType.COMMENT_DELETED,
            USERNAME,
            "relatedCommentId: c2");
    verify(actionLogService, never())
        .logAction(
            anyString(), any(), any(ActionType.class), anyString(), eq("relatedCommentId: c3"));
    verify(actionLogService, never())
        .logAction(anyString(), eq(Measure.class), any(ActionType.class), anyString());
  }

  @Test
  void updateReviewDoesNotLogCommentsThatDidNotChange() {
    MeasureReview existing =
        MeasureReview.builder()
            .id("review-1")
            .measureId("m1")
            .status(ReviewStatus.READY_FOR_REVIEW)
            .comments(List.of(Comment.builder().id("c1").content("same").build()))
            .build();
    MeasureReview update =
        MeasureReview.builder()
            .reviewers(List.of("someone"))
            .comments(List.of(Comment.builder().id("c1").content("same").build()))
            .build();
    when(measureReviewRepository.findByMeasureId("m1")).thenReturn(Optional.of(existing));
    when(measureReviewRepository.save(any(MeasureReview.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));

    measureReviewService.updateReview("m1", update, USERNAME);

    verify(actionLogService, never())
        .logAction(anyString(), eq(MeasureReview.class), any(ActionType.class), anyString(), any());
  }

  @Test
  void updateReviewKeepsStoredCommentsWhenNoneAreSent() {
    Comment stored = Comment.builder().id("c1").content("keep me").build();
    MeasureReview existing =
        MeasureReview.builder()
            .id("review-1")
            .measureId("m1")
            .status(ReviewStatus.READY_FOR_REVIEW)
            .comments(List.of(stored))
            .build();
    MeasureReview update =
        MeasureReview.builder().status(ReviewStatus.NOT_READY_FOR_REVIEW).build();
    when(measureReviewRepository.findByMeasureId("m1")).thenReturn(Optional.of(existing));
    when(measureReviewRepository.save(any(MeasureReview.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));

    MeasureReview saved = measureReviewService.updateReview("m1", update, USERNAME);

    assertEquals(List.of(stored), saved.getComments());
    verify(actionLogService, never())
        .logAction(
            anyString(),
            eq(MeasureReview.class),
            eq(ActionType.COMMENT_DELETED),
            anyString(),
            any());
  }

  @Test
  void createReviewLogsCommentsItIsCreatedWith() {
    review.setComments(List.of(Comment.builder().content("first").build()));
    when(measureReviewRepository.existsByMeasureId("m1")).thenReturn(false);
    when(measureReviewRepository.save(any(MeasureReview.class)))
        .thenAnswer(
            invocation -> {
              MeasureReview toSave = invocation.getArgument(0);
              toSave.setId("review-1");
              return toSave;
            });

    MeasureReview result = measureReviewService.createReview(review, USERNAME);

    verify(actionLogService)
        .logAction(
            "m1",
            MeasureReview.class,
            ActionType.COMMENT_ADDED,
            USERNAME,
            "relatedCommentId: " + result.getComments().get(0).getId());
  }

  @Test
  void updateReviewAssignsIdsToNewReplies() {
    MeasureReview existing =
        MeasureReview.builder()
            .id("review-1")
            .measureId("m1")
            .status(ReviewStatus.READY_FOR_REVIEW)
            .comments(
                List.of(
                    Comment.builder()
                        .harpId(USERNAME)
                        .id("c1")
                        .content("parent")
                        .replies(
                            List.of(
                                Comment.builder()
                                    .harpId(USERNAME)
                                    .id("r1")
                                    .content("kept")
                                    .build()))
                        .build()))
            .build();
    MeasureReview update =
        MeasureReview.builder()
            .comments(
                List.of(
                    Comment.builder()
                        .id("c1")
                        .content("parent")
                        .replies(
                            List.of(
                                Comment.builder().harpId(USERNAME).id("r1").content("kept").build(),
                                Comment.builder().content("new").build()))
                        .build()))
            .build();
    when(measureReviewRepository.findByMeasureId("m1")).thenReturn(Optional.of(existing));
    when(measureReviewRepository.save(any(MeasureReview.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));

    MeasureReview result = measureReviewService.updateReview("m1", update, USERNAME);

    List<Comment> replies = result.getComments().get(0).getReplies();
    assertEquals("r1", replies.get(0).getId());
    assertNotNull(replies.get(1).getId(), "a reply needs an id to be edited or deleted");
  }

  @Test
  void updateReviewLogsAddedEditedAndDeletedRepliesWithTheirParent() {
    MeasureReview existing =
        MeasureReview.builder()
            .id("review-1")
            .measureId("m1")
            .status(ReviewStatus.READY_FOR_REVIEW)
            .comments(
                List.of(
                    Comment.builder()
                        .id("c1")
                        .content("parent")
                        .replies(
                            List.of(
                                Comment.builder()
                                    .harpId(USERNAME)
                                    .id("r1")
                                    .content("old text")
                                    .build(),
                                Comment.builder()
                                    .harpId(USERNAME)
                                    .id("r2")
                                    .content("to be removed")
                                    .build(),
                                Comment.builder()
                                    .harpId(USERNAME)
                                    .id("r3")
                                    .content("untouched")
                                    .build()))
                        .build()))
            .build();
    MeasureReview update =
        MeasureReview.builder()
            .comments(
                List.of(
                    Comment.builder()
                        .id("c1")
                        .content("parent")
                        .replies(
                            List.of(
                                Comment.builder()
                                    .harpId(USERNAME)
                                    .id("r1")
                                    .content("new text")
                                    .build(),
                                Comment.builder()
                                    .harpId(USERNAME)
                                    .id("r3")
                                    .content("untouched")
                                    .build(),
                                Comment.builder().content("brand new").build()))
                        .build()))
            .build();
    when(measureReviewRepository.findByMeasureId("m1")).thenReturn(Optional.of(existing));
    when(measureReviewRepository.save(any(MeasureReview.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));

    MeasureReview result = measureReviewService.updateReview("m1", update, USERNAME);

    String newReplyId = result.getComments().get(0).getReplies().get(2).getId();
    verify(actionLogService)
        .logAction(
            "m1",
            MeasureReview.class,
            ActionType.COMMENT_ADDED,
            USERNAME,
            "relatedCommentId: " + newReplyId,
            "parentCommentId: c1");
    verify(actionLogService)
        .logAction(
            "m1",
            MeasureReview.class,
            ActionType.COMMENT_EDITED,
            USERNAME,
            "relatedCommentId: r1",
            "parentCommentId: c1");
    verify(actionLogService)
        .logAction(
            "m1",
            MeasureReview.class,
            ActionType.COMMENT_DELETED,
            USERNAME,
            "relatedCommentId: r2",
            "parentCommentId: c1");
    verify(actionLogService, never())
        .logAction(
            anyString(),
            any(),
            any(ActionType.class),
            anyString(),
            eq("relatedCommentId: r3"),
            anyString());
    // adding a reply is not an edit of the comment it replies to
    verify(actionLogService, never())
        .logAction(
            anyString(), any(), any(ActionType.class), anyString(), eq("relatedCommentId: c1"));
    verify(actionLogService, never())
        .logAction(anyString(), eq(Measure.class), any(ActionType.class), anyString());
  }

  @Test
  void updateReviewLogsOnlyTheCommentWhenACommentWithRepliesIsDeleted() {
    MeasureReview existing =
        MeasureReview.builder()
            .id("review-1")
            .measureId("m1")
            .status(ReviewStatus.READY_FOR_REVIEW)
            .comments(
                List.of(
                    Comment.builder()
                        .harpId(USERNAME)
                        .id("c1")
                        .content("parent")
                        .replies(
                            List.of(
                                Comment.builder()
                                    .harpId(USERNAME)
                                    .id("r1")
                                    .content("reply")
                                    .build()))
                        .build()))
            .build();
    MeasureReview update = MeasureReview.builder().comments(List.of()).build();
    when(measureReviewRepository.findByMeasureId("m1")).thenReturn(Optional.of(existing));
    when(measureReviewRepository.save(any(MeasureReview.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));

    MeasureReview saved = measureReviewService.updateReview("m1", update, USERNAME);

    Comment deleted = saved.getComments().get(0);
    assertEquals("c1", deleted.getId());
    assertNull(deleted.getContent());
    assertEquals(USERNAME, deleted.getAuthorName());
    assertEquals("reply", deleted.getReplies().get(0).getContent());

    verify(actionLogService)
        .logAction(
            "m1",
            MeasureReview.class,
            ActionType.COMMENT_DELETED,
            USERNAME,
            "relatedCommentId: c1");
    verify(actionLogService, times(1))
        .logAction(anyString(), any(), any(ActionType.class), anyString(), any());
  }

  @Test
  void updateReviewSoftDeletesCommentWithRepliesAndLogsDeletionNotEdit() {
    Comment reply = Comment.builder().id("r1").harpId("other.user").content("reply").build();
    Comment parent =
        Comment.builder()
            .id("c1")
            .harpId(USERNAME)
            .authorName("Original Name")
            .createdAt(Instant.parse("2026-08-12T09:00:00Z"))
            .content("original")
            .edited(true)
            .replies(List.of(reply))
            .build();
    MeasureReview existing = review;
    existing.setComments(List.of(parent));
    MeasureReview update =
        MeasureReview.builder()
            .comments(List.of(parent.toBuilder().content(null).edited(false).build()))
            .build();
    when(userNameService.getCommentAuthorDisplayName(USERNAME)).thenReturn("Current Name");
    when(measureReviewRepository.findByMeasureId("m1")).thenReturn(Optional.of(existing));
    when(measureReviewRepository.save(any(MeasureReview.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));

    MeasureReview saved = measureReviewService.updateReview("m1", update, USERNAME);

    Comment deleted = saved.getComments().get(0);
    assertEquals("c1", deleted.getId());
    assertEquals(USERNAME, deleted.getHarpId());
    assertEquals("Current Name", deleted.getAuthorName());
    assertEquals(parent.getCreatedAt(), deleted.getCreatedAt());
    assertNull(deleted.getContent());
    assertFalse(deleted.isEdited());
    assertEquals(List.of(reply), deleted.getReplies());
    verify(actionLogService)
        .logAction(
            "m1",
            MeasureReview.class,
            ActionType.COMMENT_DELETED,
            USERNAME,
            "relatedCommentId: c1");
    verify(actionLogService, never())
        .logAction(
            anyString(),
            eq(MeasureReview.class),
            eq(ActionType.COMMENT_EDITED),
            anyString(),
            any());
    verify(actionLogService, never())
        .logAction(anyString(), eq(Measure.class), any(ActionType.class), anyString());
  }

  @Test
  void updateReviewKeepsDeletedCommentAndRepliesWhenAStaleUpdateContainsOldText() {
    Comment reply = Comment.builder().id("r1").harpId(USERNAME).content("reply").build();
    Comment deleted =
        Comment.builder()
            .id("c1")
            .harpId(USERNAME)
            .authorName("Current Name")
            .content(null)
            .replies(List.of(reply))
            .build();
    MeasureReview existing = review;
    existing.setComments(List.of(deleted));
    MeasureReview staleUpdate =
        MeasureReview.builder()
            .comments(List.of(deleted.toBuilder().content("old text").build()))
            .build();
    when(measureReviewRepository.findByMeasureId("m1")).thenReturn(Optional.of(existing));
    when(measureReviewRepository.save(any(MeasureReview.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));

    MeasureReview saved = measureReviewService.updateReview("m1", staleUpdate, USERNAME);

    assertNull(saved.getComments().get(0).getContent());
    assertEquals("reply", saved.getComments().get(0).getReplies().get(0).getContent());
    verify(actionLogService, never())
        .logAction(anyString(), any(), any(ActionType.class), anyString(), any());
  }

  @Test
  void updateReviewAllowsRepliesToDeletedCommentAndKeepsPlaceholderAfterLastReplyIsRemoved() {
    Comment reply = Comment.builder().id("r1").harpId(USERNAME).content("existing reply").build();
    Comment deleted =
        Comment.builder()
            .id("c1")
            .harpId(USERNAME)
            .authorName("Current Name")
            .content(null)
            .replies(List.of(reply))
            .build();
    MeasureReview existing = review;
    existing.setComments(List.of(deleted));
    Comment newReply = Comment.builder().content("new reply").build();
    MeasureReview addReply =
        MeasureReview.builder()
            .comments(List.of(deleted.toBuilder().replies(List.of(reply, newReply)).build()))
            .build();
    when(measureReviewRepository.findByMeasureId("m1")).thenReturn(Optional.of(existing));
    when(measureReviewRepository.save(any(MeasureReview.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));

    MeasureReview withReply = measureReviewService.updateReview("m1", addReply, USERNAME);

    Comment savedParent = withReply.getComments().get(0);
    assertNull(savedParent.getContent());
    assertEquals("Current Name", savedParent.getAuthorName());
    assertNotNull(savedParent.getReplies().get(1).getId());
    verify(actionLogService)
        .logAction(
            "m1",
            MeasureReview.class,
            ActionType.COMMENT_ADDED,
            USERNAME,
            "relatedCommentId: " + savedParent.getReplies().get(1).getId(),
            "parentCommentId: c1");
    verify(actionLogService, never())
        .logAction(
            anyString(),
            eq(MeasureReview.class),
            any(ActionType.class),
            anyString(),
            eq("relatedCommentId: c1"));

    Comment newSavedReply = savedParent.getReplies().get(1);
    MeasureReview removeReply =
        MeasureReview.builder()
            .comments(List.of(savedParent.toBuilder().replies(List.of(reply)).build()))
            .build();
    MeasureReview withoutReply = measureReviewService.updateReview("m1", removeReply, USERNAME);

    assertEquals(1, withoutReply.getComments().size());
    assertNull(withoutReply.getComments().get(0).getContent());
    assertEquals(List.of(reply), withoutReply.getComments().get(0).getReplies());
    verify(actionLogService)
        .logAction(
            "m1",
            MeasureReview.class,
            ActionType.COMMENT_DELETED,
            USERNAME,
            "relatedCommentId: " + newSavedReply.getId(),
            "parentCommentId: c1");
    verify(actionLogService, never())
        .logAction(anyString(), eq(Measure.class), any(ActionType.class), anyString());
  }

  @Test
  void updateReviewKeepsAnotherUsersCommentLeftOutOfAnOutdatedUpdate() {
    Comment theirs = Comment.builder().id("c2").harpId("other.user").content("theirs").build();
    MeasureReview existing =
        MeasureReview.builder()
            .id("review-1")
            .measureId("m1")
            .status(ReviewStatus.READY_FOR_REVIEW)
            .comments(
                List.of(
                    Comment.builder().id("c1").harpId(USERNAME).content("mine").build(), theirs))
            .build();
    // built from a copy loaded before the other user commented
    MeasureReview update =
        MeasureReview.builder()
            .comments(
                List.of(
                    Comment.builder().id("c1").harpId(USERNAME).content("mine").build(),
                    Comment.builder().content("new").build()))
            .build();
    when(measureReviewRepository.findByMeasureId("m1")).thenReturn(Optional.of(existing));
    when(measureReviewRepository.save(any(MeasureReview.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));

    MeasureReview result = measureReviewService.updateReview("m1", update, USERNAME);

    assertEquals(
        List.of("mine", "theirs", "new"),
        result.getComments().stream().map(Comment::getContent).toList());
    verify(actionLogService, never())
        .logAction(
            anyString(),
            any(),
            eq(ActionType.COMMENT_DELETED),
            anyString(),
            eq("relatedCommentId: c2"));
  }

  @Test
  void updateReviewIgnoresChangesToAnotherUsersComment() {
    MeasureReview existing =
        MeasureReview.builder()
            .id("review-1")
            .measureId("m1")
            .status(ReviewStatus.READY_FOR_REVIEW)
            .comments(
                List.of(
                    Comment.builder().id("c2").harpId("other.user").content("original").build()))
            .build();
    MeasureReview update =
        MeasureReview.builder()
            .comments(
                List.of(Comment.builder().id("c2").harpId(USERNAME).content("changed").build()))
            .build();
    when(measureReviewRepository.findByMeasureId("m1")).thenReturn(Optional.of(existing));
    when(measureReviewRepository.save(any(MeasureReview.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));

    MeasureReview result = measureReviewService.updateReview("m1", update, USERNAME);

    Comment saved = result.getComments().get(0);
    assertEquals("original", saved.getContent());
    assertEquals("other.user", saved.getHarpId());
    verify(actionLogService, never())
        .logAction(anyString(), eq(MeasureReview.class), any(ActionType.class), anyString(), any());
  }

  @Test
  void updateReviewKeepsAnotherUsersReplyLeftOutOfAnOutdatedUpdate() {
    Comment theirReply =
        Comment.builder().id("r1").harpId("other.user").content("their reply").build();
    MeasureReview existing =
        MeasureReview.builder()
            .id("review-1")
            .measureId("m1")
            .status(ReviewStatus.READY_FOR_REVIEW)
            .comments(
                List.of(
                    Comment.builder()
                        .id("c1")
                        .harpId("other.user")
                        .content("parent")
                        .replies(List.of(theirReply))
                        .build()))
            .build();
    MeasureReview update =
        MeasureReview.builder()
            .comments(
                List.of(
                    Comment.builder()
                        .id("c1")
                        .harpId("other.user")
                        .content("parent")
                        .replies(List.of(Comment.builder().content("my reply").build()))
                        .build()))
            .build();
    when(measureReviewRepository.findByMeasureId("m1")).thenReturn(Optional.of(existing));
    when(measureReviewRepository.save(any(MeasureReview.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));

    MeasureReview result = measureReviewService.updateReview("m1", update, USERNAME);

    List<Comment> replies = result.getComments().get(0).getReplies();
    assertEquals(
        List.of("their reply", "my reply"), replies.stream().map(Comment::getContent).toList());
    assertEquals(USERNAME, replies.get(1).getHarpId());
  }

  @Test
  void updateReviewDropsACommentThatWasDeletedMeanwhile() {
    MeasureReview existing =
        MeasureReview.builder()
            .id("review-1")
            .measureId("m1")
            .status(ReviewStatus.READY_FOR_REVIEW)
            .comments(List.of())
            .build();
    MeasureReview update =
        MeasureReview.builder()
            .comments(
                List.of(Comment.builder().id("gone").harpId(USERNAME).content("deleted").build()))
            .build();
    when(measureReviewRepository.findByMeasureId("m1")).thenReturn(Optional.of(existing));
    when(measureReviewRepository.save(any(MeasureReview.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));

    MeasureReview result = measureReviewService.updateReview("m1", update, USERNAME);

    assertEquals(List.of(), result.getComments());
  }

  @Test
  void updateReviewStampsNewCommentsWithTheCallersHarpId() {
    MeasureReview existing =
        MeasureReview.builder()
            .id("review-1")
            .measureId("m1")
            .status(ReviewStatus.READY_FOR_REVIEW)
            .build();
    MeasureReview update =
        MeasureReview.builder()
            .comments(List.of(Comment.builder().harpId("someone.else").content("new").build()))
            .build();
    when(measureReviewRepository.findByMeasureId("m1")).thenReturn(Optional.of(existing));
    when(measureReviewRepository.save(any(MeasureReview.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));

    MeasureReview result = measureReviewService.updateReview("m1", update, USERNAME);

    assertEquals(USERNAME, result.getComments().get(0).getHarpId());
  }

  @Test
  void updateReviewLetsTheAuthorDeleteAnOlderCommentWithoutAHarpId() {
    MeasureReview existing =
        MeasureReview.builder()
            .id("review-1")
            .measureId("m1")
            .status(ReviewStatus.READY_FOR_REVIEW)
            .comments(
                List.of(
                    Comment.builder().id("c1").authorName(USERNAME).content("mine").build(),
                    Comment.builder().id("c2").authorName("Other User").content("theirs").build()))
            .build();
    MeasureReview update = MeasureReview.builder().comments(List.of()).build();
    when(measureReviewRepository.findByMeasureId("m1")).thenReturn(Optional.of(existing));
    when(measureReviewRepository.save(any(MeasureReview.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));

    MeasureReview result = measureReviewService.updateReview("m1", update, USERNAME);

    assertEquals(List.of("c2"), result.getComments().stream().map(Comment::getId).toList());
  }
}
