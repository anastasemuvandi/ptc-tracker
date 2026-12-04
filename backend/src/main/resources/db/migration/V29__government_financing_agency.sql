-- Some agencies finance projects run by the institution's own staff, not by
-- consultants: the Government of Rwanda. The people registered under such an
-- agency are employees, and only as Procurement Officer or Procurement
-- Specialist (no Project Manager consultant, no acting PM).

ALTER TABLE financing_agency ADD COLUMN employees_only boolean NOT NULL DEFAULT false;

INSERT INTO financing_agency (institution_id, code, name, employees_only)
SELECT i.id, 'GOVRWANDA', 'Government of Rwanda', true FROM institution i
ON CONFLICT (institution_id, code) DO UPDATE SET employees_only = true;
