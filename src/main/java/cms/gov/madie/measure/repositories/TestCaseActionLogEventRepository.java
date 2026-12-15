package cms.gov.madie.measure.repositories;

import gov.cms.madie.models.common.Action;

public interface TestCaseActionLogEventRepository {

  /**
   * Appends the action to the log for the given measure and test case, creating the log if it does
   * not exist yet.
   *
   * @return true if the log was created or updated, false otherwise
   */
  boolean pushEvent(String measureId, String testCaseId, Action action);
}
