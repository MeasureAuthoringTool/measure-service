package cms.gov.madie.measure.config.mongock;

import com.mongodb.client.result.DeleteResult;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.IndexDefinition;
import org.springframework.data.mongodb.core.index.IndexOperations;
import org.springframework.data.mongodb.core.query.Query;

import static org.hamcrest.CoreMatchers.equalTo;
import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.CoreMatchers.sameInstance;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ResetAndIndexTestCaseActionLogsChangeUnitTest {

  @Mock private MongoTemplate mongoTemplate;
  @Mock private IndexOperations indexOperations;

  private final ResetAndIndexTestCaseActionLogsChangeUnit changeUnit =
      new ResetAndIndexTestCaseActionLogsChangeUnit();

  @Test
  void removesAllRecordsBeforeCreatingTheUniqueIndex() {
    // given
    when(mongoTemplate.remove(new Query(), "testCaseActionLog"))
        .thenReturn(DeleteResult.acknowledged(3));
    when(mongoTemplate.indexOps("testCaseActionLog")).thenReturn(indexOperations);

    // when
    changeUnit.resetAndIndexTestCaseActionLogs(mongoTemplate);

    // then
    var order = inOrder(mongoTemplate, indexOperations);
    var index = ArgumentCaptor.forClass(IndexDefinition.class);
    order.verify(mongoTemplate).remove(new Query(), "testCaseActionLog");
    order.verify(mongoTemplate).indexOps("testCaseActionLog");
    order.verify(indexOperations).createIndex(index.capture());
    assertThat(
        index.getValue().getIndexKeys(),
        is(equalTo(new Document("measureId", 1).append("targetId", 1))));
    assertThat(index.getValue().getIndexOptions().getBoolean("unique"), is(true));
    verifyNoMoreInteractions(mongoTemplate, indexOperations);
  }

  @Test
  void propagatesDeleteFailureToMongock() {
    // given
    var failure = new DataAccessResourceFailureException("MongoDB unavailable");
    when(mongoTemplate.remove(new Query(), "testCaseActionLog")).thenThrow(failure);

    // when
    var thrown =
        assertThrows(
            DataAccessResourceFailureException.class,
            () -> changeUnit.resetAndIndexTestCaseActionLogs(mongoTemplate));

    // then
    assertThat(thrown, is(sameInstance(failure)));
    verify(mongoTemplate).remove(new Query(), "testCaseActionLog");
    verifyNoMoreInteractions(mongoTemplate);
    verifyNoInteractions(indexOperations);
  }
}
