package cms.gov.madie.measure.repositories;

import com.mongodb.client.result.UpdateResult;
import gov.cms.madie.models.common.Action;
import gov.cms.madie.models.common.ActionType;
import gov.cms.madie.models.common.TestCaseActionLog;
import org.bson.BsonString;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.convert.MappingMongoConverter;
import org.springframework.data.mongodb.core.convert.NoOpDbRefResolver;
import org.springframework.data.mongodb.core.convert.UpdateMapper;
import org.springframework.data.mongodb.core.mapping.MongoMappingContext;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TestCaseActionLogEventRepositoryImplTest {

  @Mock private MongoTemplate mongoTemplate;

  @InjectMocks private TestCaseActionLogEventRepositoryImpl repository;

  @ParameterizedTest
  @ValueSource(strings = {"measure-1", "measure-2"})
  void pushEventAppendsActionUsingMeasureAndTestCaseIds(String measureId) {
    // given
    Action action = Action.builder().actionType(ActionType.CREATED).build();
    MongoMappingContext context = new MongoMappingContext();
    MappingMongoConverter converter =
        new MappingMongoConverter(NoOpDbRefResolver.INSTANCE, context);
    context.setSimpleTypeHolder(converter.getCustomConversions().getSimpleTypeHolder());
    converter.afterPropertiesSet();
    when(mongoTemplate.upsert(any(Query.class), any(Update.class), eq(TestCaseActionLog.class)))
        .thenReturn(UpdateResult.acknowledged(1, 1L, null));

    // when
    boolean recorded = repository.pushEvent(measureId, "case", action);

    // then
    assertThat(recorded, is(true));
    verify(mongoTemplate)
        .upsert(
            argThat(
                query ->
                    query
                        .getQueryObject()
                        .equals(new Document("measureId", measureId).append("targetId", "case"))),
            argThat(
                update ->
                    new UpdateMapper(converter)
                        .getMappedObject(
                            update.getUpdateObject(),
                            context.getRequiredPersistentEntity(TestCaseActionLog.class))
                        .equals(
                            new Document(
                                "$push",
                                new Document("actions", new Document("actionType", "CREATED"))))),
            eq(TestCaseActionLog.class));
  }

  @Test
  void pushEventReturnsTrueWhenNewLogIsCreated() {
    // given
    Action action = Action.builder().actionType(ActionType.CREATED).build();
    when(mongoTemplate.upsert(any(Query.class), any(Update.class), eq(TestCaseActionLog.class)))
        .thenReturn(UpdateResult.acknowledged(0, 0L, new BsonString("new-id")));

    // when
    boolean recorded = repository.pushEvent("measure", "case", action);

    // then
    assertThat(recorded, is(true));
  }

  @Test
  void pushEventReturnsFalseWhenNothingIsWritten() {
    // given
    Action action = Action.builder().actionType(ActionType.CREATED).build();
    when(mongoTemplate.upsert(any(Query.class), any(Update.class), eq(TestCaseActionLog.class)))
        .thenReturn(UpdateResult.acknowledged(1, 0L, null));

    // when
    boolean recorded = repository.pushEvent("measure", "case", action);

    // then
    assertThat(recorded, is(false));
  }

  @Test
  void pushEventRejectsMissingMeasureId() {
    // given
    Action action = Action.builder().actionType(ActionType.CREATED).build();

    // when
    IllegalArgumentException exception =
        assertThrows(
            IllegalArgumentException.class, () -> repository.pushEvent("", "case", action));

    // then
    assertThat(exception.getMessage(), is(equalTo("Measure ID is required")));
    verifyNoInteractions(mongoTemplate);
  }
}
