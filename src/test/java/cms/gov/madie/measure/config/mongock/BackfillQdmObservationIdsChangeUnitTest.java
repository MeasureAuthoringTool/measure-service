package cms.gov.madie.measure.config.mongock;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.mongodb.client.result.UpdateResult;
import com.mongodb.client.MongoClients;
import gov.cms.madie.models.measure.Measure;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.mock.env.MockEnvironment;

@ExtendWith(MockitoExtension.class)
class BackfillQdmObservationIdsChangeUnitTest {
  @Mock MongoTemplate template;
  @TempDir Path reports;
  private MockEnvironment environment;
  private final BackfillQdmObservationIdsChangeUnit migration =
      new BackfillQdmObservationIdsChangeUnit();
  private Document measure;
  private Document group;
  private Document testGroup;

  @BeforeEach
  void setup() {
    environment =
        new MockEnvironment()
            .withProperty(BackfillQdmObservationIdsChangeUnit.REPORT_DIRECTORY, reports.toString());
    ObjectId groupId = new ObjectId();
    group =
        new Document("_id", groupId)
            .append(
                "populations",
                List.of(
                    new Document("_id", "den").append("name", "DENOMINATOR"),
                    new Document("_id", "num").append("name", "NUMERATOR")))
            .append(
                "measureObservations",
                List.of(
                    new Document("criteriaReference", "den"),
                    new Document("criteriaReference", "num")));
    testGroup =
        new Document("groupId", groupId.toHexString())
            .append(
                "populationValues",
                List.of(
                    new Document("name", "DENOMINATOR_OBSERVATION")
                        .append("expected", 4)
                        .append("actual", 3),
                    new Document("_id", "existing").append("name", "NUMERATOR_OBSERVATION")));
    measure =
        new Document("_id", new ObjectId())
            .append("model", "QDM v5.6")
            .append("scoring", "Ratio")
            .append("groups", List.of(new Document("_id", "other"), group))
            .append(
                "testCases",
                List.of(
                    new Document("_id", new ObjectId())
                        .append("json", "untouched")
                        .append("groupPopulations", List.of(testGroup))));
    lenient().when(template.getCollectionName(Measure.class)).thenReturn("measure");
  }

  @Test
  void reportsActualBeforeAndAfterCountsWithEscapedMeasureNames() throws IOException {
    measure.put("measureName", "Measure, \"quoted\"\nname");
    Document unresolved = Document.parse(measure.toJson());
    unresolved.put("_id", new ObjectId());
    unresolved.put("measureName", "=Unresolved");
    unresolved.put("groups", List.of());
    Document fixed = Document.parse(measure.toJson());
    List<Document> fixedValues =
        fixed
            .getList("testCases", Document.class)
            .get(0)
            .getList("groupPopulations", Document.class)
            .get(0)
            .getList("populationValues", Document.class);
    fixedValues.get(0).put("_id", "new-id");
    fixedValues.get(0).put("criteriaReference", "den");
    fixedValues.get(1).put("criteriaReference", "num");
    Document unaffected = new Document("_id", new ObjectId()).append("testCases", List.of());
    when(template.stream(any(Query.class), eq(Document.class), eq("measure")))
        .thenReturn(
            Stream.of(measure, unresolved, unaffected),
            Stream.of(measure, unresolved, unaffected),
            Stream.of(fixed, unresolved, unaffected));
    when(template.updateFirst(any(Query.class), any(Update.class), eq("measure")))
        .thenAnswer(
            invocation -> {
              String before =
                  Files.readString(
                      reports.resolve(BackfillQdmObservationIdsChangeUnit.BEFORE_REPORT));
              assertTrue(before.contains("\"affectedMeasures\",\"2\""));
              assertFalse(
                  Files.exists(reports.resolve(BackfillQdmObservationIdsChangeUnit.AFTER_REPORT)));
              return UpdateResult.acknowledged(1, 1L, null);
            });
    migration.execute(template, environment);
    String before =
        Files.readString(reports.resolve(BackfillQdmObservationIdsChangeUnit.BEFORE_REPORT));
    assertTrue(before.startsWith("\"measureName\",\"measureId\"\r\n"));
    assertTrue(before.contains("\"Measure, \"\"quoted\"\"\nname\",\"" + measure.get("_id") + "\""));
    assertTrue(before.contains("\"'=Unresolved\",\"" + unresolved.get("_id") + "\""));
    assertTrue(before.contains("\"scannedMeasures\",\"3\""));
    assertTrue(before.contains("\"affectedTestCases\",\"2\""));
    assertTrue(before.contains("\"affectedObservations\",\"4\""));
    assertTrue(before.contains("\"observationsMissingId\",\"2\""));
    assertTrue(before.contains("\"observationsMissingCriteriaReference\",\"4\""));
    String after =
        Files.readString(reports.resolve(BackfillQdmObservationIdsChangeUnit.AFTER_REPORT));
    assertFalse(after.contains(measure.get("_id").toString()));
    assertTrue(after.contains(unresolved.get("_id").toString()));
    assertTrue(after.contains("\"affectedMeasures\",\"1\""));
    assertTrue(after.contains("\"affectedTestCases\",\"1\""));
    assertTrue(after.contains("\"affectedObservations\",\"2\""));
  }

  @Test
  void reportFailurePreventsAnyDatabaseWrites() throws IOException {
    Path file = Files.createFile(reports.resolve("not-a-directory"));
    environment.setProperty(BackfillQdmObservationIdsChangeUnit.REPORT_DIRECTORY, file.toString());
    assertThrows(UncheckedIOException.class, () -> migration.execute(template, environment));
    verify(template, never()).stream(any(Query.class), eq(Document.class), anyString());
    verify(template, never()).insert(any(Document.class), anyString());
    verify(template, never()).updateFirst(any(Query.class), any(Update.class), anyString());
  }

  private Document executeAndGetChanges() {
    when(template.stream(any(Query.class), eq(Document.class), eq("measure")))
        .thenAnswer(invocation -> Stream.of(measure));
    when(template.updateFirst(any(Query.class), any(Update.class), eq("measure")))
        .thenReturn(UpdateResult.acknowledged(1, 1L, null));
    migration.execute(template, environment);
    ArgumentCaptor<Update> update = ArgumentCaptor.forClass(Update.class);
    verify(template).updateFirst(any(Query.class), update.capture(), eq("measure"));
    return update.getValue().getUpdateObject().get("$set", Document.class);
  }

  @Test
  void mapsByGroupIdPreservesExistingIdsAndBacksUpBeforeWriting() {
    Document changes = executeAndGetChanges();
    String prefix = "testCases.0.groupPopulations.0.populationValues.";
    assertTrue(String.valueOf(changes.get(prefix + "0._id")).startsWith("denominatorObservation"));
    assertEquals("den", changes.get(prefix + "0.criteriaReference"));
    assertEquals("num", changes.get(prefix + "1.criteriaReference"));
    assertFalse(changes.containsKey(prefix + "1._id"));
    assertEquals(3, changes.size());
    ArgumentCaptor<Document> backup = ArgumentCaptor.forClass(Document.class);
    var order = inOrder(template);
    order
        .verify(template)
        .insert(backup.capture(), eq(BackfillQdmObservationIdsChangeUnit.BACKUPS));
    order.verify(template).updateFirst(any(Query.class), any(Update.class), eq("measure"));
    assertTrue(backup.getValue().containsKey("changes"));
    assertFalse(backup.getValue().containsKey("before"));
    assertFalse(backup.getValue().containsKey("after"));
    List<Document> backupChanges = backup.getValue().getList("changes", Document.class);
    assertEquals(3, backupChanges.size());
    Document value = testGroup.getList("populationValues", Document.class).get(0);
    assertFalse(value.containsKey("_id"));
    assertEquals(4, value.get("expected"));
    ArgumentCaptor<Query> guard = ArgumentCaptor.forClass(Query.class);
    verify(template).updateFirst(guard.capture(), any(Update.class), eq("measure"));
    assertEquals(measure.get("testCases"), guard.getValue().getQueryObject().get("testCases"));
  }

  @Test
  void mapsCvAndStratificationObservations() throws IOException {
    measure.put("scoring", "Continuous Variable");
    group.put(
        "populations", List.of(new Document("_id", "mp").append("name", "MEASURE_POPULATION")));
    group.put("measureObservations", List.of(new Document("criteriaReference", "mp")));
    Document observation =
        new Document("_id", "keep").append("name", "MEASURE_POPULATION_OBSERVATION");
    testGroup.put("populationValues", List.of(observation));
    testGroup.put(
        "stratificationValues",
        List.of(
            new Document(
                "populationValues",
                List.of(
                    new Document("name", "MEASURE_POPULATION_OBSERVATION")
                        .append("criteriaReference", "mp")))));
    Document changes = executeAndGetChanges();
    assertEquals(
        "mp", changes.get("testCases.0.groupPopulations.0.populationValues.0.criteriaReference"));
    assertNotNull(
        changes.get(
            "testCases.0.groupPopulations.0.stratificationValues.0.populationValues.0._id"));
    assertEquals(
        "keep",
        changes.get(
            "testCases.0.groupPopulations.0.stratificationValues.0.populationValues.0._id"));
    assertEquals(2, changes.size());
    String before =
        Files.readString(reports.resolve(BackfillQdmObservationIdsChangeUnit.BEFORE_REPORT));
    assertTrue(before.contains("\"affectedObservations\",\"2\""));
    assertTrue(before.contains("\"observationsMissingId\",\"1\""));
    assertTrue(before.contains("\"observationsMissingCriteriaReference\",\"1\""));
  }

  @Test
  void generatesCvParentIdAndReusesItForStratum() {
    measure.put("scoring", "Continuous Variable");
    group.put("scoring", "Continuous Variable");
    group.put(
        "populations", List.of(new Document("_id", "mp").append("name", "MEASURE_POPULATION")));
    group.put("measureObservations", List.of(new Document("criteriaReference", "mp")));
    testGroup.put(
        "populationValues", List.of(new Document("name", "MEASURE_POPULATION_OBSERVATION")));
    testGroup.put(
        "stratificationValues",
        List.of(
            new Document(
                "populationValues",
                List.of(new Document("name", "MEASURE_POPULATION_OBSERVATION")))));

    Document changes = executeAndGetChanges();
    String parent = "testCases.0.groupPopulations.0.populationValues.0";
    String stratum = "testCases.0.groupPopulations.0.stratificationValues.0.populationValues.0";
    assertTrue(((String) changes.get(parent + "._id")).startsWith("measurePopulationObservation"));
    assertEquals(changes.get(parent + "._id"), changes.get(stratum + "._id"));
    assertEquals("mp", changes.get(stratum + ".criteriaReference"));
  }

  @Test
  void leavesStratumUnchangedWhenParentObservationIsAmbiguous() {
    testGroup.put(
        "populationValues",
        List.of(
            new Document("_id", "one")
                .append("name", "DENOMINATOR_OBSERVATION")
                .append("criteriaReference", "den"),
            new Document("_id", "two")
                .append("name", "DENOMINATOR_OBSERVATION")
                .append("criteriaReference", "den")));
    testGroup.put(
        "stratificationValues",
        List.of(
            new Document(
                "populationValues", List.of(new Document("name", "DENOMINATOR_OBSERVATION")))));
    when(template.stream(any(Query.class), eq(Document.class), eq("measure")))
        .thenAnswer(invocation -> Stream.of(measure));

    migration.execute(template, environment);

    verify(template, never()).insert(any(Document.class), anyString());
    verify(template, never()).updateFirst(any(Query.class), any(Update.class), anyString());
  }

  @Test
  void skipsMappingsWithMismatchedScoringOrDuplicateGroups() {
    group.put("scoring", "Continuous Variable");
    when(template.stream(any(Query.class), eq(Document.class), eq("measure")))
        .thenAnswer(invocation -> Stream.of(measure));
    migration.execute(template, environment);
    group.remove("scoring");
    measure.put("groups", List.of(group, new Document(group)));
    migration.execute(template, environment);
    verify(template, never()).insert(any(Document.class), anyString());
    verify(template, never()).updateFirst(any(Query.class), any(Update.class), anyString());
  }

  @Test
  void reportsAndSkipsMissingOrUnrecognizedEmbeddedValues() throws IOException {
    Document emptyMeasure = new Document("_id", new ObjectId());
    measure.put(
        "testCases",
        List.of(
            "invalid",
            new Document("groupPopulations", List.of("invalid", new Document())),
            new Document(
                "groupPopulations",
                List.of(
                    new Document("groupId", group.get("_id"))
                        .append(
                            "populationValues", List.of("invalid", new Document("name", "other")))
                        .append("stratificationValues", List.of(new Document()))))));
    when(template.stream(any(Query.class), eq(Document.class), eq("measure")))
        .thenAnswer(invocation -> Stream.of(emptyMeasure, measure));

    migration.execute(template, environment);

    String before =
        Files.readString(reports.resolve(BackfillQdmObservationIdsChangeUnit.BEFORE_REPORT));
    assertTrue(before.contains("\"scannedMeasures\",\"2\""));
    assertTrue(before.contains("\"affectedObservations\",\"0\""));
    verify(template, never()).updateFirst(any(Query.class), any(Update.class), anyString());
  }

  @Test
  void rejectsInvalidStratificationArrayWithoutWriting() {
    testGroup.put("stratificationValues", List.of("invalid"));
    when(template.stream(any(Query.class), eq(Document.class), eq("measure")))
        .thenAnswer(invocation -> Stream.of(measure));
    assertThrows(IllegalStateException.class, () -> migration.execute(template, environment));
    verify(template, never()).insert(any(Document.class), anyString());
    verify(template, never()).updateFirst(any(Query.class), any(Update.class), anyString());
  }

  @Test
  void skipsAmbiguousMappingsAndAlreadyCompleteObservations() {
    group.put(
        "measureObservations",
        List.of(
            new Document("criteriaReference", "den"), new Document("criteriaReference", "den")));
    when(template.stream(any(Query.class), eq(Document.class), eq("measure")))
        .thenAnswer(invocation -> Stream.of(measure));
    migration.execute(template, environment);
    verify(template, never()).insert(any(Document.class), anyString());
    verify(template, never()).updateFirst(any(Query.class), any(Update.class), anyString());
    testGroup.put(
        "populationValues",
        List.of(
            new Document("_id", "keep")
                .append("name", "DENOMINATOR_OBSERVATION")
                .append("criteriaReference", "den")));
    when(template.stream(any(Query.class), eq(Document.class), eq("measure")))
        .thenAnswer(invocation -> Stream.of(measure));
    migration.execute(template, environment);
    verify(template, never()).updateFirst(any(Query.class), any(Update.class), anyString());
  }

  @Test
  void failsOnConcurrentChangesRatherThanMarkingMigrationSuccessful() {
    when(template.stream(any(Query.class), eq(Document.class), eq("measure")))
        .thenAnswer(invocation -> Stream.of(measure));
    when(template.updateFirst(any(Query.class), any(Update.class), eq("measure")))
        .thenReturn(UpdateResult.acknowledged(0, 0L, null));
    assertThrows(IllegalStateException.class, () -> migration.execute(template, environment));
    verify(template).insert(any(Document.class), eq(BackfillQdmObservationIdsChangeUnit.BACKUPS));
  }

  @Test
  void preservesExistingReferencesAndSkipsReferencesToTheWrongPopulation() {
    Document first = testGroup.getList("populationValues", Document.class).get(0);
    first.put("criteriaReference", "den");
    Document second = testGroup.getList("populationValues", Document.class).get(1);
    second.put("criteriaReference", "den");
    second.remove("_id");
    Document changes = executeAndGetChanges();
    assertEquals(1, changes.size());
    assertNotNull(changes.get("testCases.0.groupPopulations.0.populationValues.0._id"));
  }

  @Test
  void rollbackRefusesToOverwriteConcurrentEditsAndRetainsBackup() {
    Document backup =
        new Document("_id", measure.get("_id"))
            .append("groups", measure.get("groups"))
            .append(
                "changes",
                List.of(
                    new Document("path", "testCases.0.groupPopulations.0.populationValues.0._id")
                        .append("beforePresent", false)
                        .append("after", "new-id")));
    when(template.stream(
            any(Query.class), eq(Document.class), eq(BackfillQdmObservationIdsChangeUnit.BACKUPS)))
        .thenReturn(Stream.of(backup));
    when(template.updateFirst(any(Query.class), any(Update.class), eq("measure")))
        .thenReturn(UpdateResult.acknowledged(0, 0L, null));
    assertThrows(IllegalStateException.class, () -> migration.rollback(template));
    verify(template, never()).remove(any(Query.class), anyString());
  }

  @Test
  void rollbackRestoresOnlyAnUnchangedMigratedSnapshot() {
    Document backup =
        new Document("_id", measure.get("_id"))
            .append("groups", measure.get("groups"))
            .append(
                "changes",
                List.of(
                    new Document("path", "testCases.0.groupPopulations.0.populationValues.0._id")
                        .append("beforePresent", false)
                        .append("after", "new-id")));
    when(template.stream(
            any(Query.class), eq(Document.class), eq(BackfillQdmObservationIdsChangeUnit.BACKUPS)))
        .thenReturn(Stream.of(backup));
    when(template.updateFirst(any(Query.class), any(Update.class), eq("measure")))
        .thenReturn(UpdateResult.acknowledged(1, 1L, null));
    migration.rollback(template);
    ArgumentCaptor<Query> query = ArgumentCaptor.forClass(Query.class);
    ArgumentCaptor<Update> update = ArgumentCaptor.forClass(Update.class);
    verify(template).updateFirst(query.capture(), update.capture(), eq("measure"));
    assertEquals(
        "new-id",
        query
            .getValue()
            .getQueryObject()
            .get("testCases.0.groupPopulations.0.populationValues.0._id"));
    assertTrue(
        update
            .getValue()
            .getUpdateObject()
            .get("$unset", Document.class)
            .containsKey("testCases.0.groupPopulations.0.populationValues.0._id"));
    verify(template).remove(any(Query.class), eq(BackfillQdmObservationIdsChangeUnit.BACKUPS));
  }

  @Test
  void rollbackRestoresAFieldPreviouslyPresentWithNullValue() {
    String path = "testCases.0.groupPopulations.0.populationValues.0._id";
    Document backup =
        new Document("_id", measure.get("_id"))
            .append("groups", measure.get("groups"))
            .append(
                "changes",
                List.of(
                    new Document("path", path)
                        .append("beforePresent", true)
                        .append("before", null)
                        .append("after", "new-id")));
    when(template.stream(
            any(Query.class), eq(Document.class), eq(BackfillQdmObservationIdsChangeUnit.BACKUPS)))
        .thenReturn(Stream.of(backup));
    when(template.updateFirst(any(Query.class), any(Update.class), eq("measure")))
        .thenReturn(UpdateResult.acknowledged(1, 1L, null));

    migration.rollback(template);

    ArgumentCaptor<Update> update = ArgumentCaptor.forClass(Update.class);
    verify(template).updateFirst(any(Query.class), update.capture(), eq("measure"));
    Document restored = update.getValue().getUpdateObject().get("$set", Document.class);
    assertTrue(restored.containsKey(path));
    assertNull(restored.get(path));
    verify(template).remove(any(Query.class), eq(BackfillQdmObservationIdsChangeUnit.BACKUPS));
  }

  @Test
  void rollbackRejectsMissingOrInvalidChangesAndRetainsBackups() {
    Document missingChanges = new Document("_id", measure.get("_id"));
    Document invalidChanges =
        new Document("_id", measure.get("_id"))
            .append("changes", List.of(new Document("path", "invalid")));
    when(template.stream(
            any(Query.class), eq(Document.class), eq(BackfillQdmObservationIdsChangeUnit.BACKUPS)))
        .thenReturn(Stream.of(missingChanges), Stream.of(invalidChanges));
    assertThrows(IllegalStateException.class, () -> migration.rollback(template));
    assertThrows(IllegalStateException.class, () -> migration.rollback(template));
    verify(template, never()).updateFirst(any(Query.class), any(Update.class), anyString());
    verify(template, never()).remove(any(Query.class), anyString());
  }

  @Test
  @EnabledIfEnvironmentVariable(named = "QDM_MIGRATION_TEST_URI", matches = ".+")
  void validatesRealMongoUpdatesIdempotencyAndRollback() throws IOException {
    String database = "qdm_migration_test_" + new ObjectId().toHexString();
    try (var client = MongoClients.create(System.getenv("QDM_MIGRATION_TEST_URI"))) {
      MongoTemplate mongo = new MongoTemplate(client, database);
      try {
        mongo.insert(measure, "measure");
        Document qiCore =
            new Document(measure).append("_id", new ObjectId()).append("model", "QI-Core v4.1.1");
        mongo.insert(qiCore, "measure");
        Document original = mongo.findById(measure.get("_id"), Document.class, "measure");
        migration.execute(mongo, environment);
        String before =
            Files.readString(reports.resolve(BackfillQdmObservationIdsChangeUnit.BEFORE_REPORT));
        String after =
            Files.readString(reports.resolve(BackfillQdmObservationIdsChangeUnit.AFTER_REPORT));
        assertTrue(before.contains("\"affectedMeasures\",\"1\""));
        assertTrue(before.contains("\"affectedObservations\",\"2\""));
        assertTrue(after.contains("\"affectedMeasures\",\"0\""));
        assertTrue(after.contains("\"affectedObservations\",\"0\""));
        assertEquals(qiCore, mongo.findById(qiCore.get("_id"), Document.class, "measure"));
        Document updated = mongo.findById(measure.get("_id"), Document.class, "measure");
        assertNotEquals(original.get("testCases"), updated.get("testCases"));
        assertEquals(
            1, mongo.getCollection(BackfillQdmObservationIdsChangeUnit.BACKUPS).countDocuments());
        migration.execute(mongo, environment);
        assertEquals(updated, mongo.findById(measure.get("_id"), Document.class, "measure"));
        migration.rollback(mongo);
        assertEquals(original, mongo.findById(measure.get("_id"), Document.class, "measure"));
        assertEquals(
            0, mongo.getCollection(BackfillQdmObservationIdsChangeUnit.BACKUPS).countDocuments());
      } finally {
        mongo.getDb().drop();
      }
    }
  }
}
