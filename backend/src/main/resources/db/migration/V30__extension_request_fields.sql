-- An extension (type D) request carries the new completion date the contractor
-- asks for and the ground for it; the request description gives the details.
-- When an officer accepts the request, the file's extension record is filled
-- from these, received on the date of acceptance.

ALTER TABLE ptc_request
    ADD COLUMN requested_completion_date date,
    ADD COLUMN extension_ground          text,
    ADD CONSTRAINT ck_request_extension_fields
        CHECK (item_type = 'D' OR (requested_completion_date IS NULL AND extension_ground IS NULL));
