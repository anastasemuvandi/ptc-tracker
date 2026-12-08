-- An extension (type D) now comes only from a project staff request, and the
-- committee either accepts it, setting the new completion date (by default the
-- requested one, never later), or rejects it. Delay penalties are a reason for
-- rejecting, given in the recommendation text. Decisions taken under the
-- earlier codes keep them through their stored configuration snapshot.
INSERT INTO config_rule (institution_id, rule_key, rule_value, effective_from, reason) VALUES
(NULL, 'recommendation.codes', '{
  "A": ["AWARD", "REJECT_ALL_BIDS", "CANCEL_TENDER", "RETURN_FOR_RE_EVALUATION"],
  "B": ["AS_SUBMITTED", "WITH_CHANGES", "RETURN_FOR_REVISION"],
  "C": ["APPROVE_AMENDMENT", "REJECT_AMENDMENT", "ESCALATE_TO_SUPERVISING_AUTHORITY"],
  "D": ["GRANT_EXTENSION", "REFUSE_EXTENSION"],
  "E": ["PREQUALIFY_LIST", "NO_APPLICANT_QUALIFIES", "RETURN_FOR_RE_EVALUATION"],
  "F": ["CANCEL_TENDER", "REJECT_ALL_BIDS", "DO_NOT_CANCEL"],
  "G": ["CONTINUE_FRAMEWORK", "CANCEL_FRAMEWORK"],
  "H": ["RECOMMEND", "DO_NOT_RECOMMEND", "OTHER"]
}', '2026-12-08', 'Extensions are accepted with a completion date or rejected');
