-- =====================================================================
-- Requester access runs over a period: from a start date (both short- and
-- long-term access) to an end date (short term only). The Chief Budget
-- Manager may now register requesters as well as the institution
-- administrator. Rows from before this migration have no start date and
-- their access is open from the day they were onboarded.
-- =====================================================================

ALTER TABLE app_user
    ADD COLUMN access_from date,
    ADD CONSTRAINT ck_app_user_access_period
        CHECK (access_from IS NULL OR access_until IS NULL OR access_from <= access_until);

GRANT UPDATE (access_from) ON app_user TO ptc_app;
