package cms.gov.madie.measure.config.mongock;

import com.mongodb.client.result.UpdateResult;
import gov.cms.madie.models.common.ModelType;
import gov.cms.madie.models.measure.Measure;
import gov.cms.madie.models.measure.MeasureScoring;
import io.mongock.api.annotations.ChangeUnit;
import io.mongock.api.annotations.Execution;
import io.mongock.api.annotations.RollbackExecution;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Stream;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.core.env.Environment;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

@Slf4j
@ChangeUnit(id = "backfill_qdm_observation_ids_mat10601", order = "3", author = "madie_dev")
public class BackfillQdmObservationIdsChangeUnit {
  static final String BACKUPS = "qdmObservationBackfillBackups";
  static final String REPORT_DIRECTORY = "madie.qdm-observation-backfill.report-directory";
  static final String BEFORE_REPORT = "MAT-10601_affected_measures_before.csv";
  static final String AFTER_REPORT = "MAT-10601_affected_measures_after.csv";

  @Execution
  public void execute(MongoTemplate mongoTemplate, Environment environment) {
    String collection = mongoTemplate.getCollectionName(Measure.class);
    Path directory = Path.of(environment.getProperty(REPORT_DIRECTORY, ".")).toAbsolutePath();
    writeReport(mongoTemplate, collection, directory.resolve(BEFORE_REPORT));
    Query query = qdmQuery();
    int[] counts = new int[3];
    try (Stream<Document> measures = mongoTemplate.stream(query, Document.class, collection)) {
      measures.forEach(
          measure -> {
            counts[0]++;
            if (backfill(mongoTemplate, collection, measure, counts)) {
              counts[1]++;
            }
          });
    }
    writeReport(mongoTemplate, collection, directory.resolve(AFTER_REPORT));
    log.info(
        "Completed backfill_qdm_observation_ids_mat10601: measures scanned {}, updated {},"
            + " unresolved observation mappings {}",
        counts[0],
        counts[1],
        counts[2]);
  }

  private static Query qdmQuery() {
    return Query.query(
        Criteria.where("model")
            .is(ModelType.QDM_5_6.getValue())
            .and("scoring")
            .in(MeasureScoring.RATIO.toString(), MeasureScoring.CONTINUOUS_VARIABLE.toString()));
  }

  private void writeReport(MongoTemplate template, String collection, Path report) {
    Path temporary = null;
    try {
      Files.createDirectories(report.getParent());
      temporary = Files.createTempFile(report.getParent(), "MAT-10601_", ".tmp");
      ReportCounts totals = new ReportCounts();
      Query query = qdmQuery().with(Sort.by("_id"));
      query.fields().include("measureName").include("testCases.groupPopulations");
      try (BufferedWriter writer = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8);
          Stream<Document> measures = template.stream(query, Document.class, collection)) {
        csvRow(writer, "measureName", "measureId");
        var iterator = measures.iterator();
        while (iterator.hasNext()) {
          Document measure = iterator.next();
          totals.scannedMeasures++;
          ReportCounts affected = affectedCounts(measure);
          totals.affectedTestCases += affected.affectedTestCases;
          totals.affectedObservations += affected.affectedObservations;
          totals.missingIds += affected.missingIds;
          totals.missingReferences += affected.missingReferences;
          if (affected.affectedObservations > 0) {
            totals.affectedMeasures++;
            csvRow(writer, measure.get("measureName"), idString(measure.get("_id")));
          }
        }
        csvRow(writer, "", "");
        csvRow(writer, "summary", "count");
        csvRow(writer, "scannedMeasures", totals.scannedMeasures);
        csvRow(writer, "affectedMeasures", totals.affectedMeasures);
        csvRow(writer, "affectedTestCases", totals.affectedTestCases);
        csvRow(writer, "affectedObservations", totals.affectedObservations);
        csvRow(writer, "observationsMissingId", totals.missingIds);
        csvRow(writer, "observationsMissingCriteriaReference", totals.missingReferences);
      }
      Files.move(
          temporary, report, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
      log.info("QDM observation backfill report written to [{}]", report);
    } catch (IOException ex) {
      throw new UncheckedIOException("Failed to write QDM observation report " + report, ex);
    } finally {
      if (temporary != null) {
        try {
          Files.deleteIfExists(temporary);
        } catch (IOException ex) {
          log.warn("Could not remove temporary QDM observation report [{}]", temporary, ex);
        }
      }
    }
  }

  private static void csvRow(BufferedWriter writer, Object first, Object second)
      throws IOException {
    writer.write(csvCell(first) + "," + csvCell(second) + "\r\n");
  }

  private static String csvCell(Object value) {
    String text = value == null ? "" : value.toString();
    // Quoting alone does not prevent spreadsheet formula execution.
    if (text.stripLeading().matches("(?s)^[=+@-].*")) {
      text = "'" + text;
    }
    return "\"" + text.replace("\"", "\"\"") + "\"";
  }

  private static ReportCounts affectedCounts(Document measure) {
    ReportCounts counts = new ReportCounts();
    if (!(measure.get("testCases") instanceof List<?> testCases)) {
      return counts;
    }
    for (Object entry : testCases) {
      long before = counts.affectedObservations;
      if (entry instanceof Document testCase
          && testCase.get("groupPopulations") instanceof List<?> groups) {
        for (Object groupEntry : groups) {
          if (groupEntry instanceof Document group) {
            countObservations(group, counts);
            if (group.get("stratificationValues") instanceof List<?> strata) {
              for (Object stratum : strata) {
                if (stratum instanceof Document document) {
                  countObservations(document, counts);
                }
              }
            }
          }
        }
      }
      if (counts.affectedObservations > before) {
        counts.affectedTestCases++;
      }
    }
    return counts;
  }

  private static void countObservations(Document source, ReportCounts counts) {
    if (!(source.get("populationValues") instanceof List<?> values)) {
      return;
    }
    for (Object entry : values) {
      if (!(entry instanceof Document value) || observationPopulation(value.get("name")) == null) {
        continue;
      }
      boolean id = missing(value.get("_id"));
      boolean reference = missing(value.get("criteriaReference"));
      if (id || reference) {
        counts.affectedObservations++;
      }
      if (id) {
        counts.missingIds++;
      }
      if (reference) {
        counts.missingReferences++;
      }
    }
  }

  private static String observationPopulation(Object name) {
    return switch (normalize(name)) {
      case "denominatorobservation" -> "denominator";
      case "numeratorobservation" -> "numerator";
      case "measurepopulationobservation" -> "measurepopulation";
      default -> null;
    };
  }

  private static class ReportCounts {
    private long scannedMeasures;
    private long affectedMeasures;
    private long affectedTestCases;
    private long affectedObservations;
    private long missingIds;
    private long missingReferences;
  }

  private boolean backfill(
      MongoTemplate template, String collection, Document measure, int[] counts) {
    if (!(measure.get("testCases") instanceof List<?> testCases)) {
      return false;
    }
    Document expected = copy(measure);
    List<?> expectedCases = (List<?>) expected.get("testCases");
    BackfillUpdate backfill = new BackfillUpdate(measure, counts);
    for (int t = 0; t < testCases.size(); t++) {
      if (!(testCases.get(t) instanceof Document testCase)
          || !(testCase.get("groupPopulations") instanceof List<?> testGroups)) {
        continue;
      }
      Document expectedCase = (Document) expectedCases.get(t);
      List<?> expectedGroups = (List<?>) expectedCase.get("groupPopulations");
      for (int g = 0; g < testGroups.size(); g++) {
        if (!(testGroups.get(g) instanceof Document testGroup)) {
          continue;
        }
        Document expectedGroup = (Document) expectedGroups.get(g);
        String prefix = "testCases." + t + ".groupPopulations." + g;
        backfill.addGroup(testGroup, expectedGroup, prefix);
      }
    }
    if (backfill.update.getUpdateObject().isEmpty()) {
      return false;
    }
    Document backup =
        new Document("_id", measure.get("_id"))
            .append("groups", measure.get("groups"))
            .append("changes", backfill.changes);
    template.insert(backup, BACKUPS);
    Query guard =
        Query.query(
            Criteria.where("_id")
                .is(measure.get("_id"))
                .and("model")
                .is(measure.get("model"))
                .and("scoring")
                .is(measure.get("scoring"))
                .and("groups")
                .is(measure.get("groups"))
                .and("testCases")
                .is(testCases));
    UpdateResult result = template.updateFirst(guard, backfill.update, collection);
    if (result.getModifiedCount() != 1) {
      throw new IllegalStateException(
          "QDM observation backfill detected a concurrent change to measure " + measure.get("_id"));
    }
    return true;
  }

  private record ObservationSource(
      Document source, Document expected, Document parent, Document expectedParent, String path) {}

  private static class BackfillUpdate {
    private final Document measure;
    private final int[] counts;
    private final Update update = new Update();
    private final List<Document> changes = new ArrayList<>();

    private BackfillUpdate(Document measure, int[] counts) {
      this.measure = measure;
      this.counts = counts;
    }

    private void addGroup(Document testGroup, Document expectedGroup, String prefix) {
      Object groupId = testGroup.get("groupId");
      List<Document> matched =
          documents(measure.get("groups")).stream()
              .filter(group -> sameId(group.get("_id"), groupId))
              .toList();
      Document group = matched.size() == 1 ? matched.get(0) : null;
      addFields(group, new ObservationSource(testGroup, expectedGroup, null, null, prefix));
      List<Document> strata = documents(testGroup.get("stratificationValues"));
      List<Document> expectedStrata = documents(expectedGroup.get("stratificationValues"));
      for (int s = 0; s < strata.size(); s++) {
        addFields(
            group,
            new ObservationSource(
                strata.get(s),
                expectedStrata.get(s),
                testGroup,
                expectedGroup,
                prefix + ".stratificationValues." + s));
      }
    }

    private void addFields(Document group, ObservationSource source) {
      if (!(source.source().get("populationValues") instanceof List<?> values)) {
        return;
      }
      List<?> expectedValues = (List<?>) source.expected().get("populationValues");
      for (int i = 0; i < values.size(); i++) {
        if (values.get(i) instanceof Document value) {
          addObservation(group, source, value, (Document) expectedValues.get(i), i);
        }
      }
    }

    private void addObservation(
        Document group, ObservationSource source, Document value, Document target, int index) {
      String population = observationPopulation(value.get("name"));
      if (population == null
          || (!missing(value.get("_id")) && !missing(value.get("criteriaReference")))) {
        return;
      }
      String valuePath = source.path() + ".populationValues." + index;
      Object reference = findReference(group, population);
      if (!validMapping(group, population, value, reference)) {
        counts[2]++;
        log.warn(
            "QDM observation backfill: unresolved mapping on measure [{}], path [{}], type [{}]",
            measure.get("_id"),
            valuePath,
            value.get("name"));
        return;
      }
      if (missing(value.get("_id"))) {
        String id = observationId(source, population);
        if (id == null) {
          counts[2]++;
          log.warn(
              "QDM observation backfill: ambiguous or unavailable parent observation ID"
                  + " on measure [{}], path [{}], type [{}]",
              measure.get("_id"),
              valuePath,
              value.get("name"));
          return;
        }
        update.set(valuePath + "._id", id);
        target.put("_id", id);
        recordChange(changes, valuePath + "._id", value, "_id", id);
      }
      if (missing(value.get("criteriaReference"))) {
        String id = idString(reference);
        update.set(valuePath + ".criteriaReference", id);
        target.put("criteriaReference", id);
        recordChange(changes, valuePath + ".criteriaReference", value, "criteriaReference", id);
      }
    }

    private Object findReference(Document group, String population) {
      List<Document> populations =
          group == null
              ? List.of()
              : documents(group.get("populations")).stream()
                  .filter(p -> population.equals(normalize(p.get("name"))))
                  .toList();
      return populations.size() == 1 ? populations.get(0).get("_id") : null;
    }

    private boolean validMapping(
        Document group, String population, Document value, Object reference) {
      long observations =
          group == null
              ? 0
              : documents(group.get("measureObservations")).stream()
                  .filter(o -> sameId(o.get("criteriaReference"), reference))
                  .count();
      boolean cv = MeasureScoring.CONTINUOUS_VARIABLE.toString().equals(measure.get("scoring"));
      return !missing(reference)
          && observations == 1
          && cv == population.equals("measurepopulation")
          && (group == null
              || missing(group.get("scoring"))
              || measure.get("scoring").equals(group.get("scoring")))
          && (missing(value.get("criteriaReference"))
              || sameId(value.get("criteriaReference"), reference));
    }

    private String observationId(ObservationSource source, String population) {
      if (source.parent() != null && source.expectedParent() != null) {
        return matchingObservationId(source.parent(), source.expectedParent(), population);
      }
      List<?> expectedValues = (List<?>) source.expected().get("populationValues");
      String id;
      do {
        String prefixId =
            population.equals("measurepopulation")
                ? "measurePopulationObservation"
                : population + "Observation";
        id = prefixId + UUID.randomUUID();
      } while (containsId(expectedValues, id));
      return id;
    }
  }

  private static String matchingObservationId(
      Document sourceGroup, Document expectedGroup, String population) {
    if (!(sourceGroup.get("populationValues") instanceof List<?> sourceValues)
        || !(expectedGroup.get("populationValues") instanceof List<?> expectedValues)) {
      return null;
    }
    int matchIndex = -1;
    int matches = 0;
    for (int i = 0; i < sourceValues.size(); i++) {
      if (sourceValues.get(i) instanceof Document sourceValue
          && population.equals(observationPopulation(sourceValue.get("name")))) {
        matchIndex = i;
        matches++;
      }
    }
    if (matches != 1
        || matchIndex < 0
        || matchIndex >= expectedValues.size()
        || !(expectedValues.get(matchIndex) instanceof Document expectedValue)
        || missing(expectedValue.get("_id"))) {
      return null;
    }
    return idString(expectedValue.get("_id"));
  }

  private static void recordChange(
      List<Document> changes, String path, Document original, String field, Object after) {
    Document change =
        new Document("path", path)
            .append("beforePresent", original.containsKey(field))
            .append("before", original.get(field))
            .append("after", after);
    changes.add(change);
  }

  private static boolean containsId(List<?> values, String id) {
    return values.stream()
        .anyMatch(value -> value instanceof Document d && id.equals(d.get("_id")));
  }

  private static List<Document> documents(Object value) {
    if (!(value instanceof List<?> entries)) {
      return List.of();
    }
    // Do not filter invalid entries: doing so would change the numeric update paths.
    if (entries.stream().anyMatch(entry -> !(entry instanceof Document))) {
      throw new IllegalStateException(
          "Invalid embedded document array in QDM observation migration");
    }
    return entries.stream().map(Document.class::cast).toList();
  }

  private static String normalize(Object value) {
    return value instanceof String text
        ? text.toLowerCase(Locale.ROOT).replaceAll("[\\s_-]", "")
        : "";
  }

  private static boolean missing(Object value) {
    return value == null || value instanceof String text && text.isBlank();
  }

  private static String idString(Object value) {
    return value instanceof ObjectId id
        ? id.toHexString()
        : value instanceof String text ? text : "";
  }

  private static boolean sameId(Object first, Object second) {
    return !idString(first).isBlank() && idString(first).equals(idString(second));
  }

  private static Document copy(Document source) {
    Document target = new Document();
    source.forEach((key, value) -> target.put(key, copyValue(value)));
    return target;
  }

  private static Object copyValue(Object value) {
    if (value instanceof Document document) {
      return copy(document);
    }
    if (value instanceof List<?> entries) {
      List<Object> result = new ArrayList<>();
      entries.forEach(entry -> result.add(copyValue(entry)));
      return result;
    }
    return value;
  }

  @RollbackExecution
  public void rollback(MongoTemplate template) {
    String collection = template.getCollectionName(Measure.class);
    try (Stream<Document> backups = template.stream(new Query(), Document.class, BACKUPS)) {
      backups.forEach(
          backup -> {
            Criteria criteria =
                Criteria.where("_id").is(backup.get("_id")).and("groups").is(backup.get("groups"));
            Update rollback = new Update();
            if (!(backup.get("changes") instanceof List<?> entries)) {
              throw new IllegalStateException(
                  "QDM observation rollback backup is missing changes for measure "
                      + backup.get("_id"));
            }
            for (Object entry : entries) {
              if (!(entry instanceof Document change)
                  || !(change.get("path") instanceof String path)
                  || !change.containsKey("beforePresent")
                  || !change.containsKey("after")) {
                throw new IllegalStateException(
                    "QDM observation rollback backup is invalid for measure " + backup.get("_id"));
              }
              criteria = criteria.and(path).is(change.get("after"));
              if (Boolean.TRUE.equals(change.get("beforePresent"))) {
                rollback.set(path, change.get("before"));
              } else {
                rollback.unset(path);
              }
            }
            UpdateResult result = template.updateFirst(Query.query(criteria), rollback, collection);
            if (result.getMatchedCount() == 0) {
              throw new IllegalStateException(
                  "QDM observation rollback requires manual review for measure "
                      + backup.get("_id"));
            }
            template.remove(Query.query(Criteria.where("_id").is(backup.get("_id"))), BACKUPS);
          });
    }
  }
}
