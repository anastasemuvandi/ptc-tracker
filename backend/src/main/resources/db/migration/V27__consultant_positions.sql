-- The people who send requests to the PTC are the consultants of a project
-- (Project Manager, Procurement Specialist, Procurement Officer) or, where no
-- PM consultant is available, an employee acting as Project Manager. Only the
-- Chief Budget Manager registers them, with their position and an access
-- period (the REQUESTER role and its period are kept). Accounts registered
-- before have no position until the CBM sets it.
ALTER TABLE app_user
    ADD COLUMN requester_position text
        CHECK (requester_position IN ('PROJECT_MANAGER', 'PROCUREMENT_SPECIALIST', 'PROCUREMENT_OFFICER', 'ACTING_PM'));

GRANT UPDATE (requester_position) ON app_user TO ptc_app;
