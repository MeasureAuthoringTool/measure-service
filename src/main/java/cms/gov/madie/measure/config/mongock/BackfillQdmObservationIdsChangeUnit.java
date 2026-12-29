package cms.gov.madie.measure.config.mongock;

import com.mongodb.client.result.UpdateResult;
import gov.cms.madie.models.common.ModelType;
import gov.cms.madie.models.measure.Measure;
import gov.cms.madie.models.measure.MeasureScoring;
import io.mongock.api.annotations.ChangeUnit;
import io.mongock.api.annotations.Execution;
import io.mongock.api.annotations.RollbackExecution;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Stream;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

@Slf4j
@ChangeUnit(id = "backfill_qdm_observation_ids_mat10601", order = "3", author = "madie_dev")
public class BackfillQdmObservationIdsChangeUnit {
  static final String BACKUPS = "qdmObservationBackfillBackups";

  @Execution
  public void execute(MongoTemplate mongoTemplate) {
    String collection = mongoTemplate.getCollectionName(Measure.class);
    logReport(mongoTemplate, collection, "before");
    Query query = qdmQuery();
    try (Stream<Document> measures = mongoTemplate.stream(query, Document.class, collection)) {
      measures.forEach(measure -> backfill(mongoTemplate, collection, measure));
    }
    logReport(mongoTemplate, collection, "after");
  }

  private static Query qdmQuery() {
    return Query.query(
        Criteria.where("model")
            .is(ModelType.QDM_5_6.getValue())
            .and("scoring")
            .in(MeasureScoring.RATIO.toString(), MeasureScoring.CONTINUOUS_VARIABLE.toString()));
  }

  private void logReport(MongoTemplate template, String collection, String phase) {
    Query query = qdmQuery();
    query.fields().include("testCases.groupPopulations");
    try (Stream<Document> measures = template.stream(query, Document.class, collection)) {
      long affectedMeasures = measures.filter(this::hasAffectedObservations).count();
      log.info("MAT-10601 {} affected measures: {}", phase, affectedMeasures);
    }
  }

  private boolean hasAffectedObservations(Document measure) {
    if (!(measure.get("testCases") instanceof List<?> testCases)) {
      return false;
    }
    for (Object entry : testCases) {
      if (entry instanceof Document testCase
          && testCase.get("groupPopulations") instanceof List<?> groups) {
        for (Object groupEntry : groups) {
          if (groupEntry instanceof Document group) {
            if (hasMissingObservationFields(group)) {
              return true;
            }
            if (group.get("stratificationValues") instanceof List<?> strata) {
              for (Object stratum : strata) {
                if (stratum instanceof Document document && hasMissingObservationFields(document)) {
                  return true;
                }
              }
            }
          }
        }
      }
    }
    return false;
  }

  private static boolean hasMissingObservationFields(Document source) {
    if (!(source.get("populationValues") instanceof List<?> values)) {
      return false;
    }
    for (Object entry : values) {
      if (entry instanceof Document value
          && observationPopulation(value.get("name")) != null
          && (missing(value.get("_id")) || missing(value.get("criteriaReference")))) {
        return true;
      }
    }
    return false;
  }

  private static String observationPopulation(Object name) {
    return switch (normalize(name)) {
      case "denominatorobservation" -> "denominator";
      case "numeratorobservation" -> "numerator";
      case "measurepopulationobservation" -> "measurepopulation";
      default -> null;
    };
  }

  private void backfill(MongoTemplate template, String collection, Document measure) {
    if (!(measure.get("testCases") instanceof List<?> testCases)) {
      return;
    }
    Document expected = copy(measure);
    List<?> expectedCases = (List<?>) expected.get("testCases");
    BackfillUpdate backfill = new BackfillUpdate(measure);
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
      return;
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
  }

  private record ObservationSource(
      Document source, Document expected, Document parent, Document expectedParent, String path) {}

  private static class BackfillUpdate {
    private final Document measure;
    private final Update update = new Update();
    private final List<Document> changes = new ArrayList<>();

    private BackfillUpdate(Document measure) {
      this.measure = measure;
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
