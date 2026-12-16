-- An extension may rest on a ground not in the list: "Other", described in a
-- few words by the requester. Records judged earlier keep their stored
-- configuration snapshot.
INSERT INTO config_rule (institution_id, rule_key, rule_value, effective_from, reason) VALUES
(NULL, 'extension.grounds', '[
  {"code": "FORCE_MAJEURE", "bidderFault": false},
  {"code": "ACT_OF_GOVERNMENT", "bidderFault": false},
  {"code": "UNFORESEEN_PHYSICAL_CONDITIONS", "bidderFault": false},
  {"code": "PROCURING_ENTITY_DELAY", "bidderFault": false},
  {"code": "BIDDER_FAULT", "bidderFault": true},
  {"code": "OTHER", "bidderFault": false}
]', '2026-12-16', 'A ground outside the list, described by the requester');

ALTER TABLE ptc_request
    ADD COLUMN extension_ground_other text,
    ADD CONSTRAINT ck_request_extension_ground_other
        CHECK (extension_ground_other IS NULL
               OR (extension_ground = 'OTHER' AND char_length(extension_ground_other) <= 200));
